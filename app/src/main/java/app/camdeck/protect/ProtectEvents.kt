package app.camdeck.protect

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.camdeck.data.Secrets
import app.camdeck.util.EventLog
import app.camdeck.util.Opened
import app.camdeck.util.SecretCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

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

object ProtectPrefs {
    private const val FILE = "protect_events"

    /** Where a locked API key that couldn't be unlocked is held (see [app.camdeck.data.SecretFields]). */
    private const val HELD_KEY = "protect:apiKey"
    private val _config = MutableStateFlow(ProtectConfig())
    val config: StateFlow<ProtectConfig> = _config
    @Volatile private var loaded = false
    @Volatile private var appContext: Context? = null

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
                EventLog.log("UniFi", "Couldn't read the detection settings (${e.javaClass.simpleName}); using defaults")
                ProtectConfig()
            }
            lockOldKey(app)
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
        try {
            write(app, next)
        } catch (e: Exception) {
            EventLog.log("UniFi", "Couldn't save the detection settings (${e.javaClass.simpleName})")
        }
    }

    private fun read(context: Context): ProtectConfig {
        val sp = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val links = mutableMapOf<String, String>()
        val raw = sp.getString("links", null)
        if (!raw.isNullOrBlank()) {
            val o = JSONObject(raw)
            o.keys().forEach { k -> links[k] = o.optString(k, "*") }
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
                EventLog.log("UniFi", "The saved API key couldn't be unlocked right now. It is kept as it is; a restart tries again. After a reinstall, restore your key backup in Settings \u2192 Backup.")
                ""
            }
        }
        return ProtectConfig(
            enabled = sp.getBoolean("enabled", false),
            host = sp.getString("host", "").orEmpty(),
            apiKey = apiKey,
            peopleOnly = sp.getBoolean("peopleOnly", true),
            side = if (sp.getString("side", "LEFT") == "RIGHT") StripSide.RIGHT else StripSide.LEFT,
            keepMinutes = sp.getInt("keepMinutes", 60).coerceIn(10, 240),
            maxShown = sp.getInt("maxShown", 5).coerceIn(2, 8),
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
            .putInt("keepMinutes", c.keepMinutes)
            .putInt("maxShown", c.maxShown)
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

/** One event message from Protect, reduced to what CamDeck needs. Pure: no Android, so it is unit tested. */
data class ParsedEvent(
    val id: String,
    val cameraId: String,
    val type: String,
    val kinds: List<String>,
    val start: Long,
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
        return ParsedEvent(id, camera, item.optString("type"), kinds, item.optLong("start", 0L))
    }

    fun isPerson(e: ParsedEvent): Boolean = e.kinds.any { it.equals("person", ignoreCase = true) }

    fun wanted(e: ParsedEvent, peopleOnly: Boolean): Boolean =
        if (peopleOnly) isPerson(e)
        else e.type == "motion" || e.type == "ring" || e.type.startsWith("smartDetect") || e.kinds.isNotEmpty()

    fun label(e: ParsedEvent): String = when {
        isPerson(e) -> "Person"
        e.kinds.isNotEmpty() -> e.kinds.first().replaceFirstChar { it.uppercase() }
        e.type == "ring" -> "Doorbell"
        else -> "Motion"
    }
}

/**
 * Live detections from UniFi Protect's local integration API: a WebSocket of events, plus one picture per detection.
 *
 * Picture: the event's own thumbnail (the frame Protect saved for that detection) when the console offers it, else
 * the camera's live snapshot at the moment the detection arrives. If the thumbnail keeps failing and has never
 * worked on this console, CamDeck stops asking for it and goes straight to the snapshot.
 *
 * Failure handling: nothing here can take the display down. Every network step has its own timeout, every error is
 * caught, logged once per kind and shown as a status line in Settings, and the connection is retried after 5 s,
 * 10 s ... at most every 2 minutes (every 10 minutes when the console refuses the API key). A picture that fails
 * leaves a placeholder thumbnail. The camera video never waits on any of this, and with the feature off CamDeck
 * doesn't connect to Protect at all.
 *
 * Threading: [run] is started from the dashboard (the main thread), but all of its work, including reading every
 * WebSocket message as JSON, runs on [Dispatchers.Default]. Protect sends an update for every event while it lasts,
 * so before, a busy driveway parsed JSON on the same thread that draws the screen.
 */
object ProtectEvents {
    private const val TAG = "UniFi"
    private const val OPEN = "\u0000open"
    private const val MAX_KEPT = 12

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

    /** Event thumbnails: true once one has loaded on this console; misses counted only until then. */
    @Volatile private var thumbWorks = false
    @Volatile private var thumbMisses = 0

    private class HttpError(val code: Int) : Exception("HTTP $code")

    fun clear() {
        _detections.value = emptyList()
        _status.value = "Off"
    }

    /** Drops detections older than the "keep for" setting. */
    fun prune() {
        val keep = ProtectPrefs.config.value.keepMinutes.coerceIn(10, 240) * 60_000L
        val cutoff = System.currentTimeMillis() - keep
        _detections.update { list -> if (list.all { it.at >= cutoff }) list else list.filter { it.at >= cutoff } }
    }

    private fun log(msg: String) {
        if (msg == lastLogged) return
        lastLogged = msg
        EventLog.log(TAG, msg)
    }

    private fun client(cfg: ProtectConfig): OkHttpClient {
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

    /** Settings \u2192 Test connection. Also loads the Protect camera names. Never throws. */
    suspend fun test(cfg: ProtectConfig): String = try {
        if (cfg.host.isBlank() || cfg.apiKey.isBlank()) "Enter the console address and API key first."
        else {
            val cams = fetchCameras(client(cfg), cfg)
            _cameras.value = cams
            "Connected. Protect has ${cams.size} camera${if (cams.size == 1) "" else "s"}."
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        describe(e)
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
            try {
                made?.let {
                    it.dispatcher.executorService.shutdown()
                    it.connectionPool.evictAll()
                }
            } catch (_: Exception) {
            }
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

    private suspend fun runLoop(cfg: ProtectConfig) {
        val client = try {
            client(cfg)
        } catch (e: Exception) {
            _status.value = describe(e)
            return
        }
        thumbWorks = false
        thumbMisses = 0
        var wait = 5_000L
        try {
            while (currentCoroutineContext().isActive) {
                try {
                    _status.value = "Connecting\u2026"
                    try {
                        _cameras.value = fetchCameras(client, cfg)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: HttpError) {
                        throw e
                    } catch (e: IllegalArgumentException) {
                        throw e
                    } catch (_: Exception) {
                        // Camera names are a nicety; the events still work without them.
                    }
                    val url = ProtectParse.base(cfg.host).replaceFirst("https:", "wss:") + "/subscribe/events"
                    coroutineScope {
                        val scope = this
                        socket(client, request(cfg, url)).collect { msg ->
                            if (msg == OPEN) {
                                _status.value = "Connected"
                                wait = 5_000L
                                log("Connected to UniFi Protect detections")
                            } else {
                                handle(scope, client, cfg, msg)
                            }
                        }
                    }
                    _status.value = "Connection closed; reconnecting"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    val why = describe(e)
                    _status.value = why
                    log("Detections: $why")
                    if (e is HttpError && (e.code == 401 || e.code == 403)) wait = 10 * 60_000L
                }
                prune()
                delay(wait)
                wait = (wait * 2).coerceAtMost(120_000L)
            }
        } finally {
            try {
                client.dispatcher.executorService.shutdown()
                client.connectionPool.evictAll()
            } catch (_: Exception) {
            }
        }
    }

    private fun handle(scope: CoroutineScope, client: OkHttpClient, cfg: ProtectConfig, text: String) {
        val e = ProtectParse.parse(text) ?: return
        // Read the filter live, so switching "People only" applies without reconnecting.
        if (!ProtectParse.wanted(e, ProtectPrefs.config.value.peopleOnly)) return
        val label = ProtectParse.label(e)
        val person = ProtectParse.isPerson(e)
        val existing = _detections.value.firstOrNull { it.id == e.id }
        if (existing != null) {
            // The same event again (Protect sends updates while it lasts): keep one thumbnail, refresh its label.
            if (existing.label != label || existing.person != person) {
                _detections.update { list -> list.map { if (it.id == e.id) it.copy(label = label, person = person) else it } }
            }
            return
        }
        val at = if (e.start > 0) e.start else System.currentTimeMillis()
        val d = Detection(e.id, e.cameraId, _cameras.value[e.cameraId] ?: "Camera", label, person, at)
        _detections.update { list -> (listOf(d) + list).sortedByDescending { it.at }.take(MAX_KEPT) }
        prune()
        scope.launch {
            val img = try {
                picture(client, cfg, e)
            } catch (x: CancellationException) {
                throw x
            } catch (x: Throwable) {
                log("Detection picture failed: ${describe(x)}")
                null
            }
            setImage(e.id, img)
        }
    }

    private fun setImage(id: String, img: ImageBitmap?) {
        _detections.update { list -> list.map { if (it.id == id) it.copy(image = img, imageFailed = img == null) else it } }
    }

    /**
     * The event's own thumbnail first (asked twice, 2.5 s apart, because Protect may not have saved it the instant
     * the event starts), then the camera's live snapshot. A refused API key is passed on; other thumbnail errors just
     * fall through to the snapshot.
     */
    private suspend fun picture(client: OkHttpClient, cfg: ProtectConfig, e: ParsedEvent): ImageBitmap? {
        val base = ProtectParse.base(cfg.host)
        if (thumbWorks || thumbMisses < 3) {
            for (attempt in 0 until 2) {
                try {
                    val img = image(client, cfg, base + "/events/" + e.id + "/thumbnail")
                    if (img != null) {
                        if (!thumbWorks) log("Using Protect's saved detection pictures")
                        thumbWorks = true
                        thumbMisses = 0
                        return img
                    }
                } catch (x: CancellationException) {
                    throw x
                } catch (x: HttpError) {
                    if (x.code == 401 || x.code == 403) throw x
                } catch (_: Exception) {
                }
                if (attempt == 0) delay(2_500)
            }
            if (!thumbWorks) {
                thumbMisses++
                if (thumbMisses == 3) log("Protect's saved detection pictures aren't available; using live snapshots")
            }
        }
        if (e.cameraId.isBlank()) return null
        return image(client, cfg, base + "/cameras/" + e.cameraId + "/snapshot")
    }

    /** Downloads one JPEG and scales it to thumbnail size, so a burst of detections stays light on memory. */
    private suspend fun image(client: OkHttpClient, cfg: ProtectConfig, url: String): ImageBitmap? = withContext(Dispatchers.IO) {
        pictureGate.withPermit {
            client.newCall(request(cfg, url, "image/jpeg, */*")).execute().use { r ->
                if (!r.isSuccessful) throw HttpError(r.code)
                val bytes = r.body?.bytes() ?: return@withPermit null
                if (bytes.isEmpty() || bytes.size > 10_000_000) return@withPermit null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0) return@withPermit null
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= 480) sample *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
            }
        }
    }
}
