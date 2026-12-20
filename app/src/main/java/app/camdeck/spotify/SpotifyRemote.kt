package app.camdeck.spotify

import android.content.Context
import android.os.SystemClock
import app.camdeck.data.Prefs
import app.camdeck.music.MusicPlayer
import app.camdeck.music.ShabbosGuard
import app.camdeck.util.DebugArea
import app.camdeck.util.DebugLog
import app.camdeck.util.EventLog
import app.camdeck.zemer.ZemerRemote
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

/** The remote's display state. Playing and pending contain only approved metadata. */
data class SpotifyState(
    val link: Link = Link.OFF,
    val message: String = "",
    val notice: String = "",
    val playing: Playing? = null,
    val pending: Pending? = null,
)

/** What the screen shows between asking for a song and Spotify confirming it. */
data class Pending(val title: String, val artists: String, val album: String, val art: String)

/** The connection / music lock shown to the player. */
enum class Link { OFF, NEEDS_LOGIN, NEEDS_DEVICE, READY, LOCKED }

/**
 * Controls the chosen tablet and keeps checking its playback even when the Spotify tab is off.
 * Only a judged, approved answer can supply playing metadata; requests use filtered library rows.
 * Network errors are handled without logging answers, ids, names or exception messages.
 */
object SpotifyRemote {
    private const val LOG_TAG = "Spotify"
    private const val MSG_CHECK = "Spotify: can't check what is playing right now"
    private const val MSG_STOPPED = "Stopped: that isn't on the approved list."
    private const val MSG_FAILED = "Spotify didn't start. Try again."
    private const val MSG_LOGIN = "Connect Spotify in Settings → Music."
    private const val MSG_DEVICE = "Choose this tablet's Spotify in Settings → Music."
    private const val MSG_EMPTY = "No songs available."
    private const val READY_WAIT_MS = 1_000L
    private const val SETUP_WAIT_MS = 5_000L
    private const val MAX_FAILURE_MS = 5_000L
    private const val STALE_WAIT_MS = 350L
    private const val LOCK_POLL_MS = 2_000L
    private const val POSITION_MS = 500L
    private const val MAX_PLAY_TRACKS = 100

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(SpotifyState())
    /** Slow-moving display data; progress has its own flow. */
    val state: StateFlow<SpotifyState> = _state
    private val _position = MutableStateFlow(0L)
    /** Local progress in milliseconds, without a network request. */
    val position: StateFlow<Long> = _position
    private val commandMutex = Mutex()
    private val commandEpoch = AtomicInteger()
    private val commandsInFlight = AtomicInteger()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var lastCommandAt = 0L
    @Volatile private var started = false

    // Short, non-suspending state changes share this monitor. No API call holds it.
    private val displayLock = Any()
    private var displayConfig: SpotifyConfig? = null
    private var readAt = 0L
    private var noticeUntil = 0L
    private data class Request(val id: String, val tappedAt: Long)
    private var pendingRequest: Request? = null

    // Only the poll coroutine changes these.
    private var ignoredStale = false
    private var outage = false
    private var failures = 0
    private var blockedSeen = false
    private var blockedLogged = false
    private var loggedLock: ShabbosGuard.Window? = null

    /** Starts the gate once, including restoring authentication before its first check. */
    @Synchronized fun start(context: Context) {
        if (started) return
        SpotifyAuth.init(context)
        started = true
        scope.launch {
            while (isActive) {
                val wait = try {
                    poll()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failedCheck(SpotifyPrefs.current())
                }
                withTimeoutOrNull(wait) { wake.receive() }
            }
        }
        scope.launch {
            SpotifyPrefs.load()
            SpotifyPrefs.config.collect {
                synchronized(displayLock) {
                    if (displayConfig != null && displayConfig != SpotifyPrefs.current()) clearDisplay()
                }
                wake.trySend(Unit)
            }
        }
        scope.launch {
            SpotifyAuth.login.collect { login ->
                synchronized(displayLock) {
                    if (login != SpotifyAuth.Login.SIGNED_IN && !hasLogin()) clearDisplay(Link.NEEDS_LOGIN)
                }
                wake.trySend(Unit)
            }
        }
        scope.launch {
            while (isActive) {
                delay(POSITION_MS)
                synchronized(displayLock) {
                    val now = SystemClock.elapsedRealtime()
                    val lock = if (_state.value.playing != null || pendingRequest != null) ShabbosGuard.blockedNow() else null
                    if (lock != null) {
                        clearDisplay(Link.LOCKED)
                        _state.update { it.copy(message = lockedMessage(lock)) }
                        wake.trySend(Unit)
                    }
                    expireDisplay(now)
                    if (displayConfig != null && displayConfig != SpotifyPrefs.current()) clearDisplay()
                    val p = _state.value.playing
                    if (p?.isPlaying == true) _position.value = progress(p, now)
                }
            }
        }
    }

    private fun progress(p: Playing, now: Long): Long =
        SpotifyRules.interpolateProgress(p.progressMs, readAt, now, p.durationMs, p.isPlaying)

    private fun lockedMessage(lock: ShabbosGuard.Window): String =
        "Music is locked for Shabbos / Yom Tov until " + ZemerRemote.whenText(lock.end) + "."

    private fun clearDisplay(link: Link = Link.OFF) {
        displayConfig = null
        pendingRequest = null
        noticeUntil = 0L
        _position.value = 0L
        _state.update { SpotifyState(link = link) }
    }

    private fun notice(text: String, now: Long) {
        noticeUntil = now + SpotifyRules.NOTICE_MS
        _state.update { it.copy(notice = text) }
    }

    private fun expireDisplay(now: Long) {
        if (noticeUntil != 0L && now >= noticeUntil) {
            noticeUntil = 0L
            _state.update { it.copy(notice = "") }
        }
        val request = pendingRequest ?: return
        if (SpotifyRules.pendingResult(request.id, request.tappedAt, now, null) == PendingResult.TIMED_OUT) {
            pendingRequest = null
            _state.update { it.copy(pending = null) }
            notice(MSG_FAILED, now)
        }
    }

    private fun hasLogin(): Boolean = try {
        SpotifyAuth.hasLogin()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    private fun readyError(cfg: SpotifyConfig): String? {
        ShabbosGuard.blockedNow()?.let { return lockedMessage(it) }
        if (!cfg.enabled || !hasLogin()) return MSG_LOGIN
        if (!cfg.hasDevice) return MSG_DEVICE
        return null
    }

    /** Only the poll or the setup test resolves a name; tapping a visible track never requests the device list. */
    private suspend fun resolveDevice(cfg: SpotifyConfig, setupTest: Boolean = false) {
        if (cfg.deviceId.isNotBlank() || cfg.deviceName.isBlank()) return
        val (code, devices) = SpotifyApi.devicesResult()
        val id = SpotifyRules.uniqueDeviceId(devices, cfg.deviceName)
        if (setupTest && sameConfig(cfg)) {
            val problem = if (code == 200 && id == null) Problem.NO_DEVICE
                else SpotifySetup.problemFromCode("devices", code, "")
            SpotifyAuth.reportProblem(problem)
        }
        if (id == null) return
        SpotifyPrefs.update { old ->
            if (old == cfg) old.copy(deviceId = id) else old
        }
    }

    private fun stale(epoch: Int): Boolean =
        SpotifyRules.isStale(epoch, commandEpoch.get(), commandsInFlight.get())

    private fun begin() {
        commandsInFlight.incrementAndGet()
        commandEpoch.incrementAndGet()
    }

    private fun finish() {
        lastCommandAt = SystemClock.elapsedRealtime()
        commandEpoch.incrementAndGet()
        commandsInFlight.decrementAndGet()
        wake.trySend(Unit)
    }

    private suspend fun poll(): Long {
        if (!Prefs.ready) return READY_WAIT_MS
        if (!hasLogin()) {
            synchronized(displayLock) { clearDisplay(Link.NEEDS_LOGIN) }
            return SETUP_WAIT_MS
        }
        resolveDevice(SpotifyPrefs.current())
        val cfg = SpotifyPrefs.current()
        if (cfg.deviceId.isBlank()) {
            synchronized(displayLock) { clearDisplay(Link.NEEDS_DEVICE) }
            return SETUP_WAIT_MS
        }
        SpotifyAuth.refreshAheadIfNeeded()
        // On a second consecutive check, take the mutex BEFORE reading. This gives the gate a turn without
        // acting on an old answer that might pause the newly requested approved song.
        if (ignoredStale) return commandMutex.withLock { checkPlayer(cfg, guarded = true) }
        return checkPlayer(cfg, guarded = false)
    }

    private suspend fun checkPlayer(cfg: SpotifyConfig, guarded: Boolean): Long {
        val epoch = commandEpoch.get()
        val began = SystemClock.elapsedRealtime()
        val body = SpotifyApi.player()
        DebugLog.d(DebugArea.SPOTIFY) { "Check took " + (SystemClock.elapsedRealtime() - began) + " ms" }
        val lock = ShabbosGuard.blockedNow()
        // Once an id is resolved, never treat a different device with the same name as the tablet.
        val decision = body?.let { SpotifyRules.judge(it, cfg.approvedIds, cfg.deviceId, "") }
        suspend fun applyAnswer(): Long {
            if (stale(epoch)) {
                ignoredStale = true
                DebugLog.d(DebugArea.SPOTIFY) { "Ignored a check that overlapped a command" }
                return STALE_WAIT_MS
            }
            ignoredStale = false
            if (!sameConfig(cfg) || ShabbosGuard.blockedNow() != lock) return STALE_WAIT_MS
            if (decision == null) return failedCheck(cfg)
            failures = 0
            outage = false
            publishDecision(cfg, decision, lock)
            if (loggedLock != lock) loggedLock = null
            if (decision.verdict != Verdict.BLOCKED) blockedLogged = false
            if (SpotifyRules.actionFor(decision, lock != null) == Action.PAUSE && sameConfig(cfg) &&
                ShabbosGuard.blockedNow() == lock) {
                val code = SpotifyApi.pause(cfg.deviceId) { sameConfig(cfg) && ShabbosGuard.blockedNow() == lock }
                if (error(code) == null) {
                    if (lock != null && loggedLock != lock) {
                        EventLog.log(LOG_TAG, "Spotify: paused for Shabbos / Yom Tov")
                        loggedLock = lock
                    } else if (lock == null && !blockedLogged) {
                        EventLog.log(LOG_TAG, "Spotify: stopped something that isn't approved")
                        blockedLogged = true
                        synchronized(displayLock) {
                            if (displayConfig == cfg && _state.value.link == Link.READY && _state.value.notice != MSG_STOPPED) {
                                notice(MSG_STOPPED, SystemClock.elapsedRealtime())
                            }
                        }
                    }
                } else {
                    DebugLog.d(DebugArea.SPOTIFY) { "Pause answered, code " + code }
                    synchronized(displayLock) {
                        if (displayConfig == cfg && _state.value.link == Link.READY) {
                            notice(error(code) ?: MSG_CHECK, SystemClock.elapsedRealtime())
                        }
                    }
                }
            }
            return if (lock != null) LOCK_POLL_MS else SpotifyRules.nextPollDelayMs(SystemClock.elapsedRealtime() - lastCommandAt)
        }
        return if (guarded) applyAnswer() else commandMutex.withLock { applyAnswer() }
    }

    private fun sameConfig(cfg: SpotifyConfig): Boolean = SpotifyPrefs.current() == cfg && hasLogin()

    private fun failedCheck(cfg: SpotifyConfig): Long {
        if (!outage) EventLog.log(LOG_TAG, MSG_CHECK)
        outage = true
        failures++
        synchronized(displayLock) {
            if (sameConfig(cfg)) {
                val lock = ShabbosGuard.blockedNow()
                if (displayConfig != cfg) clearDisplay()
                displayConfig = cfg
                val link = if (lock != null) Link.LOCKED else if (cfg.enabled) Link.READY else Link.OFF
                if (link != Link.READY) pendingRequest = null
                _position.value = 0L
                _state.update { it.copy(link = link, message = lock?.let(::lockedMessage) ?: MSG_CHECK,
                    playing = null, pending = if (link == Link.READY) it.pending else null) }
            }
        }
        return SpotifyRules.backoffMs(failures).coerceAtMost(MAX_FAILURE_MS)
    }

    private fun publishDecision(cfg: SpotifyConfig, d: Decision, lock: ShabbosGuard.Window?) = synchronized(displayLock) {
        if (!sameConfig(cfg) || ShabbosGuard.blockedNow() != lock) return@synchronized
        if (displayConfig != cfg) clearDisplay()
        displayConfig = cfg
        val now = SystemClock.elapsedRealtime()
        val link = if (lock != null) Link.LOCKED else if (cfg.enabled) Link.READY else Link.OFF
        val allowed = if (link == Link.READY && d.verdict == Verdict.ALLOWED) d.playing else null
        expireDisplay(now)
        val hadPending = pendingRequest != null
        if (link != Link.READY || d.verdict == Verdict.BLOCKED) {
            pendingRequest = null
        } else {
            pendingRequest?.let { request ->
                if (SpotifyRules.pendingResult(request.id, request.tappedAt, now, d) == PendingResult.STARTED) {
                    DebugLog.d(DebugArea.SPOTIFY) { "Song playing " + (now - request.tappedAt) + " ms after the tap" }
                    pendingRequest = null
                }
            }
        }
        if (link == Link.READY && d.verdict == Verdict.BLOCKED && (!blockedSeen || hadPending)) notice(MSG_STOPPED, now)
        blockedSeen = link == Link.READY && d.verdict == Verdict.BLOCKED
        readAt = now
        _position.value = allowed?.progressMs ?: 0L
        _state.update { it.copy(link = link, message = lock?.let(::lockedMessage) ?: "",
            playing = allowed, pending = if (pendingRequest != null) it.pending else null,
            notice = if (link == Link.READY) it.notice else "") }
    }

    private fun error(code: Int): String? = when (code) {
        200, 204 -> null
        404 -> "Open the Spotify app on this tablet once, then try again."
        403 -> "Spotify Premium is needed."
        429 -> "Spotify is busy, try again in a moment."
        else -> MSG_FAILED
    }

    /** Starts only a queue already approved in memory, with no library or device request on the tap path. */
    suspend fun playTracks(tracks: List<TrackRow>, startIndex: Int, info: Pending): String? =
        playTracks(tracks, startIndex, info, setupTest = false)

    private suspend fun playTracks(tracks: List<TrackRow>, startIndex: Int, info: Pending, setupTest: Boolean): String? {
        val tappedAt = SystemClock.elapsedRealtime()
        DebugLog.d(DebugArea.SPOTIFY) { "Play asked" }
        return withContext(Dispatchers.Default) {
            commandMutex.withLock {
                val cfg = SpotifyPrefs.current()
                readyError(cfg)?.let { return@withLock it }
                if (cfg.deviceId.isBlank()) return@withLock MSG_DEVICE
                val rows = tracks.toList()
                val (album, artist) = SpotifyLibrary.approvedAlbumForTracks(rows, cfg) ?: return@withLock MSG_EMPTY
                val uris = rows.map { it.uri }.take(MAX_PLAY_TRACKS)
                val index = startIndex.takeIf { it in uris.indices } ?: 0
                val row = rows[index]
                // Never take an unchecked title, artist, album or picture from the caller.
                val safe = info.copy(title = row.name, artists = artist.name, album = album.name, art = album.art)
                begin()
                try {
                    synchronized(displayLock) {
                        if (!sameConfig(cfg) || ShabbosGuard.blockedNow() != null) return@withLock MSG_FAILED
                        if (displayConfig != cfg) clearDisplay()
                        displayConfig = cfg
                        pendingRequest = Request(row.id, tappedAt)
                        noticeUntil = 0L
                        _state.update { it.copy(link = Link.READY, pending = safe, notice = "", message = "") }
                    }
                    // Both the setup test and the fast track-tap path use this checked request.
                    withContext(Dispatchers.Main) {
                        if (sameConfig(cfg) && ShabbosGuard.blockedNow() == null) MusicPlayer.pauseForOtherSource()
                    }
                    val code = if (sameConfig(cfg) && ShabbosGuard.blockedNow() == null) {
                        var sent = false
                        SpotifyApi.play(cfg.deviceId, uris, index) {
                            val allowed = sameConfig(cfg) && ShabbosGuard.blockedNow() == null &&
                                SystemClock.elapsedRealtime() - tappedAt < SpotifyRules.NOTICE_MS
                            if (allowed && !sent) {
                                DebugLog.d(DebugArea.SPOTIFY) { "Play request sent after " + (SystemClock.elapsedRealtime() - tappedAt) + " ms" }
                                sent = true
                            }
                            allowed
                        }
                    } else SpotifyApi.CODE_FAILED
                    DebugLog.d(DebugArea.SPOTIFY) { "Play answered " + (SystemClock.elapsedRealtime() - tappedAt) + " ms later, code " + code }
                    val message = error(code)
                    // A failed refresh may have signed us out with LOGIN_EXPIRED; do not overwrite it with NETWORK.
                    if (setupTest && sameConfig(cfg) && ShabbosGuard.blockedNow() == null) {
                        SpotifyAuth.reportProblem(SpotifySetup.problemFromCode("play", code, ""))
                    }
                    if (message != null) failPending(cfg, message)
                    message
                } catch (e: CancellationException) {
                    failPending(cfg, null)
                    throw e
                } catch (_: Exception) {
                    failPending(cfg, MSG_FAILED)
                    MSG_FAILED
                } finally { finish() }
            }
        }
    }

    private fun failPending(cfg: SpotifyConfig, message: String?) = synchronized(displayLock) {
        if (displayConfig != cfg || !sameConfig(cfg)) return@synchronized
        pendingRequest = null
        _state.update { it.copy(pending = null) }
        if (message != null) notice(message, SystemClock.elapsedRealtime())
    }

    /** The setup test loads the album first; ordinary track taps use playTracks instead. */
    suspend fun playAlbum(albumId: String, startTrackId: String?): String? = withContext(Dispatchers.Default) {
        val cfg = SpotifyPrefs.current()
        readyError(cfg)?.let {
            if (it == MSG_DEVICE) SpotifyAuth.reportProblem(Problem.NO_DEVICE)
            return@withContext it
        }
        SpotifyAuth.reportProblem(Problem.NONE)
        resolveDevice(cfg, setupTest = true)
        if (SpotifyPrefs.current().deviceId.isBlank()) return@withContext MSG_DEVICE
        val tracks = SpotifyLibrary.tracks(albumId)
        if (tracks.isEmpty()) return@withContext MSG_EMPTY
        val index = tracks.indexOfFirst { it.id == startTrackId }.takeIf { it in 0 until MAX_PLAY_TRACKS } ?: 0
        playTracks(tracks, index, Pending("", "", "", ""), setupTest = true)
    }

    private suspend fun command(requirePlaying: Boolean = false, optimistic: (Playing?) -> Playing?, send: suspend (String, () -> Boolean) -> Int) {
        withContext(Dispatchers.Default) {
            commandMutex.withLock {
                val cfg = SpotifyPrefs.current()
                if (readyError(cfg) != null) return@withLock
                resolveDevice(cfg)
                val selected = SpotifyPrefs.current()
                if (selected != cfg.copy(deviceId = selected.deviceId) || selected.deviceId.isBlank() ||
                    readyError(selected) != null) return@withLock
                val began = SystemClock.elapsedRealtime()
                begin()
                var previous: Playing? = null
                try {
                    previous = synchronized(displayLock) {
                        if (!sameConfig(selected) || ShabbosGuard.blockedNow() != null) return@withLock
                        if (requirePlaying && (displayConfig != selected || _state.value.playing == null)) return@withLock
                        if (displayConfig != selected) clearDisplay()
                        displayConfig = selected
                        val p = _state.value.playing
                        val snapshot = p?.copy(progressMs = progress(p, began))
                        pendingRequest = null
                        _state.update { it.copy(link = Link.READY, playing = optimistic(snapshot), pending = null, notice = "") }
                        noticeUntil = 0L
                        readAt = began
                        _position.value = _state.value.playing?.progressMs ?: 0L
                        snapshot
                    }
                    val allowed = { sameConfig(selected) && ShabbosGuard.blockedNow() == null }
                    val code = if (allowed()) send(selected.deviceId, allowed) else SpotifyApi.CODE_FAILED
                    error(code)?.let { restore(selected, previous, it) }
                } catch (e: CancellationException) {
                    restore(selected, previous, null)
                    throw e
                } catch (_: Exception) {
                    restore(selected, previous, MSG_FAILED)
                } finally {
                    finish()
                    DebugLog.d(DebugArea.SPOTIFY) { "Command took " + (SystemClock.elapsedRealtime() - began) + " ms" }
                }
            }
        }
    }

    private fun restore(cfg: SpotifyConfig, previous: Playing?, message: String?) = synchronized(displayLock) {
        if (displayConfig == cfg && sameConfig(cfg) && ShabbosGuard.blockedNow() == null) {
            readAt = SystemClock.elapsedRealtime()
            _position.value = previous?.progressMs ?: 0L
            _state.update { it.copy(playing = previous) }
            if (message != null) notice(message, readAt)
        }
    }

    /** Handover from another player; no action when Spotify is disabled or disconnected. */
    fun pauseFromOtherSource() { scope.launch { pause() } }
    /** Pause the selected device and reflect the change immediately. */
    suspend fun pause() = command(optimistic = { it?.copy(isPlaying = false) }) { device, allowed -> SpotifyApi.pause(device, allowed) }
    /** Resume only when the remote has approved playing metadata. */
    suspend fun resume() {
        command(requirePlaying = true, optimistic = { it?.copy(isPlaying = true) }) { device, allowed ->
            withContext(Dispatchers.Main) { if (allowed()) MusicPlayer.pauseForOtherSource() }
            SpotifyApi.resume(device, allowed)
        }
    }
    /** Show an immediate transition without guessing the title of the next song. */
    suspend fun next() = command(optimistic = { null }) { device, allowed -> SpotifyApi.next(device, allowed) }
    /** Show an immediate transition without guessing the title of the previous song. */
    suspend fun previous() = command(optimistic = { null }) { device, allowed -> SpotifyApi.previous(device, allowed) }
    /** Reflect the shuffle setting immediately; undo it if Spotify refuses it. */
    suspend fun setShuffle(on: Boolean) = command(optimistic = { it?.copy(shuffle = on) }) { device, allowed -> SpotifyApi.shuffle(device, on, allowed) }
    /** Reflect the repeat setting immediately; undo it if Spotify refuses it. */
    suspend fun setRepeat(mode: String) = command(optimistic = { it?.copy(repeat = mode) }) { device, allowed -> SpotifyApi.repeat(device, mode, allowed) }
}
