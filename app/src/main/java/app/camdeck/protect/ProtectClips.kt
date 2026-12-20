package app.camdeck.protect

import android.content.Context
import app.camdeck.data.Prefs
import app.camdeck.data.Secrets
import app.camdeck.util.DebugArea
import app.camdeck.util.DebugLog
import app.camdeck.util.EventLog
import app.camdeck.util.Opened
import app.camdeck.util.SecretCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

enum class ClipPhase { IDLE, WAITING, LOADING, READY, FAILED }

/** What the one clip that can be wanted at a time is doing. [id] is the detection's id; a state for another detection is not about this one. */
data class ClipState(
    val id: String = "",
    val phase: ClipPhase = ClipPhase.IDLE,
    val file: File? = null,
    val message: String = "",
    val bytes: Long = 0L,
)

/** Not a data class: never put passwords in generated toString output. */
internal class ClipLogin(val origin: String, val trustSelfSigned: Boolean, val user: String, val password: String) {
    fun matches(cfg: ProtectConfig): Boolean =
        trustSelfSigned == cfg.trustSelfSigned && runCatching { clipOrigin(cfg.host) == origin }.getOrDefault(false)
}

/** Canonical, HTTPS-only origin. Reject userinfo, query strings and malformed console addresses. */
internal fun clipOrigin(host: String): String {
    val url = ProtectParse.base(host).toHttpUrlOrNull() ?: error("Invalid console address")
    require(url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
        url.query == null && url.fragment == null && url.encodedPath == ProtectParse.API_PATH)
    return url.newBuilder().encodedPath("/").build().toString().removeSuffix("/")
}

/**
 * Switches for the video clips (Settings \u2192 Cameras \u2192 Detections \u2192 Video clips). Saved in the app's small settings cache like
 * [DetectionGroupPrefs], so nothing here is part of the UniFi preferences file or can disturb it. Off by default.
 */
object ClipPrefs {
    private const val ON_KEY = "clip_on"
    private const val SEC_KEY = "clip_sec"
    private const val LOGIN_KEY = "clip_local_login"
    private const val HELD_PASS_KEY = "protect:clipLogin"
    private val _on = MutableStateFlow(false)
    private val _seconds = MutableStateFlow(ClipRules.DEFAULT_SECONDS)
    private val _login = MutableStateFlow<ClipLogin?>(null)
    private val _passHeld = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on
    val seconds: StateFlow<Int> = _seconds
    internal val login: StateFlow<ClipLogin?> = _login
    val passHeld: StateFlow<Boolean> = _passHeld
    @Volatile private var loaded = false

    @Synchronized
    fun load() {
        if (loaded || !Prefs.ready) return
        try {
            _on.value = Prefs.getCache(ON_KEY) == "1"
            _seconds.value = ClipRules.clampSeconds(Prefs.getCache(SEC_KEY)?.toIntOrNull() ?: ClipRules.DEFAULT_SECONDS)
            val stored = Prefs.getCache(LOGIN_KEY).orEmpty()
            if (stored.isNotEmpty()) {
                val opened = Secrets.fields.openValue(stored)
                val login = if (opened is Opened.Value && SecretCodec.isSealed(stored)) {
                    runCatching {
                        val o = JSONObject(opened.text)
                        ClipLogin(o.getString("origin"), o.getBoolean("trustSelfSigned"),
                            o.getString("user"), o.getString("password"))
                    }.getOrNull()?.takeIf { it.user.isNotBlank() && it.password.isNotEmpty() }
                } else null
                _login.value = login
                _passHeld.value = login == null
                if (login == null) Secrets.fields.hold(HELD_PASS_KEY, stored)
                else Secrets.fields.release(HELD_PASS_KEY)
            }
            loaded = true
        } catch (_: Exception) {
            // A failed read must never replace the existing saved secret with defaults.
        }
    }

    fun setOn(value: Boolean) {
        load()
        _on.value = value
        // Switching it off or on starts clean: an earlier "the console refused the key" is forgotten.
        ProtectClips.forgetRefusals()
        try {
            Prefs.putCache(ON_KEY, if (value) "1" else "0")
        } catch (_: Exception) {
        }
    }

    fun setSeconds(value: Int) {
        load()
        val v = ClipRules.clampSeconds(value)
        _seconds.value = v
        try {
            Prefs.putCache(SEC_KEY, v.toString())
        } catch (_: Exception) {
        }
    }

    /** Commit the complete credential tuple together, only after the Keystore has encrypted it. */
    @Synchronized
    internal fun setLocalCredentials(cfg: ProtectConfig, user: String, password: String): Boolean {
        load()
        if (!loaded || !Prefs.ready || user.isBlank() || password.isEmpty()) return false
        return try {
            val origin = clipOrigin(cfg.host)
            val next = ClipLogin(origin, cfg.trustSelfSigned, user.trim(), password)
            val sealed = Secrets.fields.sealValue(JSONObject()
                .put("origin", origin).put("trustSelfSigned", cfg.trustSelfSigned)
                .put("user", next.user).put("password", password).toString())
            if (!SecretCodec.isSealed(sealed)) return false
            Prefs.putCache(LOGIN_KEY, sealed)
            _login.value = next
            _passHeld.value = false
            Secrets.fields.release(HELD_PASS_KEY)
            ProtectClips.credentialsChanged()
            true
        } catch (_: Exception) { false }
    }

    @Synchronized
    fun clearLocalCredentials(): Boolean {
        load()
        if (!loaded || !Prefs.ready) return false
        return try {
            Prefs.removeCache(LOGIN_KEY)
            _login.value = null
            _passHeld.value = false
            Secrets.fields.release(HELD_PASS_KEY)
            ProtectClips.credentialsChanged()
            true
        } catch (_: Exception) { false }
    }

}

/**
 * Playing the video of a UniFi detection. A tap on "Watch video" in the big picture asks the console for the recording of that moment
 * (a short stretch, see [ClipRules.window]), saves it as a file in the app's cache folder, and the player ([app.camdeck.ui.VideoPlayer])
 * plays that file.
 *
 * It is built so it can't hurt the rest of the app:
 * - It has its own coroutine scope with its own error handler and its own HTTP client; nothing here uses the camera players or the
 *   detection feed ([ProtectEvents]'s connection), and nothing in them waits for this.
 * - One download at a time. A new request replaces the old one, a closed picture cancels it.
 * - Nothing is read into memory: the answer is copied to a file in 64 KB pieces, stopped at [ClipRules.MAX_BYTES], and the free space
 *   left on the tablet is checked as it goes.
 * - The clip is deleted when the big picture closes, anything older than [ClipRules.MAX_AGE_MS] is swept every minute, and every clip is
 *   deleted when the app starts ([sweep]).
 * - Anything that goes wrong becomes a plain-words message under the picture; no error leaves this object.
 */
object ProtectClips {
    private const val TAG = "UniFi"
    private const val BUFFER = 64 * 1024
    private const val PROGRESS_EVERY = 512L * 1024

    private val handler = CoroutineExceptionHandler { _, e ->
        EventLog.log(TAG, "A video clip stopped: ${e.javaClass.simpleName}")
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + handler)

    private val _state = MutableStateFlow(ClipState())
    val state: StateFlow<ClipState> = _state

    private val lock = Any()
    private var job: Job? = null
    @Volatile private var folder: File? = null
    @Volatile private var writing: String? = null

    private class LocalSession(val login: ClipLogin, val cookie: String, val csrfToken: String)
    private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
    private val serial = Mutex()
    private var generation = 0L
    private var authFails = 0
    private var authConnection = ""
    private var authLogin: ClipLogin? = null
    private var session: LocalSession? = null

    fun forgetRefusals() = synchronized(lock) { authFails = 0 }

    internal fun credentialsChanged() {
        synchronized(lock) {
            generation++
            job?.cancel()
            job = null
            val id = _state.value.id
            if (id.isNotEmpty()) runCatching { folder?.let { File(it, ClipRules.fileName(id)).delete() } }
            _state.value = ClipState()
            session = null
            authFails = 0
            authConnection = ""
            authLogin = null
        }
    }

    private fun dir(app: Context): File {
        val d = folder ?: File(app.cacheDir, "clips").also { folder = it }
        d.mkdirs()
        return d
    }

    /** Asks for the video of the detection [id] on Protect camera [cameraId] that began at [at]. Safe to call from the main thread; never throws. */
    fun request(context: Context, id: String, cameraId: String, at: Long) {
        try {
            val app = context.applicationContext
            ClipPrefs.load()
            synchronized(lock) {
                if (!ClipPrefs.on.value) return
                val cur = _state.value
                if (cur.id == id && (cur.phase == ClipPhase.WAITING || cur.phase == ClipPhase.LOADING || cur.phase == ClipPhase.READY)) return
                generation++
                val token = generation
                job?.cancel()
                if (cur.id.isNotEmpty()) deleteFiles(app, cur.id)
                val cfg = ProtectPrefs.config.value
                val login = ClipPrefs.login.value
                if (authConnection != cfg.connectionKey || authLogin !== login) {
                    authConnection = cfg.connectionKey
                    authLogin = login
                    authFails = 0
                    session = null
                }
                if (ClipRules.stopAsking(authFails)) {
                    _state.value = ClipState(id, ClipPhase.FAILED, message = ClipRules.message(ClipRules.Failure.AUTH, login != null))
                    return
                }
                _state.value = ClipState(id, ClipPhase.WAITING)
                job = scope.launch {
                    try { serial.withLock { run(app, id, cameraId, at, cfg, login, token) } }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { put(token, ClipState(id, ClipPhase.FAILED, message = ClipRules.message(ClipRules.Failure.OTHER))) }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            failNow(id, ClipRules.Failure.OTHER)
        }
    }

    /** The big picture for [id] was closed, replaced or cancelled: stop what is running and delete its file. */
    fun release(context: Context, id: String) {
        try {
            val app = context.applicationContext
            synchronized(lock) {
                if (_state.value.id != id) return
                generation++
                job?.cancel()
                job = null
                deleteFiles(app, id)
                _state.value = ClipState()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }
    }

    /** Stops everything and deletes every clip (Clips switched off). */
    fun wipe(context: Context) {
        try {
            synchronized(lock) {
                generation++
                job?.cancel()
                job = null
                session = null
                _state.value = ClipState()
                sweep(context.applicationContext, wipeAll = true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }
    }

    private val startSwept = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Deletes every clip an earlier run of the app left behind (a crash, a kill). Only the first call in a run does anything. */
    fun sweepAtStart(context: Context) {
        if (startSwept.compareAndSet(false, true)) sweep(context, wipeAll = true)
    }

    /**
     * Deletes the clips that should go ([ClipRules.toDelete]). [wipeAll] at app start and when Clips is switched off; otherwise only the old,
     * the half-written and the surplus, never the one on screen or the one being written. Never throws.
     */
    fun sweep(context: Context, wipeAll: Boolean = false) {
        synchronized(lock) {
        try {
            val d = dir(context.applicationContext)
            val cur = _state.value
            val keep = if (!wipeAll && cur.phase == ClipPhase.READY && cur.id.isNotEmpty()) ClipRules.fileName(cur.id) else null
            val files = d.listFiles().orEmpty().filter { it.isFile }.map { ClipRules.ClipFile(it.name, it.length(), it.lastModified()) }
            for (name in ClipRules.toDelete(files, System.currentTimeMillis(), keep, writing, wipeAll)) {
                try {
                    File(d, name).delete()
                } catch (_: Exception) {
                }
            }
        } catch (_: Throwable) {
        }
        }
    }

    private fun deleteFiles(app: Context, id: String) {
        try {
            val d = dir(app)
            File(d, ClipRules.fileName(id)).delete()
            File(d, ClipRules.partName(id)).delete()
        } catch (_: Throwable) {
        }
    }

    /**
     * Sets the state only while it is still about [s]'s detection, so a download that was cancelled or replaced a moment ago can't
     * overwrite what the new one shows. Returns false when it was not set.
     */
    private fun put(token: Long, s: ClipState): Boolean = synchronized(lock) {
        if (generation != token || _state.value.id != s.id) {
            false
        } else {
            _state.value = s
            true
        }
    }

    private fun failNow(id: String, f: ClipRules.Failure) {
        val cur = _state.value
        if (id.isNotEmpty() || cur.id.isNotEmpty()) _state.value = ClipState(id.ifEmpty { cur.id }, ClipPhase.FAILED, message = ClipRules.message(f))
    }

    private class HttpError(val code: Int) : Exception("HTTP $code")
    private class Refused(val why: ClipRules.Failure) : Exception(why.name)

    private suspend fun run(app: Context, id: String, cameraId: String, at: Long, cfg: ProtectConfig, login: ClipLogin?, token: Long) {
        val d = dir(app)
        val finalFile = File(d, ClipRules.fileName(id))
        val part = File(d, ClipRules.partName(id))
        try {
            currentCoroutineContext().ensureActive()
            if (ClipPrefs.passHeld.value) throw Refused(ClipRules.Failure.LOCKED)
            if (login != null && !login.matches(cfg)) throw Refused(ClipRules.Failure.CONSOLE_CHANGED)
            if (!cfg.ready) throw Refused(ClipRules.Failure.OTHER)
            val w = ClipRules.window(at, ClipPrefs.seconds.value)
            // The recording is only complete a little after the stretch ends; wait for that instead of asking too early.
            val wait = ClipRules.waitMs(w, System.currentTimeMillis())
            if (wait > 0) {
                put(token, ClipState(id, ClipPhase.WAITING))
                delay(wait)
            }
            currentCoroutineContext().ensureActive()
            synchronized(lock) {
                if (generation != token) return
                sweep(app)
                deleteFiles(app, id)
                if (!ClipRules.fitsFreeSpace(0L, d.usableSpace)) throw Refused(ClipRules.Failure.NO_ROOM)
                if (!put(token, ClipState(id, ClipPhase.LOADING))) return
                writing = part.name
            }
            download(cfg, login, w, cameraId, part, id, d, token)
            currentCoroutineContext().ensureActive()
            if (part.length() <= 0L) throw Refused(ClipRules.Failure.EMPTY)
            synchronized(lock) {
                if (generation != token) return
                if (ProtectPrefs.config.value.connectionKey != cfg.connectionKey) throw Refused(ClipRules.Failure.CONSOLE_CHANGED)
                if (!part.renameTo(finalFile)) throw IOException("rename failed")
                writing = null
                authFails = 0
                put(token, ClipState(id, ClipPhase.READY, file = finalFile, bytes = finalFile.length()))
            }
            DebugLog.d(DebugArea.STRIP) { "A video clip is ready: " + ClipRules.sizeText(finalFile.length()) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // A call cancelled with the picture surfaces as an IOException; it is a cancellation, not a failure.
            currentCoroutineContext().ensureActive()
            val f = when (e) {
                is Refused -> e.why
                is HttpError -> ClipRules.failureOfHttp(e.code)
                is IOException -> ClipRules.Failure.NETWORK
                else -> ClipRules.Failure.OTHER
            }
            synchronized(lock) {
                if (generation == token) authFails = if (f == ClipRules.Failure.AUTH) authFails + 1 else 0
            }
            EventLog.log(TAG, "A video clip couldn't be loaded: " + (if (e is HttpError) "HTTP ${e.code}" else f.name))
            put(token, ClipState(id, ClipPhase.FAILED, message = ClipRules.message(f, login != null)))
        } finally {
            if (writing == part.name) writing = null
            // A half-written file never stays behind, whether the try failed, was cancelled or finished.
            try { part.delete() } catch (_: Exception) {}
        }
    }

    /** Copies the console's answer into [part]. Blocking reads, so it runs in its own context and is cancelled with the call. */
    private suspend fun download(cfg: ProtectConfig, login: ClipLogin?, w: ClipRules.Window, cameraId: String, part: File, id: String, d: File, token: Long) = withContext(Dispatchers.IO) {
        val base = ProtectEvents.client(cfg)
        // This client is only for this download: a long read is allowed (the console may make the file as it sends it), and no pings.
        val client = base.newBuilder()
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(150, TimeUnit.SECONDS)
            .pingInterval(0, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
        try {
            val baseUrl = clipOrigin(cfg.host)
            val url = baseUrl + ClipRules.EXPORT_PATH + "?" + ClipRules.query(cameraId, w)
            var retriedAuth = false
            while (true) {
                currentCoroutineContext().ensureActive()
                if (ProtectPrefs.config.value.connectionKey != cfg.connectionKey) throw Refused(ClipRules.Failure.CONSOLE_CHANGED)
                val cached = synchronized(lock) { session?.takeIf { generation == token && it.login === login } }
                val activeSession = if (login != null) {
                    cached ?: cancellableLogin(client, login).also { fresh ->
                        synchronized(lock) {
                            if (generation == token && ClipPrefs.login.value === login &&
                                ProtectPrefs.config.value.connectionKey == cfg.connectionKey) session = fresh
                        }
                    }
                } else null
                currentCoroutineContext().ensureActive()
                if (ProtectPrefs.config.value.connectionKey != cfg.connectionKey) throw Refused(ClipRules.Failure.CONSOLE_CHANGED)
                val reqBuilder = Request.Builder().url(url).header("Accept", "video/mp4, */*")
                if (activeSession != null) {
                    reqBuilder.header("Cookie", activeSession.cookie)
                    if (activeSession.csrfToken.isNotEmpty()) reqBuilder.header("X-CSRF-Token", activeSession.csrfToken)
                } else {
                    reqBuilder.header("X-API-Key", cfg.apiKey.trim())
                }
                val call = client.newCall(reqBuilder.build())
                var retryWithFreshLogin = false
                coroutineScope {
                    // When this download is cancelled (the picture was closed), the blocked read is cancelled with it.
                    val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
                        try {
                            awaitCancellation()
                        } finally {
                            call.cancel()
                        }
                    }
                    try {
                        call.execute().use { r ->
                            if ((r.code == 401 || r.code == 403) && cached != null && !retriedAuth) {
                                // Session may have expired on the console; drop it and log in once more.
                                synchronized(lock) { if (session === cached) session = null }
                                retriedAuth = true
                                retryWithFreshLogin = true
                                return@use
                            }
                            if (!r.isSuccessful) {
                                if (r.code == 401 || r.code == 403) synchronized(lock) { if (session === activeSession) session = null }
                                throw HttpError(r.code)
                            }
                            val body = r.body ?: throw Refused(ClipRules.Failure.EMPTY)
                            if (!ClipRules.looksLikeVideo(r.header("Content-Type"))) throw Refused(ClipRules.Failure.NOT_VIDEO)
                            val announced = body.contentLength()
                            val used = d.listFiles().orEmpty().filter { it.isFile && it.name != part.name }.sumOf { it.length() }
                            when (ClipRules.verdict(announced, used)) {
                                ClipRules.Verdict.TOO_BIG -> throw Refused(ClipRules.Failure.TOO_BIG)
                                ClipRules.Verdict.NO_ROOM -> throw Refused(ClipRules.Failure.NO_ROOM)
                                ClipRules.Verdict.OK -> {}
                            }
                            if (announced > 0 && !ClipRules.fitsFreeSpace(announced, d.usableSpace)) throw Refused(ClipRules.Failure.NO_ROOM)
                            var total = 0L
                            var lastShown = 0L
                            val buf = ByteArray(BUFFER)
                            body.byteStream().use { input ->
                                part.outputStream().use { out ->
                                    while (true) {
                                        ensureActive()
                                        val n = input.read(buf)
                                        if (n < 0) break
                                        total += n
                                        if (total > ClipRules.MAX_BYTES) throw Refused(ClipRules.Failure.TOO_BIG)
                                        if (ClipRules.verdict(total, used) == ClipRules.Verdict.NO_ROOM ||
                                            !ClipRules.fitsFreeSpace(n.toLong(), d.usableSpace)) throw Refused(ClipRules.Failure.NO_ROOM)
                                        out.write(buf, 0, n)
                                        if (total - lastShown >= PROGRESS_EVERY) {
                                            lastShown = total
                                            put(token, ClipState(id, ClipPhase.LOADING, bytes = total))
                                        }
                                    }
                                }
                            }
                        }
                    } finally {
                        watcher.cancel()
                    }
                }
                if (!retryWithFreshLogin) break
            }
        } finally {
            ProtectEvents.release(client)
        }
    }

    /** Cancel the HTTP call even while a blocking login read is in progress. */
    private suspend fun cancellableLogin(client: OkHttpClient, login: ClipLogin): LocalSession {
        val payload = JSONObject()
            .put("username", login.user)
            .put("password", login.password)
            .put("rememberMe", false)
            .toString()
        val req = Request.Builder().url(login.origin + ClipRules.LOGIN_PATH)
            .post(payload.toRequestBody(JSON_TYPE))
            .header("Accept", "application/json").build()
        val call = client.newCall(req)
        return coroutineScope {
            val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
                try { awaitCancellation() } finally { call.cancel() }
            }
            try {
                ensureActive()
                call.execute().use { r ->
                    if (!r.isSuccessful) throw HttpError(r.code)
                    val cookie = ClipRules.cookieHeader(r.headers("Set-Cookie"), login.origin)
                    if (cookie.isEmpty()) throw Refused(ClipRules.Failure.AUTH)
                    LocalSession(login, cookie, r.header("X-CSRF-Token").orEmpty().trim())
                }
            } finally { watcher.cancel() }
        }
    }

    /** Tests exactly the supplied credentials without installing a session or changing the clip state. */
    suspend fun testLocalLogin(cfg: ProtectConfig, user: String, password: String): String = withContext(Dispatchers.IO) {
        if (cfg.host.isBlank()) return@withContext "Enter the UniFi console address first."
        if (user.isBlank() || password.isEmpty()) return@withContext "Enter both username and password."
        val origin = runCatching { clipOrigin(cfg.host) }.getOrNull()
            ?: return@withContext "Invalid console address."
        val client = ProtectEvents.client(cfg).newBuilder()
            .readTimeout(15, TimeUnit.SECONDS).callTimeout(20, TimeUnit.SECONDS)
            .pingInterval(0, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).build()
        try {
            cancellableLogin(client, ClipLogin(origin, cfg.trustSelfSigned, user.trim(), password))
            "Login worked. Video export permissions are not tested."
        } catch (e: CancellationException) { throw e }
        catch (e: HttpError) {
            if (e.code == 401 || e.code == 403) "UniFi rejected that login (HTTP ${e.code})."
            else "UniFi answered HTTP ${e.code}."
        } catch (e: Refused) { "UniFi didn't return a session cookie." }
        catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            "Couldn't reach the UniFi console (${e.javaClass.simpleName})."
        } catch (e: Exception) { "Login failed (${e.javaClass.simpleName})." }
        finally { ProtectEvents.release(client) }
    }
}
