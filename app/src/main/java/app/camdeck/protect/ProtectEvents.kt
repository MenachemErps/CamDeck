package app.camdeck.protect

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.camdeck.data.Secrets
import app.camdeck.util.DebugArea
import app.camdeck.util.DebugLog
import app.camdeck.util.EventLog
import app.camdeck.util.NetworkMonitor
import app.camdeck.util.Opened
import app.camdeck.util.SecretCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlin.math.abs

enum class StripSide { LEFT, RIGHT }

/**
 * Settings for UniFi Protect detections. Kept in their own preferences file, so the API key is never part of a
 * settings export and nothing here can disturb the main settings.
 */
data class ProtectConfig(
    val enabled: Boolean = false,
    val host: String = "",
    val apiKey: String = "",
    val peopleOnly: Boolean = true,
    val side: StripSide = StripSide.LEFT,
    val keepMinutes: Int = 60,
    val maxShown: Int = 5,
    val trustSelfSigned: Boolean = true,
    /** CamDeck camera id -> Protect camera id. "*" = all Protect cameras, "" = none. Missing = all. */
    val links: Map<String, String> = emptyMap(),
    /** The big picture opened from the strip closes by itself after this many seconds. */
    val closeSeconds: Int = 30,
) {
    val ready: Boolean get() = enabled && host.isNotBlank() && apiKey.isNotBlank()

    /** Only what the connection itself depends on: changing the strip side or filters doesn't reconnect. */
    val connectionKey: String get() = listOf(ready, host.trim(), apiKey.trim(), trustSelfSigned).joinToString("|")

    fun linkFor(cameraId: String): String = links[cameraId] ?: "*"
}

/**
 * The UniFi detection settings.
 *
 * A damaged camera-links entry is skipped on its own (every camera then uses all Protect cameras, as with no links set). Before, it made
 * the whole read fail, the defaults were used, and the next change in Settings saved them over the file, erasing the API key too.
 * If the file can't be read at all, nothing is ever saved over it until the app restarts: changes still apply on screen, and the log
 * says so.
 */
object ProtectPrefs {
    private const val FILE = "protect_events"

    /** Where a locked API key that couldn't be unlocked is held (see [app.camdeck.data.SecretFields]). */
    private const val HELD_KEY = "protect:apiKey"
    private val _config = MutableStateFlow(ProtectConfig())
    val config: StateFlow<ProtectConfig> = _config
    @Volatile private var loaded = false
    @Volatile private var appContext: Context? = null

    /** True when the saved settings couldn't be read: then nothing is written, so they aren't replaced by the defaults. */
    @Volatile private var readFailed = false
    @Volatile private var readFailedLogged = false

    /** Reads the saved settings once. Safe to call from every screen that needs them. */
    fun init(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val app = context.applicationContext
            appContext = app
            _config.value = try {
                read(app)
            } catch (e: Exception) {
                readFailed = true
                EventLog.log("UniFi", "Couldn't read the detection settings (${e.javaClass.simpleName}); using defaults and leaving the saved ones as they are")
                ProtectConfig()
            }
            if (!readFailed) lockOldKey(app)
            loaded = true
        }
    }

    /**
     * A key saved by an older version is plain text: save it again so it is locked with the tablet's key store.
     * Only when the key was read (a failed read leaves the defaults, which must never be saved over it).
     */
    private fun lockOldKey(app: Context) {
        try {
            val saved = app.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString("apiKey", "").orEmpty()
            if (saved.isNotEmpty() && !SecretCodec.isSealed(saved) && _config.value.apiKey == saved.trim()) write(app, _config.value)
        } catch (_: Exception) {
        }
    }

    fun update(change: (ProtectConfig) -> ProtectConfig) {
        val next = change(_config.value)
        _config.value = next
        val app = appContext ?: return
        if (readFailed) {
            if (!readFailedLogged) {
                readFailedLogged = true
                EventLog.log("UniFi", "Detection settings changed but not saved: the saved ones couldn't be read, so they are kept as they are")
            }
            return
        }
        try {
            write(app, next)
        } catch (e: Exception) {
            EventLog.log("UniFi", "Couldn't save the detection settings (${e.javaClass.simpleName})")
        }
    }

    /** True while a saved, locked API key is being held because it couldn't be unlocked (which is not the same as no key at all). */
    fun keyHeld(): Boolean = Secrets.fields.heldText(HELD_KEY) != null

    /**
     * Tries once more to unlock a held API key. The key store may simply not have been ready when the app started (right after the
     * tablet booted), and before, the detections then stayed off until the app was restarted. Returns true when the key is available now.
     * A key typed in the meantime is left alone.
     */
    fun retryKey(): Boolean {
        val app = appContext ?: return false
        if (!keyHeld()) return false
        return try {
            val saved = app.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString("apiKey", "").orEmpty()
            when (val k = Secrets.fields.openValue(saved)) {
                is Opened.Value -> {
                    if (k.text.isBlank()) {
                        false
                    } else {
                        Secrets.fields.release(HELD_KEY)
                        synchronized(this) {
                            if (_config.value.apiKey.isBlank()) _config.value = _config.value.copy(apiKey = k.text)
                        }
                        EventLog.log("UniFi", "The saved API key could be unlocked now")
                        true
                    }
                }
                Opened.Unreadable -> false
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun read(context: Context): ProtectConfig {
        val sp = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val links = mutableMapOf<String, String>()
        val raw = sp.getString("links", null)
        if (!raw.isNullOrBlank()) {
            // A damaged links entry is skipped on its own; it must not make the API key and the rest look unreadable.
            try {
                val o = JSONObject(raw)
                o.keys().forEach { k -> links[k] = o.optString(k, "*") }
            } catch (_: Exception) {
                links.clear()
                EventLog.log("UniFi", "The saved camera links couldn't be read; every camera shows all Protect cameras until they are set again")
            }
        }
        // The key is saved locked. One that can't be unlocked (the key store isn't ready, a reinstall, another tablet) comes
        // back blank, but its locked text is held and written back as it was, so it isn't lost.
        val savedKey = sp.getString("apiKey", "").orEmpty()
        val apiKey = when (val k = Secrets.fields.openValue(savedKey)) {
            is Opened.Value -> {
                Secrets.fields.release(HELD_KEY)
                k.text
            }
            Opened.Unreadable -> {
                Secrets.fields.hold(HELD_KEY, savedKey)
                if (!sp.contains("apiKey_locked")) sp.edit().putString("apiKey_locked", savedKey).apply()
                EventLog.log("UniFi", "The saved API key couldn't be unlocked right now. It is kept as it is and tried again every 15 seconds for a few minutes; a restart tries again too. After a reinstall, restore your key backup in Settings \u2192 Backup.")
                ""
            }
        }
        return ProtectConfig(
            enabled = sp.getBoolean("enabled", false),
            host = sp.getString("host", "").orEmpty(),
            apiKey = apiKey,
            peopleOnly = sp.getBoolean("peopleOnly", true),
            side = if (sp.getString("side", "LEFT") == "RIGHT") StripSide.RIGHT else StripSide.LEFT,
            keepMinutes = DetectionLimits.clampKeep(sp.getInt("keepMinutes", 60)),
            maxShown = DetectionLimits.clampShown(sp.getInt("maxShown", 5)),
            trustSelfSigned = sp.getBoolean("trustSelfSigned", true),
            links = links,
            closeSeconds = sp.getInt("closeSeconds", 30).coerceIn(5, 300),
        )
    }

    private fun write(context: Context, c: ProtectConfig) {
        val links = JSONObject()
        c.links.forEach { (k, v) -> links.put(k, v) }
        val key = c.apiKey.trim()
        // A blank key that couldn't be unlocked is written back as it was; a new key replaces it.
        val storedKey = if (key.isEmpty()) {
            Secrets.fields.heldText(HELD_KEY).orEmpty()
        } else {
            Secrets.fields.release(HELD_KEY)
            Secrets.fields.sealValue(key)
        }
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putBoolean("enabled", c.enabled)
            .putString("host", c.host.trim())
            .putString("apiKey", storedKey)
            .putBoolean("peopleOnly", c.peopleOnly)
            .putString("side", c.side.name)
            .putInt("keepMinutes", DetectionLimits.clampKeep(c.keepMinutes))
            .putInt("maxShown", DetectionLimits.clampShown(c.maxShown))
            .putBoolean("trustSelfSigned", c.trustSelfSigned)
            .putString("links", links.toString())
            .putInt("closeSeconds", c.closeSeconds.coerceIn(5, 300))
            .apply()
    }
}

/** One detection shown in the strip. [image] stays null until the picture arrives (or for good, if it fails). */
data class Detection(
    val id: String,
    val cameraId: String,
    val cameraName: String,
    val label: String,
    val person: Boolean,
    val at: Long,
    val image: ImageBitmap? = null,
    val imageFailed: Boolean = false,
)

/**
 * One event message from Protect, reduced to what CamDeck needs. Pure: no Android, so it is unit tested.
 * [end] is 0 while the event is still going on (Protect leaves it out or sends null), the time it ended otherwise.
 */
data class ParsedEvent(
    val id: String,
    val cameraId: String,
    val type: String,
    val kinds: List<String>,
    val start: Long,
    val end: Long = 0L,
)

/**
 * A camera's stream addresses as the console gives them. Empty means "not available". Pure, so it is unit tested.
 */
data class StreamUrls(val high: String = "", val medium: String = "", val low: String = "") {
    /** The sharpest stream there is: for the big view. */
    val main: String get() = high.ifBlank { medium.ifBlank { low } }

    /** The lighter stream for the grid, only when it really is a different stream from [main]. */
    val grid: String get() = low.ifBlank { medium }.let { if (it == main) "" else it }

    /** This one with the values that [other] has filled in. */
    fun overlay(other: StreamUrls): StreamUrls =
        StreamUrls(other.high.ifBlank { high }, other.medium.ifBlank { medium }, other.low.ifBlank { low })
}

/** What asking the console for a camera's streams came to: the addresses, or [error] in plain words. */
class StreamLookup(val urls: StreamUrls, val error: String?)

object ProtectParse {
    // Built in pieces on purpose: some upload paths replace a literal scheme-plus-host with a placeholder,
    // which is what broke the first version of this function.
    private val HTTPS = "https" + ":" + "/" + "/"
    const val API_PATH = "/proxy/protect/integration/v1"

    /**
     * The console's integration API base address from what the user typed: a bare IP or name, optionally with
     * a scheme, port or trailing path. Always https. Throws IllegalArgumentException when nothing usable is left;
     * every caller catches it and shows "That console address isn't valid."
     */
    fun base(host: String): String {
        var h = host.trim()
        for (p in listOf("https:", "http:")) if (h.startsWith(p, ignoreCase = true)) { h = h.substring(p.length); break }
        h = h.trimStart('/').substringBefore('/').trim()
        require(h.isNotEmpty() && h.none { it.isWhitespace() }) { "Bad console address" }
        return HTTPS + h + API_PATH
    }

    /**
     * The stream addresses in the console's answer to the RTSPS-stream calls ({"high": ..., "medium": ..., "low": ...},
     * a quality that isn't made yet being null). Anything that isn't an rtsp address is ignored. Never throws.
     */
    fun streams(text: String): StreamUrls {
        val o = try { JSONObject(text) } catch (_: Exception) { return StreamUrls() }
        fun pick(key: String): String {
            if (o.isNull(key)) return ""
            val v = o.optString(key).trim()
            return if (v.startsWith("rtsp", ignoreCase = true)) v else ""
        }
        return StreamUrls(pick("high"), pick("medium"), pick("low"))
    }

    /** Null for anything that isn't a readable event (bad JSON, device updates, missing id). Never throws. */
    fun parse(text: String): ParsedEvent? {
        val o = try { JSONObject(text) } catch (_: Exception) { return null }
        val item = o.optJSONObject("item") ?: return null
        val model = item.optString("modelKey", "event")
        if (model.isNotEmpty() && model != "event") return null
        val id = item.optString("id")
        if (id.isBlank()) return null
        val kinds = mutableListOf<String>()
        item.optJSONArray("smartDetectTypes")?.let { a ->
            for (i in 0 until a.length()) a.optString(i).takeIf { it.isNotBlank() }?.let { kinds += it }
        }
        val camera = item.optString("device").ifBlank { item.optString("camera").ifBlank { item.optString("cameraId") } }
        return ParsedEvent(id, camera, item.optString("type"), kinds, item.optLong("start", 0L), item.optLong("end", 0L).coerceAtLeast(0L))
    }

    fun isPerson(e: ParsedEvent): Boolean = e.kinds.any { it.equals("person", ignoreCase = true) }

    /** Whether the event is shown at all (see [EventJudge] for the rules, which don't depend on one exact spelling of the type). */
    fun wanted(e: ParsedEvent, peopleOnly: Boolean): Boolean = EventJudge.judge(e, peopleOnly) == Verdict.SHOW

    fun label(e: ParsedEvent): String = when {
        isPerson(e) -> "Person"
        e.kinds.isNotEmpty() -> e.kinds.first().replaceFirstChar { it.uppercase() }
        EventJudge.isRing(e.type) -> "Doorbell"
        else -> "Motion"
    }

    /**
     * All of [input], or null when it is longer than [max] bytes. Never holds more than [max] plus one block in memory, so a
     * huge or endless answer can't use up the tablet's memory the way reading it first and measuring it afterwards could.
     */
    fun readCapped(input: InputStream, max: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream(minOf(max, 64 * 1024).coerceAtLeast(32))
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > max) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}

/**
 * Live detections from UniFi Protect's local integration API: a WebSocket of events, plus a picture for each detection.
 *
 * Connecting: nothing is registered or paired with the console. The API key is sent with every request (X-API-Key), so each connection
 * simply authenticates itself. The connection is opened by the dashboard ([app.camdeck.ui.ProtectEventsRunner]) whenever the feature is on,
 * the address and key are set and the home screen is showing: at every start, after an update, after a reboot, and again by itself
 * whenever it drops (see the retry rules below). "Test connection" in Settings is not needed for events; it only loads the camera names
 * for the linking list, which every connection also does.
 *
 * Which events become detections ([EventJudge], docs/detections.md): the rules don't depend on one exact spelling of the event type, and
 * the live status line in Settings counts what the console really sends, what was shown and why the rest was skipped ([EventTally]).
 * Each new combination of type and kind is also written once to Diagnostics.
 *
 * Pictures: a live snapshot of the camera is fetched the moment a detection arrives (up to three tries), so the strip shows
 * something at once. Protect's own saved picture of the event ([thumbnail]) most likely doesn't exist until the event has
 * ended, so it is asked for when the event's update message says it ended ([ParsedEvent.end]), and once after
 * [THUMB_FALLBACK_MS] if no such message ever comes; when it loads it replaces the snapshot, when it doesn't the snapshot stays, and
 * when there is still no picture at all, the snapshot is tried once more. With "only the first" or "only the latest" of a visit
 * ([DetectionGrouping]), a chosen detection that still has no picture shows the picture of its neighbour in the visit.
 * If the console never gives an event picture (three events in a row where every try fails, and none ever worked), CamDeck stops asking
 * for them until the connection restarts.
 *
 * What is kept ([retain], [DetectionLimits]): per camera twice what the strip shows (12 to 60), at most 120 in all, so one camera that
 * reports a lot of plain motion can't push the others' out; and at most 48 MB of pictures in memory, the oldest dropped first
 * ([DetectionBudget]). Pictures are decoded at 565 (two bytes a pixel) at 480 to 960 pixels wide, which is plenty for a thumbnail, so
 * a day of detections from several cameras fits. How long they stay is the "keep for" setting, up to 24 hours.
 *
 * Failure handling: nothing here can take the display down. Every network step has its own timeout, every error is
 * caught, logged once per kind and shown as a status line in Settings, and the connection is retried after 5 s,
 * 10 s ... at most every 2 minutes (after 30 s, then up to every 10 minutes, when the console refuses the API key). While the tablet has
 * no network the wait ends as soon as the network is back (after 2 s), not after the full wait. One message that
 * can't be handled is logged and the connection goes on. A picture that fails leaves a placeholder thumbnail. The camera video
 * never waits on any of this, and with the feature off CamDeck doesn't connect to Protect at all. Picture work runs in its own scope
 * (with a handler that only logs), so a slow or waiting picture never holds up a reconnect, and a picture answer is never read
 * beyond [MAX_PICTURE_BYTES]. Every client made here is released when its work ends ([release]), including Test connection's
 * (review BUG-3: before, each tap left a client's threads and connections behind).
 *
 * Not collected: events that happen while the home screen isn't showing (Settings open, another app in front, the tablet off), because the
 * feed only runs while the dashboard is on screen and the integration API sends new events only.
 *
 * Threading: [run] is started from the dashboard (the main thread), but all of its work, including reading every
 * WebSocket message as JSON, runs on [Dispatchers.Default]. Protect sends an update for every event while it lasts,
 * so before, a busy driveway parsed JSON on the same thread that draws the screen.
 *
 * With "UniFi detection strip" switched on in Settings > Diagnostics > More logging ([DebugLog]), it also writes every message with
 * the reason it was shown or skipped, each connection step, and each picture try with its time. Off, that costs nothing.
 */
object ProtectEvents {
    private const val TAG = "UniFi"
    private const val OPEN = "\u0000open"

    /** A picture answer bigger than this is refused, and never read in full. */
    private const val MAX_PICTURE_BYTES = 10_000_000

    /** With no "event ended" message, the event's own picture is asked for once after this long. */
    private const val THUMB_FALLBACK_MS = 45_000L

    /** After this many events whose own picture never came (and none ever has), it isn't asked for again until reconnect. */
    private const val THUMB_MAX_MISSES = 3

    /** When the network comes back, the next connection try waits this long first, so a network that is still settling isn't hit at once. */
    private const val NETWORK_SETTLE_MS = 2_000L

    /** When the event's own picture is asked for once it should exist: at once, then after these waits. */
    private val THUMB_TRIES = longArrayOf(0L, 2_500L, 6_000L)

    /** The live snapshot of a new detection: at once, then after these waits if it didn't come. */
    private val SNAPSHOT_TRIES = longArrayOf(0L, 1_500L, 4_000L)

    /** "3:45 PM" for the status line. Made once and safe on any thread (review BUG-6: a new formatter was made for every message). */
    private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.US)

    private val _detections = MutableStateFlow<List<Detection>>(emptyList())
    val detections: StateFlow<List<Detection>> = _detections

    private val _status = MutableStateFlow("Off")
    val status: StateFlow<String> = _status

    /** Protect camera id -> name, from the last successful look-up. */
    private val _cameras = MutableStateFlow<Map<String, String>>(emptyMap())
    val cameras: StateFlow<Map<String, String>> = _cameras

    /** At most two picture downloads at a time, so a burst of detections can't flood the network. */
    private val pictureGate = Semaphore(2)
    @Volatile private var lastLogged = ""

    /** What this connection has received so far (see [EventTally]); a new one for every run of the loop. */
    @Volatile private var tally = EventTally()
    @Volatile private var skewLogged = false

    /** True once the memory limit has dropped pictures during this run, so it is said once. */
    private val memoryLimitLogged = AtomicBoolean(false)

    /** Event pictures: true once one has loaded on this console; events whose own picture never came are counted until then. */
    @Volatile private var thumbWorks = false
    private val thumbMisses = AtomicInteger(0)

    /** What has been asked for one event's picture. */
    private class PictureState {
        val endAsked = AtomicBoolean(false)
        val fallbackAsked = AtomicBoolean(false)
        @Volatile var done = false
        @Volatile var fallback: Job? = null
    }

    /** Per event id. Only touched by [handle], which runs one message at a time. */
    private val states = HashMap<String, PictureState>()

    private class HttpError(val code: Int) : Exception("HTTP $code")

    fun clear() {
        _detections.value = emptyList()
        _status.value = "Off"
    }

    /**
     * What stays in memory: the newest detections of every camera (per camera twice what the strip shows, at most 120 in all), then, if
     * their pictures are more than the memory budget, only the newest of them ([DetectionBudget]). Per camera, so a camera that sends a lot of
     * events (plain motion on a busy road) can't push a quiet camera's detections out of the list. Free of side effects apart from one line
     * in the log the first time the budget drops something (the caller may run it again).
     */
    private fun retain(list: List<Detection>): List<Detection> {
        val perCamera = DetectionLimits.rawPerCamera(ProtectPrefs.config.value.maxShown)
        val counted = DetectionIndex.newestPerCamera(list, perCamera, DetectionLimits.MAX_KEPT_ALL, { it.cameraId }, { it.at })
        val fit = DetectionBudget.trim(counted, DetectionLimits.MEMORY_BUDGET_BYTES, { pictureBytes(it.image) }, { it.at })
        if (fit.size < counted.size && memoryLimitLogged.compareAndSet(false, true)) {
            log("The pictures of the detections need more than " + DetectionLimits.MEMORY_BUDGET_BYTES / (1024 * 1024) + " MB, so the oldest are dropped first")
            DebugLog.d(DebugArea.STRIP) { "Memory limit: " + counted.size + " detections would be kept, " + fit.size + " fit in the budget" }
        }
        return fit
    }

    /** Puts detections saved before a restart back in the strip (merged with any that arrived meanwhile). */
    fun restore(list: List<Detection>) {
        if (list.isEmpty()) return
        _detections.update { cur -> retain((cur + list).distinctBy { it.id }) }
    }

    /** Drops detections older than the "keep for" setting (10 minutes to 24 hours). */
    fun prune() {
        val keep = DetectionLimits.keepMs(ProtectPrefs.config.value.keepMinutes)
        val cutoff = System.currentTimeMillis() - keep
        _detections.update { list -> if (list.all { it.at >= cutoff }) list else list.filter { it.at >= cutoff } }
    }

    private fun log(msg: String) {
        if (msg == lastLogged) return
        lastLogged = msg
        EventLog.log(TAG, msg)
    }

    /** The status line while connected: what has arrived so far, so Settings can say why something doesn't show. */
    private fun publishStatus() {
        val last = tally.lastAt
        val lastText = if (last > 0L) {
            val t = try { TIME_FMT.format(Instant.ofEpochMilli(last).atZone(ZoneId.systemDefault())) } catch (_: Exception) { "" }
            if (t.isEmpty()) "" else " Last: $t."
        } else ""
        _status.value = "Connected. " + tally.summary() + "." + lastText
    }

    /** Milliseconds since [t0] (a System.nanoTime() reading), for the detailed log. */
    private fun ms(t0: Long): Long = (System.nanoTime() - t0) / 1_000_000L

    /** Also used by [ProtectClips] for its own, separate client (made with this, then changed for a long download). */
    internal fun client(cfg: ProtectConfig): OkHttpClient {
        val b = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .pingInterval(30, TimeUnit.SECONDS)
        if (cfg.trustSelfSigned) {
            // UniFi consoles ship a self-signed certificate. Only this client (used only for the console address the
            // user entered) accepts it; the rest of the app keeps normal certificate checks.
            val tm = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
            }
            val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(tm), SecureRandom()) }
            b.sslSocketFactory(ssl.socketFactory, tm).hostnameVerifier { _, _ -> true }
        }
        return b.build()
    }

    /** Lets go of a client made by [client]: its threads stop and its idle connections close. Never throws. */
    internal fun release(c: OkHttpClient?) {
        if (c == null) return
        try {
            c.dispatcher.executorService.shutdown()
            c.connectionPool.evictAll()
        } catch (_: Exception) {
        }
    }

    private fun request(cfg: ProtectConfig, url: String, accept: String = "application/json"): Request =
        Request.Builder().url(url).header("X-API-Key", cfg.apiKey.trim()).header("Accept", accept).build()

    /** One call to the console, answered with its text; anything but success becomes an [HttpError]. */
    private fun callText(client: OkHttpClient, req: Request): String =
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw HttpError(r.code)
            r.body?.string().orEmpty()
        }

    private suspend fun fetchCameras(client: OkHttpClient, cfg: ProtectConfig): Map<String, String> = withContext(Dispatchers.IO) {
        client.newCall(request(cfg, ProtectParse.base(cfg.host) + "/cameras")).execute().use { r ->
            if (!r.isSuccessful) throw HttpError(r.code)
            val arr = JSONArray(r.body?.string().orEmpty())
            val out = LinkedHashMap<String, String>()
            for (i in 0 until arr.length()) {
                val c = arr.optJSONObject(i) ?: continue
                val id = c.optString("id")
                if (id.isNotBlank()) out[id] = c.optString("name").ifBlank { "Camera" }
            }
            out
        }
    }

    private fun describe(e: Throwable): String = when {
        e is HttpError && (e.code == 401 || e.code == 403) -> "The console refused the API key."
        e is HttpError && e.code == 404 -> "The console answered, but its Protect API wasn't found. Protect may need an update."
        e is HttpError -> "The console answered with an error (${e.code})."
        e is java.net.UnknownHostException -> "Can't find that console address."
        e is java.net.SocketTimeoutException || e is java.net.ConnectException -> "Can't reach the console."
        e is SSLException -> "Secure connection failed. Try turning on \"Accept the console's own certificate\"."
        e is IllegalArgumentException -> "That console address isn't valid."
        e is org.json.JSONException -> "The console's answer couldn't be read."
        else -> "Couldn't connect (${e.javaClass.simpleName})."
    }

    /**
     * Settings \u2192 Test connection. Also loads the Protect camera names. Never throws. The client made for the test is released
     * afterwards, success or not (review BUG-3).
     */
    suspend fun test(cfg: ProtectConfig): String {
        if (cfg.host.isBlank() || cfg.apiKey.isBlank()) return "Enter the console address and API key first."
        var made: OkHttpClient? = null
        return try {
            val c = client(cfg)
            made = c
            val cams = fetchCameras(c, cfg)
            _cameras.value = cams
            "Connected. Protect has ${cams.size} camera${if (cams.size == 1) "" else "s"}."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            describe(e)
        } finally {
            release(made)
        }
    }

    /**
     * Settings \u2192 Add cameras from Protect: the stream addresses of one Protect camera. Asks the console what it
     * already has; for the high and low qualities it doesn't have yet, asks it to make them. The addresses come
     * from the console, nothing is guessed. Never throws; [StreamLookup.error] says what went wrong in plain words.
     */
    suspend fun streams(cfg: ProtectConfig, protectId: String): StreamLookup = withContext(Dispatchers.IO) {
        var made: OkHttpClient? = null
        try {
            if (cfg.host.isBlank() || cfg.apiKey.isBlank()) {
                return@withContext StreamLookup(StreamUrls(), "Enter the console address and API key first.")
            }
            val client = client(cfg)
            made = client
            val url = ProtectParse.base(cfg.host) + "/cameras/" + protectId + "/rtsps-stream"
            var urls = try {
                ProtectParse.streams(callText(client, request(cfg, url)))
            } catch (e: HttpError) {
                if (e.code == 401 || e.code == 403) throw e
                StreamUrls()
            }
            val missing = mutableListOf<String>()
            if (urls.high.isBlank()) missing += "high"
            if (urls.low.isBlank()) missing += "low"
            if (missing.isNotEmpty()) {
                val body = JSONObject().put("qualities", JSONArray(missing)).toString().toRequestBody("application/json".toMediaType())
                val post = Request.Builder().url(url)
                    .header("X-API-Key", cfg.apiKey.trim()).header("Accept", "application/json")
                    .post(body).build()
                urls = urls.overlay(ProtectParse.streams(callText(client, post)))
            }
            if (urls.main.isBlank()) StreamLookup(urls, "The console didn't give a stream address for that camera.")
            else StreamLookup(urls, null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            StreamLookup(StreamUrls(), describe(e))
        } finally {
            release(made)
        }
    }

    private fun socket(client: OkHttpClient, req: Request): Flow<String> = callbackFlow {
        val ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                trySend(OPEN)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                trySend(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                close()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                close()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val code = response?.code
                close(if (code != null && code >= 400) HttpError(code) else t)
            }
        })
        awaitClose { ws.cancel() }
    }.buffer(64, BufferOverflow.DROP_OLDEST)

    /**
     * Stays connected until cancelled (the feature switched off, the settings changed or the app left the screen).
     * Returns normally only when cancelled; never throws anything else. The work runs on [Dispatchers.Default].
     */
    suspend fun run(context: Context, cfg: ProtectConfig) {
        if (!cfg.ready) {
            clear()
            return
        }
        withContext(Dispatchers.Default) { runLoop(cfg) }
    }

    /**
     * Waits [pause] before the next connection try. While the tablet has no network, waiting longer helps nothing, so the wait ends as soon
     * as the network is back (plus [NETWORK_SETTLE_MS] to let it settle), but never later than [pause]. Returns true when it ended because
     * the network came back.
     */
    private suspend fun waitForRetry(pause: Long): Boolean {
        if (NetworkMonitor.online.value) {
            delay(pause)
            return false
        }
        val back = withTimeoutOrNull(pause) {
            NetworkMonitor.online.first { it }
            true
        } ?: false
        if (back) delay(NETWORK_SETTLE_MS)
        return back
    }

    private suspend fun runLoop(cfg: ProtectConfig) {
        val client = try {
            client(cfg)
        } catch (e: Exception) {
            _status.value = describe(e)
            return
        }
        thumbWorks = false
        thumbMisses.set(0)
        states.clear()
        tally = EventTally()
        skewLogged = false
        memoryLimitLogged.set(false)
        // Picture work has a scope of its own: a picture that is waiting never holds up a reconnect, and an error in one is only
        // logged. It ends with this loop.
        val pictures = CoroutineScope(
            SupervisorJob(currentCoroutineContext()[Job]) + Dispatchers.Default +
                CoroutineExceptionHandler { _, t -> log("Picture work stopped: ${t.javaClass.simpleName}") }
        )
        var wait = 5_000L
        try {
            while (currentCoroutineContext().isActive) {
                var refused = false
                try {
                    _status.value = "Connecting\u2026"
                    DebugLog.d(DebugArea.STRIP) { "Connecting to the console" }
                    try {
                        _cameras.value = fetchCameras(client, cfg)
                        DebugLog.d(DebugArea.STRIP) { "Camera list: " + _cameras.value.size + " (" + _cameras.value.values.joinToString(", ") + ")" }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: HttpError) {
                        throw e
                    } catch (e: IllegalArgumentException) {
                        throw e
                    } catch (x: Exception) {
                        // Camera names are a nicety; the events still work without them.
                        DebugLog.d(DebugArea.STRIP) { "The camera list couldn't be read (" + x.javaClass.simpleName + "); events still work, named just Camera" }
                    }
                    val url = ProtectParse.base(cfg.host).replaceFirst("https:", "wss:") + "/subscribe/events"
                    coroutineScope {
                        socket(client, request(cfg, url)).collect { msg ->
                            if (msg == OPEN) {
                                wait = 5_000L
                                log("Connected to UniFi Protect detections")
                                DebugLog.d(DebugArea.STRIP) { "Socket open" }
                                publishStatus()
                            } else {
                                // One message that can't be handled must not end the connection and lose the ones after it.
                                try {
                                    handle(pictures, client, cfg, msg)
                                } catch (x: CancellationException) {
                                    throw x
                                } catch (x: Throwable) {
                                    log("A detection message couldn't be handled (${x.javaClass.simpleName})")
                                    DebugLog.d(DebugArea.STRIP) { "A message couldn't be handled (" + x.javaClass.simpleName + "): " + msg.take(120) }
                                }
                            }
                        }
                    }
                    DebugLog.d(DebugArea.STRIP) { "The socket closed" }
                    _status.value = "Connection closed; reconnecting"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    val why = describe(e)
                    _status.value = why
                    log("Detections: $why")
                    DebugLog.d(DebugArea.STRIP) { "Connection failed: " + why + " (" + e.javaClass.simpleName + ")" }
                    refused = e is HttpError && (e.code == 401 || e.code == 403)
                }
                prune()
                // A refused key is tried again after 30 s and then less and less often (up to every 10 minutes): a wrong key won't get better
                // by asking quickly, but a console that was only restarting does. Anything else: 5 s, 10 s ... up to 2 minutes. With no network
                // the wait ends when the network is back.
                val pause = if (refused) maxOf(wait, 30_000L) else wait
                DebugLog.d(DebugArea.STRIP) {
                    "Next connection try in " + pause / 1000 + " s" + (if (refused) " (the console refused the key)" else "") +
                        (if (!NetworkMonitor.online.value) ", or when the network is back" else "")
                }
                val back = waitForRetry(pause)
                if (back) DebugLog.d(DebugArea.STRIP) { "The network is back; trying again" }
                wait = if (back) 5_000L else if (refused) (pause * 2).coerceAtMost(10 * 60_000L) else (wait * 2).coerceAtMost(120_000L)
            }
        } finally {
            pictures.cancel()
            release(client)
        }
    }

    private fun handle(pictures: CoroutineScope, client: OkHttpClient, cfg: ProtectConfig, text: String) {
        val e = ProtectParse.parse(text)
        if (e == null) {
            DebugLog.d(DebugArea.STRIP) { "A message that is not an event was ignored: " + text.take(120) }
            return
        }
        val now = System.currentTimeMillis()
        // Read the filter live, so switching "People only" applies without reconnecting.
        val verdict = EventJudge.judge(e, ProtectPrefs.config.value.peopleOnly, _cameras.value.keys)
        val outcome = when (verdict) {
            Verdict.SHOW -> EventTally.Outcome.SHOWN
            Verdict.SKIP_PEOPLE_ONLY -> EventTally.Outcome.SKIPPED_PEOPLE_ONLY
            Verdict.SKIP_OTHER -> EventTally.Outcome.SKIPPED_OTHER
        }
        // Every kind of event is counted and the first of each kind is written to Diagnostics, shown or not, so that when something
        // doesn't show, Settings and the log say what the console sent and why it was skipped.
        if (tally.add(e.id, e.type, e.kinds, outcome, now)) {
            EventLog.log(TAG, "Event type seen: " + EventTally.keyOf(e.type, e.kinds) + " (" + outcome.word + ")")
        }
        publishStatus()
        DebugLog.d(DebugArea.STRIP) {
            "Event " + e.id.take(8) + " type=" + e.type.ifEmpty { "(none)" } + " kinds=" + e.kinds + " camera=" +
                (_cameras.value[e.cameraId] ?: e.cameraId.take(8).ifEmpty { "(none)" }) + " start=" + e.start + " end=" + e.end + " -> " + outcome.word
        }
        if (verdict != Verdict.SHOW) return
        val label = ProtectParse.label(e)
        val person = ProtectParse.isPerson(e)
        val existing = _detections.value.firstOrNull { it.id == e.id }
        if (existing != null) {
            // The same event again (Protect sends updates while it lasts): keep one thumbnail, refresh its label.
            if (existing.label != label || existing.person != person) {
                _detections.update { list -> list.map { if (it.id == e.id) it.copy(label = label, person = person) else it } }
            }
            DebugLog.d(DebugArea.STRIP) {
                "  the same event again: label " + existing.label + " -> " + label + (if (e.end > 0) "; it has ended, so its own picture is asked for" else "")
            }
            // The event is over: its own saved picture should exist now.
            if (e.end > 0) askFinal(pictures, client, cfg, e.id)
            return
        }
        // The event's own start, unless the console's clock is far from this tablet's: then the tablet's time (an event "from an hour ago"
        // would otherwise be dropped the moment it arrived).
        val skew = EventJudge.skewMinutes(e.start, now)
        if (skew != null && !skewLogged) {
            skewLogged = true
            EventLog.log(TAG, "The console's clock is about " + abs(skew) + " minutes " + (if (skew > 0) "behind" else "ahead of") + " this tablet's; detections use the tablet's time")
        }
        val at = EventJudge.arrivalTime(e.start, now)
        val d = Detection(e.id, e.cameraId, _cameras.value[e.cameraId] ?: "Camera", label, person, at)
        _detections.update { list -> retain(listOf(d) + list) }
        prune()
        DebugLog.d(DebugArea.STRIP) {
            "  new detection '" + label + "' on " + d.cameraName + ": time " + e.start + " -> " + at + " (this tablet says " + now + "); " + _detections.value.size + " kept"
        }
        if (states.size > 40) {
            val live = _detections.value.mapTo(HashSet()) { it.id }
            states.keys.retainAll(live)
        }
        val st = states.getOrPut(e.id) { PictureState() }
        // 1. At once: a live snapshot (tried up to three times), so the strip shows something right away.
        pictures.launch {
            val img = try {
                snapshotWithRetry(client, cfg, e.cameraId)
            } catch (x: CancellationException) {
                throw x
            } catch (x: Throwable) {
                log("Detection picture failed: ${describe(x)}")
                null
            }
            setFirstImage(e.id, img)
        }
        // 2. The event's own picture, once the event has ended (or, with no such message, after a while).
        if (e.end > 0) {
            launchFinal(pictures, client, cfg, e.id, st, counts = true)
        } else {
            st.fallback = pictures.launch {
                delay(THUMB_FALLBACK_MS)
                if (!st.endAsked.get()) launchFinal(pictures, client, cfg, e.id, st, counts = false)
            }
        }
    }

    /** The event has ended: ask for its own picture (once), and drop the wait for the fallback. */
    private fun askFinal(pictures: CoroutineScope, client: OkHttpClient, cfg: ProtectConfig, id: String) {
        val st = states.getOrPut(id) { PictureState() }
        st.fallback?.cancel()
        launchFinal(pictures, client, cfg, id, st, counts = true)
    }

    /** Asks for the event's own picture in the background, once for the end-of-event ask and once for the fallback. */
    private fun launchFinal(pictures: CoroutineScope, client: OkHttpClient, cfg: ProtectConfig, id: String, st: PictureState, counts: Boolean) {
        val flag = if (counts) st.endAsked else st.fallbackAsked
        if (!flag.compareAndSet(false, true)) return
        pictures.launch {
            try {
                thumbnail(client, cfg, id, st, counts)
            } catch (x: CancellationException) {
                throw x
            } catch (x: Throwable) {
                log("Detection picture failed: ${describe(x)}")
            }
        }
    }

    /**
     * The first picture of a detection: only if it has none yet, so it never replaces the event's own picture that came first. The list is
     * trimmed again afterwards, because a picture that has just arrived is what can take the pictures over the memory budget.
     */
    private fun setFirstImage(id: String, img: ImageBitmap?) {
        _detections.update { list ->
            retain(list.map { if (it.id == id && it.image == null) it.copy(image = img, imageFailed = img == null) else it })
        }
    }

    /** The event's own picture replaces the snapshot (and the list is trimmed to the memory budget, as above). */
    private fun upgradeImage(id: String, img: ImageBitmap) {
        _detections.update { list -> retain(list.map { if (it.id == id) it.copy(image = img, imageFailed = false) else it }) }
    }

    /** A live snapshot of the camera, or null when the detection has no camera. One try. */
    private suspend fun snapshot(client: OkHttpClient, cfg: ProtectConfig, cameraId: String): ImageBitmap? {
        if (cameraId.isBlank()) return null
        return image(client, cfg, ProtectParse.base(cfg.host) + "/cameras/" + cameraId + "/snapshot")
    }

    /**
     * The live snapshot of a new detection: now, and if that didn't give a picture, again after 1.5 s and after 4 s (a console that is busy
     * or a camera that is just waking up often answers the second time). A refused API key stops it. Null when there is no picture.
     */
    private suspend fun snapshotWithRetry(client: OkHttpClient, cfg: ProtectConfig, cameraId: String): ImageBitmap? {
        if (cameraId.isBlank()) {
            DebugLog.d(DebugArea.STRIP) { "No snapshot: the event names no camera" }
            return null
        }
        for ((i, wait) in SNAPSHOT_TRIES.withIndex()) {
            if (wait > 0) delay(wait)
            val t0 = System.nanoTime()
            try {
                val img = snapshot(client, cfg, cameraId)
                DebugLog.d(DebugArea.STRIP) {
                    "Snapshot try " + (i + 1) + " for " + cameraId.take(8) + ": " + (if (img != null) "a picture " + img.width + "x" + img.height else "no picture") + " in " + ms(t0) + " ms"
                }
                if (img != null) return img
            } catch (x: CancellationException) {
                throw x
            } catch (x: HttpError) {
                log("Detection picture failed: " + describe(x))
                DebugLog.d(DebugArea.STRIP) { "Snapshot try " + (i + 1) + ": the console answered " + x.code + " after " + ms(t0) + " ms" }
                if (x.code == 401 || x.code == 403) return null
            } catch (x: Throwable) {
                log("Detection picture failed: " + describe(x))
                DebugLog.d(DebugArea.STRIP) { "Snapshot try " + (i + 1) + " failed (" + x.javaClass.simpleName + ") after " + ms(t0) + " ms" }
            }
        }
        DebugLog.d(DebugArea.STRIP) { "No snapshot after " + SNAPSHOT_TRIES.size + " tries for " + cameraId.take(8) }
        return null
    }

    /** Last resort: when a detection still has no picture at all, try the live snapshot once more. */
    private suspend fun snapshotIfNone(client: OkHttpClient, cfg: ProtectConfig, id: String) {
        val cur = _detections.value.firstOrNull { it.id == id } ?: return
        if (cur.image != null) return
        val t0 = System.nanoTime()
        val img = try {
            snapshot(client, cfg, cur.cameraId)
        } catch (x: CancellationException) {
            throw x
        } catch (_: Throwable) {
            null
        }
        DebugLog.d(DebugArea.STRIP) {
            "Last-chance snapshot for " + id.take(8) + ": " + (if (img != null) "got a picture" else "still no picture") + " in " + ms(t0) + " ms"
        }
        if (img != null) setFirstImage(id, img)
    }

    /**
     * The event's own saved picture, asked for now and, if it isn't there yet, after 2.5 s and 6 s. On success it replaces the
     * snapshot. A refused API key stops it; any other failure leaves the snapshot as it is, and when there is no snapshot either, the
     * snapshot is tried once more. [counts]: a miss counts towards giving up (only the asks made after the event ended do; the fallback
     * ask may simply come too early).
     */
    private suspend fun thumbnail(client: OkHttpClient, cfg: ProtectConfig, id: String, st: PictureState, counts: Boolean) {
        if (st.done) return
        val gaveUp = !thumbWorks && thumbMisses.get() >= THUMB_MAX_MISSES
        if (gaveUp) {
            DebugLog.d(DebugArea.STRIP) { "The event picture of " + id.take(8) + " is not asked for: this console has not given one for " + THUMB_MAX_MISSES + " events in a row" }
        } else {
            val base = ProtectParse.base(cfg.host)
            for ((i, wait) in THUMB_TRIES.withIndex()) {
                if (wait > 0) delay(wait)
                if (st.done) return
                val t0 = System.nanoTime()
                try {
                    val img = image(client, cfg, base + "/events/" + id + "/thumbnail")
                    DebugLog.d(DebugArea.STRIP) {
                        "Event picture try " + (i + 1) + " for " + id.take(8) + ": " + (if (img != null) "got it" else "no picture") + " in " + ms(t0) + " ms"
                    }
                    if (img != null) {
                        if (!thumbWorks) log("Using Protect's saved detection pictures")
                        thumbWorks = true
                        thumbMisses.set(0)
                        st.done = true
                        upgradeImage(id, img)
                        return
                    }
                } catch (x: CancellationException) {
                    throw x
                } catch (x: HttpError) {
                    DebugLog.d(DebugArea.STRIP) { "Event picture try " + (i + 1) + " for " + id.take(8) + ": the console answered " + x.code + " after " + ms(t0) + " ms" }
                    if (x.code == 401 || x.code == 403) {
                        log("Detections: " + describe(x))
                        return
                    }
                } catch (x: Exception) {
                    DebugLog.d(DebugArea.STRIP) { "Event picture try " + (i + 1) + " for " + id.take(8) + " failed (" + x.javaClass.simpleName + ") after " + ms(t0) + " ms" }
                }
            }
            if (counts && !thumbWorks && thumbMisses.incrementAndGet() == THUMB_MAX_MISSES) {
                log("Protect's saved detection pictures aren't available; using live snapshots only")
            }
        }
        snapshotIfNone(client, cfg, id)
    }

    /**
     * Downloads one JPEG and scales it to thumbnail size, so a burst of detections stays light on memory. An answer longer than
     * [MAX_PICTURE_BYTES] is refused without being read in full. Returns null when it isn't a picture.
     */
    private suspend fun image(client: OkHttpClient, cfg: ProtectConfig, url: String): ImageBitmap? = withContext(Dispatchers.IO) {
        pictureGate.withPermit {
            client.newCall(request(cfg, url, "image/jpeg, */*")).execute().use { r ->
                if (!r.isSuccessful) throw HttpError(r.code)
                val body = r.body ?: return@withPermit null
                if (body.contentLength() > MAX_PICTURE_BYTES) {
                    DebugLog.d(DebugArea.STRIP) { "A picture was refused: the console says it is " + body.contentLength() / 1024 + " KB" }
                    return@withPermit null
                }
                val bytes = ProtectParse.readCapped(body.byteStream(), MAX_PICTURE_BYTES)
                if (bytes == null) {
                    DebugLog.d(DebugArea.STRIP) { "A picture was refused: it grew past the limit while it was read" }
                    return@withPermit null
                }
                if (bytes.isEmpty()) {
                    DebugLog.d(DebugArea.STRIP) { "The console answered with an empty picture" }
                    return@withPermit null
                }
                decode(bytes)
            }
        }
    }

    /**
     * The picture scaled to about 480 to 960 px wide and held at 565 (two bytes a pixel instead of four), so a thumbnail costs about
     * 0.3 to 1 MB. A picture the tablet hasn't the memory for is skipped instead of closing the app.
     */
    private fun decode(bytes: ByteArray): ImageBitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) {
            DebugLog.d(DebugArea.STRIP) { "The answer (" + bytes.size / 1024 + " KB) is not a picture" }
            null
        } else {
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 480) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
        }
    } catch (_: OutOfMemoryError) {
        log("Not enough memory for a detection picture; skipped")
        null
    }
}
