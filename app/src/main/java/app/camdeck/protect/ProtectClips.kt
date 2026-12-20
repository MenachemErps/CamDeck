package app.camdeck.protect

import android.content.Context
import app.camdeck.data.Prefs
import app.camdeck.util.DebugArea
import app.camdeck.util.DebugLog
import app.camdeck.util.EventLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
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
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

enum class ClipPhase { IDLE, WAITING, LOADING, READY, FAILED }

/** What the one clip that can be wanted at a time is doing. [id] is the detection's id; a state for another detection is not about this one. */
data class ClipState(
    val id: String = "",
    val phase: ClipPhase = ClipPhase.IDLE,
    val file: File? = null,
    val message: String = "",
    val bytes: Long = 0L,
)

/**
 * Switches for the video clips (Settings \u2192 Cameras \u2192 Detections \u2192 Video clips). Saved in the app's small settings cache like
 * [DetectionGroupPrefs], so nothing here is part of the UniFi preferences file or can disturb it. Off by default.
 */
object ClipPrefs {
    private const val ON_KEY = "clip_on"
    private const val SEC_KEY = "clip_sec"
    private val _on = MutableStateFlow(false)
    private val _seconds = MutableStateFlow(ClipRules.DEFAULT_SECONDS)
    val on: StateFlow<Boolean> = _on
    val seconds: StateFlow<Int> = _seconds
    @Volatile private var loaded = false

    fun load() {
        if (loaded || !Prefs.ready) return
        loaded = true
        try {
            _on.value = Prefs.getCache(ON_KEY) == "1"
            _seconds.value = ClipRules.clampSeconds(Prefs.getCache(SEC_KEY)?.toIntOrNull() ?: ClipRules.DEFAULT_SECONDS)
        } catch (_: Exception) {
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
    private const val SPACE_CHECK_EVERY = 4L * 1024 * 1024
    private const val PROGRESS_EVERY = 512L * 1024

    private val handler = CoroutineExceptionHandler { _, e ->
        EventLog.log(TAG, "A video clip stopped: ${e.javaClass.simpleName}")
        failNow("", ClipRules.Failure.OTHER)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + handler)

    private val _state = MutableStateFlow(ClipState())
    val state: StateFlow<ClipState> = _state

    private val lock = Any()
    private var job: Job? = null
    @Volatile private var folder: File? = null
    @Volatile private var writing: String? = null

    /** Refusals of the API key in a row, and whether any clip has ever come. See [ClipRules.stopAsking]. */
    private val authFails = AtomicInteger(0)
    @Volatile private var everWorked = false

    fun forgetRefusals() {
        authFails.set(0)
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
            synchronized(lock) {
                val cur = _state.value
                if (cur.id == id && (cur.phase == ClipPhase.WAITING || cur.phase == ClipPhase.LOADING || cur.phase == ClipPhase.READY)) return
                job?.cancel()
                if (cur.id.isNotEmpty() && cur.id != id) deleteFiles(app, cur.id)
                if (ClipRules.stopAsking(authFails.get(), everWorked)) {
                    _state.value = ClipState(id, ClipPhase.FAILED, message = ClipRules.message(ClipRules.Failure.AUTH))
                    return
                }
                _state.value = ClipState(id, ClipPhase.WAITING)
                job = scope.launch { run(app, id, cameraId, at) }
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
                job?.cancel()
                job = null
                _state.value = ClipState()
            }
            sweep(context.applicationContext, wipeAll = true)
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
    private fun put(s: ClipState): Boolean = synchronized(lock) {
        if (_state.value.id != s.id) {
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

    private suspend fun run(app: Context, id: String, cameraId: String, at: Long) {
        val d = dir(app)
        val finalFile = File(d, ClipRules.fileName(id))
        val part = File(d, ClipRules.partName(id))
        try {
            val cfg = ProtectPrefs.config.value
            if (!cfg.ready) throw Refused(ClipRules.Failure.OTHER)
            val w = ClipRules.window(at, ClipPrefs.seconds.value)
            // The recording is only complete a little after the stretch ends; wait for that instead of asking too early.
            val wait = ClipRules.waitMs(w, System.currentTimeMillis())
            if (wait > 0) {
                put(ClipState(id, ClipPhase.WAITING))
                delay(wait)
            }
            sweep(app)
            deleteFiles(app, id)
            if (!ClipRules.fitsFreeSpace(0L, d.usableSpace)) throw Refused(ClipRules.Failure.NO_ROOM)
            put(ClipState(id, ClipPhase.LOADING))
            writing = part.name
            download(cfg, w, cameraId, part, id, d)
            if (part.length() <= 0L) throw Refused(ClipRules.Failure.EMPTY)
            if (!part.renameTo(finalFile)) throw IOException("rename failed")
            writing = null
            authFails.set(0)
            everWorked = true
            if (!put(ClipState(id, ClipPhase.READY, file = finalFile, bytes = finalFile.length()))) finalFile.delete()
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
            if (f == ClipRules.Failure.AUTH) authFails.incrementAndGet() else authFails.set(0)
            EventLog.log(TAG, "A video clip couldn't be loaded: " + (if (e is HttpError) "HTTP ${e.code}" else f.name))
            put(ClipState(id, ClipPhase.FAILED, message = ClipRules.message(f)))
        } finally {
            if (writing == part.name) writing = null
            // A half-written file never stays behind, whether the try failed, was cancelled or finished.
            try { part.delete() } catch (_: Exception) {}
        }
    }

    /** Copies the console's answer into [part]. Blocking reads, so it runs in its own context and is cancelled with the call. */
    private suspend fun download(cfg: ProtectConfig, w: ClipRules.Window, cameraId: String, part: File, id: String, d: File) = withContext(Dispatchers.IO) {
        val base = ProtectEvents.client(cfg)
        // This client is only for this download: a long read is allowed (the console may make the file as it sends it), and no pings.
        val client = base.newBuilder()
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(150, TimeUnit.SECONDS)
            .pingInterval(0, TimeUnit.SECONDS)
            .build()
        try {
            val url = ProtectParse.base(cfg.host).removeSuffix(ProtectParse.API_PATH) + ClipRules.EXPORT_PATH + "?" + ClipRules.query(cameraId, w)
            val req = Request.Builder().url(url).header("X-API-Key", cfg.apiKey.trim()).header("Accept", "video/mp4, */*").build()
            val call = client.newCall(req)
            coroutineScope {
                // When this download is cancelled (the picture was closed), the blocked read is cancelled with it.
                val watcher = launch {
                    try {
                        awaitCancellation()
                    } finally {
                        call.cancel()
                    }
                }
                try {
                    call.execute().use { r ->
                        if (!r.isSuccessful) throw HttpError(r.code)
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
                        var lastSpace = 0L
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
                                    if (total - lastSpace >= SPACE_CHECK_EVERY) {
                                        lastSpace = total
                                        if (!ClipRules.fitsFreeSpace(SPACE_CHECK_EVERY, d.usableSpace)) throw Refused(ClipRules.Failure.NO_ROOM)
                                    }
                                    out.write(buf, 0, n)
                                    if (total - lastShown >= PROGRESS_EVERY) {
                                        lastShown = total
                                        put(ClipState(id, ClipPhase.LOADING, bytes = total))
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    watcher.cancel()
                }
            }
        } finally {
            ProtectEvents.release(client)
        }
    }
}
