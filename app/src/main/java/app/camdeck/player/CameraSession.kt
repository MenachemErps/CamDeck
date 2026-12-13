package app.camdeck.player

import android.content.Context
import android.os.SystemClock
import app.camdeck.data.CameraConfig
import app.camdeck.data.DecoderMode
import app.camdeck.data.PlayerEngine
import app.camdeck.util.EventLog
import app.camdeck.util.NetBudget
import app.camdeck.util.NetUtil
import app.camdeck.util.NetworkMonitor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min

enum class StreamState { IDLE, CONNECTING, PLAYING, RECONNECTING, OFFLINE }

data class StreamStatus(
    val state: StreamState = StreamState.IDLE,
    val message: String = "",
    val reconnects: Int = 0,
)

/**
 * Whether the picture on screen is current. Separate from [StreamStatus] because a stream can be
 * "playing" (connected, bytes arriving) while the picture is frozen.
 */
data class VideoHealth(
    /** True only while new pictures are reaching the screen. The only time the UI may say LIVE. */
    val live: Boolean = false,
    /** True once at least one picture has been shown in this connection attempt. */
    val hadFrame: Boolean = false,
    /** Seconds since the last new picture (0 while live). */
    val frozenSec: Int = 0,
    /** Wall-clock time (System.currentTimeMillis) of the last new picture, 0 if none yet. */
    val lastFrameWallMs: Long = 0L,
    /** True when network data is still arriving while the picture is stuck (decoder/renderer problem). */
    val dataStillFlowing: Boolean = false,
    /** True after the session switched this camera to software decoding because of repeated freezes. */
    val softwareFallback: Boolean = false,
    /**
     * False when the player can't count received bytes (ExoPlayer). Then [dataStillFlowing] means
     * nothing, and the screen must not claim "no data from the camera".
     */
    val dataKnown: Boolean = true,
)

/**
 * Keeps one camera stream alive. This is the Android version of stream_monitor.sh:
 *  - waits quietly while the network is down instead of restarting the player in a loop
 *  - checks the server port is reachable before opening the stream
 *  - watches the count of pictures actually shown (not just bytes received) and restarts when the
 *    picture stops changing (stall detection)
 *  - reports LIVE only while pictures are fresh, so a frozen picture is never presented as live
 *  - switches to software decoding when the hardware decoder keeps freezing while data still arrives
 *  - catches up when the picture keeps moving but falls further and further behind live
 *  - plays rtsps:// links as rtsp:// when the camera's auto-convert option is on
 *
 * Network priority ([NetBudget]): the session tells NetBudget whether its picture is healthy, so
 * everything else CamDeck downloads slows down or waits while this stream starts, reconnects or
 * freezes. While it runs it also keeps Wi-Fi out of power-save mode.
 *
 * Retrying (for example while a camera or the NVR installs a 10-minute update):
 *  - waits 2 s, 4 s, 8 s, then 15 s between tries, never longer (before: up to 30 s, plus up to 20 s
 *    for each try to time out);
 *  - while the camera's port doesn't answer at all, it is checked every 3 s during the wait, and
 *    the stream opens the moment it answers again instead of finishing the wait;
 *  - from "Offline" it tries again after 30 s if the network looks up (a missed "network is back"
 *    event), and every minute otherwise. Each try is one quick port check, so it costs nothing.
 *  - after a few failed tries the camera stops holding back the rest of the app's network use, so a
 *    camera that is down for a long time doesn't stall the weather, zmanim or music.
 *
 * Never crashes the app, never stops watching: an unexpected error inside one check is logged (once per kind, so a
 * repeating one doesn't fill the log) and the loop carries on; an error while starting the player counts as a failed
 * try and is retried. Before, one exception in the watchdog or the freshness check ended that loop for good (the
 * camera then never reconnected after a freeze), and one thrown while starting the player crashed the whole app.
 *
 * [overlay]: the picture is drawn on top of another camera (the small second camera), so the player uses a video
 * surface that stays above the main one (see [VlcStreamPlayer] and [ExoStreamPlayer]).
 *
 * While running, the session is listed in [LiveSessions] so other features (movement detection) can find its picture.
 *
 * Threading: every field here is only touched on the main thread. Player callbacks are re-posted to
 * the main thread, and the players move their own blocking work off it.
 */
class CameraSession(
    context: Context,
    val camera: CameraConfig,
    rawUrl: String,
    private val stallTimeoutMs: Long,
    private val periodicRestartMs: Long,
    private val freezeWarnMs: Long = 3_000L,
    overlay: Boolean = false,
) : StreamPlayer.Listener {

    private val url: String = NetUtil.effectiveUrl(rawUrl, camera.autoRtsp)
    private val appContext: Context = context.applicationContext
    private val tag = "Cam:${camera.name}"

    /** This session's name in [NetBudget] (two sessions of one camera, main and sub stream, stay apart). */
    private val budgetKey = "${camera.id}#${System.identityHashCode(this)}"

    val player: StreamPlayer = when (camera.engine) {
        PlayerEngine.VLC -> VlcStreamPlayer(context, camera, overlay)
        PlayerEngine.EXO -> ExoStreamPlayer(context, camera, overlay)
    }

    private val _status = MutableStateFlow(StreamStatus())
    val status: StateFlow<StreamStatus> = _status

    private val _health = MutableStateFlow(VideoHealth())
    val health: StateFlow<VideoHealth> = _health

    /** Last resort: anything that still escapes a coroutine is logged instead of crashing the app. */
    private val escaped = CoroutineExceptionHandler { _, e -> logOnce("Unexpected error", e) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + escaped)
    private var running = false
    private var released = false
    private var retryJob: Job? = null
    private var watchdogJob: Job? = null
    private var freshnessJob: Job? = null
    private var networkJob: Job? = null
    private var attempts = 0
    private var reconnects = 0
    private var connectStartedAt = 0L
    private var playingSince = 0L
    private var offlineSince = 0L
    private var invalidUrl = false
    private var lastErrorLogged = ""

    /** True between player.play() and the next stop/retry. Player callbacks outside this window are stale. */
    private var awaitingPlayer = false

    // Picture freshness (main thread only)
    private var lastFrames = Long.MIN_VALUE
    private var lastFrameAt = 0L          // elapsedRealtime of the last new picture
    private var lastFrameWall = 0L
    private var frameCounterWorks = false // set once the engine reports a real picture count
    private var lastMarker = Long.MIN_VALUE
    private var lastMarkerAt = 0L
    private var lastBytes = Long.MIN_VALUE
    private var lastBytesAt = 0L
    private var bytesKnown = false        // set once the engine reports a real byte count

    // Hardware decoder fallback
    private var hwDecode = camera.decoder != DecoderMode.SOFTWARE
    private var decoderFreezes = 0

    // Falling behind live
    private var lagChecks = 0
    private var lastCatchUpAt = 0L

    init {
        player.listener = this
        if (url != rawUrl.trim()) {
            EventLog.log(tag, "Converted ${NetUtil.redact(rawUrl)} to ${NetUtil.redact(url)}")
        }
    }

    private fun now() = SystemClock.elapsedRealtime()

    /** Logs an unexpected error, but the same kind only once in a row, so a repeating one can't flood the log. */
    private fun logOnce(where: String, e: Throwable) {
        val key = "$where ${e.javaClass.simpleName}: ${e.message}"
        if (key == lastErrorLogged) return
        lastErrorLogged = key
        EventLog.log(tag, key)
    }

    /** Runs one round of a loop; an error ends that round only, never the loop. */
    private inline fun guarded(where: String, block: () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logOnce(where, e)
        }
    }

    private fun setStatus(state: StreamState, message: String) {
        val prev = _status.value.state
        if (state == StreamState.OFFLINE && prev != StreamState.OFFLINE) offlineSince = now()
        if (state != StreamState.OFFLINE) offlineSince = 0L
        _status.value = StreamStatus(state, message, reconnects)
        if (state != StreamState.PLAYING) {
            val h = _health.value
            if (h.live) _health.value = h.copy(live = false)
        }
        // Offline (no network, bad address) or failing for a while: don't hold the rest of the app back.
        when {
            !running -> NetBudget.forget(budgetKey)
            state == StreamState.OFFLINE -> NetBudget.forget(budgetKey)
            state == StreamState.RECONNECTING && attempts > 3 -> NetBudget.forget(budgetKey)
            state != StreamState.PLAYING -> NetBudget.report(budgetKey, false)
        }
    }

    fun start() {
        if (running || released) return
        running = true
        try { LiveSessions.add(this) } catch (_: Throwable) {}
        attempts = 0
        EventLog.log(tag, "Starting ${camera.engine} stream ${NetUtil.redact(url)}")
        NetBudget.holdWifi(appContext, budgetKey)
        NetBudget.report(budgetKey, false)
        connect()
        watchdogJob = scope.launch { watchdog() }
        freshnessJob = scope.launch { freshnessLoop() }
        networkJob = scope.launch { NetworkMonitor.online.collect { guarded("Network change") { onNetwork(it) } } }
    }

    fun stop() {
        if (!running) return
        running = false
        try { LiveSessions.remove(this) } catch (_: Throwable) {}
        awaitingPlayer = false
        retryJob?.cancel()
        watchdogJob?.cancel()
        freshnessJob?.cancel()
        networkJob?.cancel()
        try { player.stop() } catch (e: Exception) { logOnce("Stopping the player", e) }
        setStatus(StreamState.IDLE, "")
        _health.value = VideoHealth(softwareFallback = !hwDecode && camera.decoder == DecoderMode.AUTO)
        NetBudget.forget(budgetKey)
        NetBudget.releaseWifi(budgetKey)
    }

    fun release() {
        if (released) return
        stop()
        released = true
        scope.cancel()
        try { player.release() } catch (e: Exception) { logOnce("Releasing the player", e) }
        NetBudget.forget(budgetKey)
        NetBudget.releaseWifi(budgetKey)
    }

    private fun resetFreshness() {
        lastFrames = Long.MIN_VALUE
        lastFrameAt = 0L
        lastMarker = Long.MIN_VALUE
        lastMarkerAt = now()
        lastBytes = Long.MIN_VALUE
        lastBytesAt = now()
        lagChecks = 0
        _health.value = VideoHealth(
            lastFrameWallMs = lastFrameWall,
            softwareFallback = !hwDecode && camera.decoder == DecoderMode.AUTO,
        )
    }

    private fun connect() {
        retryJob?.cancel()
        awaitingPlayer = false
        retryJob = scope.launch {
            connectStartedAt = now()
            playingSince = 0L
            setStatus(StreamState.CONNECTING, "Connecting\u2026")
            val ep = NetUtil.endpoint(url)
            if (ep == null) {
                invalidUrl = true
                setStatus(StreamState.OFFLINE, "The stream address isn't valid. Check it in Settings.")
                return@launch
            }
            invalidUrl = false
            val err = NetUtil.tcpProbe(ep, 3000)
            if (!running) return@launch
            if (err != null) {
                scheduleRetry("Can't reach ${ep.host}:${ep.port} ($err)", portDown = true)
                return@launch
            }
            connectStartedAt = now()
            resetFreshness()
            awaitingPlayer = true
            try {
                player.play(url, hwDecode)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                scheduleRetry("Couldn't start the player (${e.javaClass.simpleName})")
            }
        }
    }

    /** 2 s, 4 s, 8 s, then 15 s: never longer, so a camera back from an update is picked up quickly. */
    private fun backoffMs(attempt: Int): Long = when (attempt) {
        1 -> 2_000L
        2 -> 4_000L
        3 -> 8_000L
        else -> 15_000L
    }

    private fun scheduleRetry(reason: String, portDown: Boolean = false) {
        if (!running) return
        retryJob?.cancel()
        awaitingPlayer = false
        try { player.stop() } catch (e: Exception) { logOnce("Stopping the player", e) }
        if (!NetworkMonitor.online.value) {
            EventLog.log(tag, "$reason; network is down, waiting")
            setStatus(StreamState.OFFLINE, "Network is down. Waiting for Wi-Fi\u2026")
            return
        }
        attempts++
        reconnects++
        val delayMs = backoffMs(attempts)
        // Log every try at first, then every 10th, so a 10-minute camera update doesn't fill the log.
        if (attempts <= 4 || attempts % 10 == 0) EventLog.log(tag, "$reason. Retry #$attempts in ${delayMs / 1000}s")
        setStatus(StreamState.RECONNECTING, "$reason\nRetrying in ${delayMs / 1000}s")
        retryJob = scope.launch {
            val until = now() + delayMs
            val ep = if (portDown) NetUtil.endpoint(url) else null
            if (ep != null) {
                // The camera wasn't answering at all (rebooting, updating): look every 3 s and go
                // as soon as it answers, instead of sitting out the rest of the wait.
                while (running && now() < until - 1_000) {
                    delay(min(3_000L, until - now()))
                    if (!running || now() >= until - 1_000) break
                    if (NetUtil.tcpProbe(ep, 1_500) == null) {
                        EventLog.log(tag, "Camera answers again; connecting now")
                        break
                    }
                }
            }
            val rest = until - now()
            if (ep == null && rest > 0) delay(rest)
            if (running) connect()
        }
    }

    /**
     * Twice a second: is a new picture on screen? Drives the LIVE / NOT LIVE indicator.
     * Uses the engine's count of displayed pictures. Engines that can't report it fall back to the
     * older "anything changed" marker, so the indicator never gets stuck on NOT LIVE because of a
     * missing counter.
     */
    private suspend fun freshnessLoop() {
        while (scope.isActive) {
            delay(500)
            if (!running) continue
            guarded("Picture check") { checkFreshness() }
        }
    }

    private fun checkFreshness() {
        val t = now()
        val frames = player.framesRendered()
        if (frames > 0) frameCounterWorks = true
        val bytes = player.bytesReceived()
        if (bytes >= 0) bytesKnown = true
        if (bytes >= 0 && bytes != lastBytes) {
            lastBytes = bytes
            lastBytesAt = t
        }
        val marker = player.progressMarker()
        if (marker != lastMarker) {
            lastMarker = marker
            lastMarkerAt = t
        }
        val newPicture = if (frameCounterWorks) {
            frames > 0 && frames != lastFrames
        } else {
            marker != Long.MIN_VALUE && lastMarkerAt == t && _status.value.state == StreamState.PLAYING
        }
        if (frameCounterWorks && frames >= 0) lastFrames = frames
        if (newPicture && _status.value.state == StreamState.PLAYING) {
            lastFrameAt = t
            lastFrameWall = System.currentTimeMillis()
        }
        publishHealth(t)
    }

    private fun publishHealth(t: Long) {
        val playing = _status.value.state == StreamState.PLAYING
        val hadFrame = lastFrameAt > 0
        val age = if (hadFrame) t - lastFrameAt else 0L
        val live = playing && hadFrame && age < freezeWarnMs
        val flowing = lastBytes != Long.MIN_VALUE && t - lastBytesAt < 3_000
        val next = VideoHealth(
            live = live,
            hadFrame = hadFrame,
            frozenSec = if (live || !hadFrame) 0 else (age / 1000).toInt(),
            lastFrameWallMs = lastFrameWall,
            dataStillFlowing = !live && flowing,
            softwareFallback = !hwDecode && camera.decoder == DecoderMode.AUTO,
            dataKnown = bytesKnown,
        )
        if (next != _health.value) _health.value = next
        if (playing) NetBudget.report(budgetKey, live)
    }

    /** Reconnects right away, without counting it as a failure (no wait, attempts reset). */
    private fun reconnectNow(why: String) {
        EventLog.log(tag, why)
        attempts = 0
        awaitingPlayer = false
        try { player.stop() } catch (e: Exception) { logOnce("Stopping the player", e) }
        connect()
    }

    private suspend fun watchdog() {
        while (scope.isActive) {
            delay(2_000)
            if (!running) continue
            guarded("Stream check") { checkStream() }
        }
    }

    private fun checkStream() {
        val t = now()
        when (_status.value.state) {
            StreamState.PLAYING -> {
                if (playingSince > 0 && t - playingSince > 30_000 && attempts != 0) attempts = 0
                // Two freezes a day apart aren't a failing decoder: forget old freezes after
                // 10 minutes of good video, so only freezes close together switch to software.
                if (decoderFreezes > 0 && hwDecode && playingSince > 0 && t - playingSince > 10 * 60_000L &&
                    lastFrameAt > 0 && t - lastFrameAt < freezeWarnMs
                ) decoderFreezes = 0
                val noPictureYet = lastFrameAt == 0L
                val since = if (noPictureYet) playingSince else lastFrameAt
                val lag = if (_health.value.live && playingSince > 0 && t - playingSince > 20_000) player.behindLiveMs() else -1L
                val lagLimit = max(4_000L, camera.latencyMs * 2L + 3_000L)
                lagChecks = if (lag > lagLimit) lagChecks + 1 else 0
                if (since > 0 && t - since > stallTimeoutMs) {
                    val flowing = lastBytes != Long.MIN_VALUE && t - lastBytesAt < 3_000
                    val what = if (noPictureYet) "No picture" else "Picture frozen"
                    val detail = if (flowing) " while data was still arriving" else ""
                    noteFreeze(if (bytesKnown) flowing else NetworkMonitor.online.value)
                    scheduleRetry("$what for ${(t - since) / 1000}s$detail")
                } else if (lagChecks >= 3 && t - lastCatchUpAt > 2 * 60_000L) {
                    // Pictures keep coming but ever later (6 s of checks above the limit).
                    lastCatchUpAt = t
                    lagChecks = 0
                    reconnectNow("Picture fell ${lag / 1000}s behind live; reconnecting to catch up")
                } else if (periodicRestartMs > 0 && playingSince > 0 && t - playingSince > periodicRestartMs) {
                    reconnectNow("Scheduled refresh")
                }
            }
            StreamState.CONNECTING -> {
                if (connectStartedAt > 0 && t - connectStartedAt > max(stallTimeoutMs, 20_000L)) {
                    scheduleRetry("Timed out opening the stream")
                }
            }
            StreamState.OFFLINE -> {
                if (!invalidUrl && offlineSince > 0) {
                    val online = NetworkMonitor.online.value
                    val wait = if (online) 30_000L else 60_000L
                    if (t - offlineSince > wait) {
                        EventLog.log(
                            tag,
                            if (online) "Still waiting although the network is up; trying again"
                            else "Network still reported down; checking the camera anyway"
                        )
                        attempts = 0
                        connect()
                    }
                }
            }
            else -> {}
        }
    }

    /**
     * Data arriving but no pictures twice in a row usually means the hardware decoder gave up
     * (common with corrupted keyframes over Wi-Fi). In Auto mode switch to software decoding.
     */
    private fun noteFreeze(dataFlowing: Boolean) {
        if (!dataFlowing || camera.decoder != DecoderMode.AUTO || !hwDecode) return
        decoderFreezes++
        if (decoderFreezes >= 2) {
            hwDecode = false
            val why = if (bytesKnown) "while data kept arriving" else "while the network was up"
            EventLog.log(tag, "Picture froze $decoderFreezes times $why; switching to software decoding")
        }
    }

    private fun onNetwork(online: Boolean) {
        if (!running) return
        val state = _status.value.state
        if (online && state == StreamState.OFFLINE && !invalidUrl) {
            EventLog.log(tag, "Network is back, reconnecting")
            attempts = 0
            connect()
        } else if (online && state == StreamState.RECONNECTING) {
            // Wi-Fi came back during a wait: no reason to sit out the rest of it.
            attempts = 0
            connect()
        } else if (!online && state != StreamState.PLAYING && state != StreamState.OFFLINE) {
            retryJob?.cancel()
            awaitingPlayer = false
            try { player.stop() } catch (e: Exception) { logOnce("Stopping the player", e) }
            setStatus(StreamState.OFFLINE, "Network is down. Waiting for Wi-Fi\u2026")
        }
        // While PLAYING, a network drop shows up as a frozen picture (NOT LIVE) within seconds and
        // the watchdog reconnects after the stall timeout.
    }

    // ---- player callbacks (re-posted to the main thread, ignored when stale) ----

    override fun onPlaying() {
        scope.launch {
            if (!running || !awaitingPlayer) return@launch
            if (playingSince == 0L) playingSince = now()
            if (_status.value.state != StreamState.PLAYING) {
                EventLog.log(tag, if (attempts > 4) "Playing again after $attempts tries" else "Playing")
            }
            setStatus(StreamState.PLAYING, "")
        }
    }

    override fun onFirstFrame() {
        scope.launch {
            if (!running || !awaitingPlayer) return@launch
            if (!frameCounterWorks && _status.value.state == StreamState.PLAYING) {
                lastFrameAt = now()
                lastFrameWall = System.currentTimeMillis()
            }
        }
    }

    override fun onError(message: String) {
        scope.launch { if (running && awaitingPlayer) scheduleRetry(message) }
    }

    override fun onEnded() {
        scope.launch { if (running && awaitingPlayer) scheduleRetry("Stream ended") }
    }
}
