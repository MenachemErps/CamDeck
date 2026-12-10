package app.camdeck.rip

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import app.camdeck.data.Prefs
import app.camdeck.util.EventLog
import app.camdeck.util.NetBudget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Does the whole job in the background so nobody has to watch it:
 *  - rips each track to a FLAC file in the tablet's private storage (one track after another, at low priority so the camera
 *    stream is not disturbed),
 *  - looks the album up while ripping (MusicBrainz first, then the photo and the AI),
 *  - saves each finished track to the network storage as soon as the names are final, one at a time, paced like the other
 *    background transfers, retrying with longer and longer waits when the network is down,
 *  - deletes a temporary track only after the server has confirmed the file, and keeps everything on the tablet
 *    (and picks up again after a restart) until then.
 * One disc is ripped at a time (there is one drive); uploads of earlier discs continue while the next disc is being ripped.
 */
object RipRunner {
    private fun dispatcher(name: String): CoroutineDispatcher =
        Executors.newSingleThreadExecutor { r ->
            Thread({
                try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) } catch (_: Exception) {}
                r.run()
            }, name)
        }.asCoroutineDispatcher()

    private val ripDispatcher = dispatcher("camdeck-rip")
    private val uploadDispatcher = dispatcher("camdeck-rip-upload")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _jobs = MutableStateFlow<List<RipJob>>(emptyList())
    val jobs: StateFlow<List<RipJob>> = _jobs
    private val _photo = MutableStateFlow<ByteArray?>(null)

    /** The photo of the next disc's case, taken before the disc goes in. */
    val photo: StateFlow<ByteArray?> = _photo
    private val _busy = MutableStateFlow(false)

    /** True while a disc is being read (the drive is in use). */
    val busy: StateFlow<Boolean> = _busy

    private val cancelled = ConcurrentHashMap.newKeySet<String>()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val saveLock = Any()
    @Volatile private var ripId: String? = null
    @Volatile private var uploaderStarted = false
    @Volatile private var resumed = false

    fun setPhoto(bytes: ByteArray?) { _photo.value = bytes }

    // ------------------------------------------------------------ files and saved state

    private fun root(c: Context): File = File(c.filesDir, "rips").apply { mkdirs() }
    private fun dir(c: Context, id: String): File = File(root(c), id)
    private fun ripFile(d: File, index: Int): File = File(d, String.format(Locale.US, "t%02d.flac", index + 1))

    private fun save(c: Context, job: RipJob) {
        synchronized(saveLock) {
            try {
                val d = dir(c, job.id)
                d.mkdirs()
                val tmp = File(d, "job.json.tmp")
                tmp.writeText(job.toJson().toString(), Charsets.UTF_8)
                val f = File(d, "job.json")
                if (!tmp.renameTo(f)) {
                    f.delete()
                    tmp.renameTo(f)
                }
            } catch (e: Exception) {
                EventLog.log("Rip", "Couldn't save the state of a disc: " + e.javaClass.simpleName)
            }
        }
    }

    /** Changes one job, publishes it to the screen and (unless [persist] is false) saves it. Returns the new state. */
    private fun change(c: Context, id: String, persist: Boolean = true, f: (RipJob) -> RipJob): RipJob? {
        var out: RipJob? = null
        _jobs.update { list -> list.map { j -> if (j.id == id) f(j).also { out = it } else j } }
        val job = out
        if (job != null && persist) save(c, job)
        return job
    }

    private fun checkCancel(id: String) {
        if (cancelled.contains(id)) throw CancellationException("Cancelled")
    }

    private fun why(e: Throwable): String = e.message ?: e.javaClass.simpleName

    // ------------------------------------------------------------ controls (called from the screen)

    /** Starts ripping the disc that is in [device]. Returns false when a disc is already being read. */
    fun start(context: Context, device: UsbDevice, photo: ByteArray?): Boolean {
        val app = context.applicationContext
        if (!_busy.compareAndSet(false, true)) return false
        val id = UUID.randomUUID().toString().take(8)
        val job = RipJob(id = id, created = System.currentTimeMillis(), stage = JobStage.READING, hasPhoto = photo != null)
        _jobs.update { it + job }
        save(app, job)
        _photo.value = null
        ripId = id
        RipService.start(app)
        scope.launch(ripDispatcher) {
            try {
                ripDisc(app, id, device, photo)
            } finally {
                ripId = null
                _busy.value = false
            }
        }
        return true
    }

    /** The user checked the names (maybe fixed them): from now on the ripped tracks may be saved. */
    fun confirm(context: Context, id: String, meta: AlbumMeta) {
        val app = context.applicationContext
        change(app, id) { j ->
            val edited = if (meta == j.meta) meta else meta.copy(source = MetaSource.MANUAL)
            j.copy(meta = edited, confirmed = true, message = "").touch()
        }
        RipService.start(app)
        ensureUploader(app)
        wake.trySend(Unit)
    }

    /** Stops a disc. A disc being ripped stops within a moment; one that is waiting or saving stops at once. */
    fun cancel(context: Context, id: String) {
        val app = context.applicationContext
        cancelled.add(id)
        if (ripId != id) scope.launch(Dispatchers.IO) { finishCancel(app, id) }
    }

    fun cancelAll(context: Context) {
        for (j in _jobs.value) if (j.stage.active) cancel(context, j.id)
    }

    /** Takes a finished, failed, cancelled or waiting disc off the list and deletes its temporary files. */
    fun remove(context: Context, id: String) {
        val app = context.applicationContext
        cancelled.add(id)
        _jobs.update { l -> l.filter { it.id != id } }
        scope.launch(Dispatchers.IO) {
            try { dir(app, id).deleteRecursively() } catch (_: Exception) {}
            cancelled.remove(id)
        }
    }

    /** Tries again to save a disc that gave up (after the network or the login was fixed). */
    fun retry(context: Context, id: String) {
        val app = context.applicationContext
        val job = _jobs.value.firstOrNull { it.id == id } ?: return
        if (!job.ripDone) return
        change(app, id) { it.copy(stage = JobStage.UPLOADING, failures = 0, message = "").touch() }
        RipService.start(app)
        ensureUploader(app)
        wake.trySend(Unit)
    }

    /** Loads discs left over from before (the app was closed, the tablet restarted) and carries on saving them. */
    fun resume(context: Context) {
        if (resumed) return
        resumed = true
        val app = context.applicationContext
        scope.launch(Dispatchers.IO) {
            val loaded = ArrayList<RipJob>()
            val old = System.currentTimeMillis() - 24 * 3600_000L
            root(app).listFiles()?.forEach { d ->
                if (!d.isDirectory) return@forEach
                val job = try { RipJob.fromJson(JSONObject(File(d, "job.json").readText(Charsets.UTF_8))) } catch (_: Exception) { null }
                if (job == null) {
                    if (d.lastModified() < old) d.deleteRecursively()
                    return@forEach
                }
                when {
                    job.stage == JobStage.DONE || job.stage == JobStage.CANCELLED -> d.deleteRecursively()
                    !job.ripDone && job.stage.active -> loaded += job.copy(
                        stage = JobStage.FAILED, progress = 0f,
                        message = "CamDeck was closed while this disc was being ripped. Remove it and rip the disc again.",
                    )
                    // Ripped, but CamDeck was closed before the album lookup finished: the names have to be typed.
                    job.ripDone && !job.identDone && job.stage != JobStage.FAILED -> loaded += job.copy(
                        identDone = true, needsConfirm = true, confirmed = false,
                        meta = job.meta.copy(note = "CamDeck was closed before the album was looked up. Type the names."),
                    ).touch()
                    else -> loaded += job.touch()
                }
            }
            if (loaded.isEmpty()) return@launch
            _jobs.update { cur -> loaded.filter { l -> cur.none { it.id == l.id } } + cur }
            if (loaded.any { it.uploadable }) {
                EventLog.log("Rip", "Carrying on saving " + loaded.count { it.uploadable } + " disc(s) from before")
                RipService.start(app)
                ensureUploader(app)
                wake.trySend(Unit)
            }
        }
    }

    private fun finishCancel(app: Context, id: String) {
        change(app, id, persist = false) { it.copy(stage = JobStage.CANCELLED, progress = 0f, message = "Cancelled") }
        try { dir(app, id).deleteRecursively() } catch (_: Exception) {}
        cancelled.remove(id)
    }

    // ------------------------------------------------------------ ripping

    private suspend fun waitReady(drive: ScsiDrive) {
        var last: Exception? = null
        repeat(40) {
            try {
                drive.testUnitReady()
                return
            } catch (e: ScsiException) {
                // -1 is a USB failure, not "still spinning up".
                if (e.senseKey == -1) throw e
                last = e
            }
            delay(1000)
        }
        throw IOException("The drive isn't ready. Is there a disc in it? (" + (last?.message ?: "no answer") + ")")
    }

    private suspend fun ripDisc(app: Context, id: String, device: UsbDevice, photo: ByteArray?) {
        val d = dir(app, id)
        var drive: ScsiDrive? = null
        var identJob: Job? = null
        try {
            d.mkdirs()
            if (photo != null) {
                try { File(d, "photo.jpg").writeBytes(photo) } catch (_: Exception) {}
            }
            val usb = app.getSystemService(UsbManager::class.java) ?: throw IOException("USB isn't available on this tablet.")
            val dr = ScsiDrive.open(usb, device)
            drive = dr
            dr.logger = { EventLog.log("Rip", it) }
            val (model, kind) = dr.inquiry()
            if (kind == 0) throw IOException("That USB device looks like a flash drive or a hard disk ($model), not a CD drive.")
            waitReady(dr)
            val (all, leadOut) = dr.readToc()
            val audio = all.filter { it.isAudio }
            if (audio.isEmpty()) throw IOException("This disc has no audio tracks. CamDeck rips audio CDs only.")
            val free = d.usableSpace
            if (!RipPlan.enoughSpace(free, audio)) throw IOException("Not enough free space on the tablet (" + free / 1048576 + " MB free).")
            val discId = DiscId.compute(all)
            val tracks = audio.map { JobTrack(it.number, it.startLba, it.endLba) }
            change(app, id) { it.copy(stage = JobStage.RIPPING, tracks = tracks, discId = discId, leadOut = leadOut, message = "") }
            EventLog.log("Rip", "Disc: " + audio.size + " audio tracks, disc id " + (discId ?: "none") + ", drive " + model)
            ensureUploader(app)
            val lookup = scope.launch(Dispatchers.IO) { identify(app, id, audio, discId, photo) }
            identJob = lookup

            val cfg = RipPrefs.currentConfig()
            val ripper = CdRipper(dr, RipOptions(speedX = cfg.speedX, sectorsPerRead = 26, retries = 3, useC2 = cfg.useC2, abortOnError = false, offsetSamples = 0))
            var lastEmit = 0L
            var withErrors = 0
            for ((i, t) in audio.withIndex()) {
                checkCancel(id)
                val part = File(d, String.format(Locale.US, "t%02d.flac.part", i + 1))
                val fin = ripFile(d, i)
                val total = (t.endLba - t.startLba).coerceAtLeast(0).toLong() * 588L
                var errs = 0
                FileOutputStream(part).buffered(1 shl 16).use { os ->
                    val sink = FlacSink(os, total, cfg.flacLevel)
                    try {
                        val res = ripper.rip(t.startLba, t.endLba, leadOut, sink, { p ->
                            val now = System.currentTimeMillis()
                            if (now - lastEmit > 400) {
                                lastEmit = now
                                change(app, id, persist = false) { it.copy(progress = (i + p) / audio.size, currentTrack = i + 1) }
                            }
                        }, { checkCancel(id) })
                        errs = res.errorSectors
                        sink.finish()
                    } catch (e: Exception) {
                        sink.abort()
                        throw e
                    }
                }
                if (!part.renameTo(fin)) throw IOException("Couldn't save track " + (i + 1) + " on the tablet.")
                if (errs > 0) withErrors++
                change(app, id) { j ->
                    j.copy(
                        tracks = j.tracks.mapIndexed { k, jt -> if (k == i) jt.copy(ripped = true, errorSectors = errs) else jt },
                        progress = (i + 1f) / audio.size, currentTrack = i + 1,
                    ).touch()
                }
                wake.trySend(Unit)
            }
            if (cfg.ejectWhenDone) {
                try { dr.eject() } catch (e: Exception) { EventLog.log("Rip", "Couldn't open the tray: " + why(e)) }
            }
            lookup.join()
            val note = if (withErrors > 0) "$withErrors track(s) had unreadable spots. The disc may be scratched or dirty." else ""
            change(app, id) { it.copy(progress = 1f, message = note).touch() }
            wake.trySend(Unit)
        } catch (e: CancellationException) {
            finishCancel(app, id)
        } catch (e: Exception) {
            EventLog.log("Rip", "Ripping failed: " + e.javaClass.simpleName + ": " + e.message)
            change(app, id) { it.copy(stage = JobStage.FAILED, progress = 0f, message = why(e)) }
        } finally {
            try { drive?.close() } catch (_: Exception) {}
            identJob?.cancel()
        }
    }

    /** Finds the album while the disc is being ripped, and keeps the cover picture next to the tracks. */
    private suspend fun identify(app: Context, id: String, audio: List<TocTrack>, discId: String?, photo: ByteArray?) {
        val cfg = RipPrefs.currentConfig()
        val r = try {
            Identify.forDisc(Prefs.current, audio, discId, photo)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EventLog.log("Rip", "Album lookup failed: " + e.javaClass.simpleName)
            Identified(AlbumMeta(source = MetaSource.NONE, note = "The album couldn't be looked up: " + why(e)), null, "", true)
        }
        val picture = r.cover
        val skipPhoto = picture != null && r.coverNote == "Your photo" && !cfg.photoAsCover
        var saved = false
        if (picture != null && !skipPhoto) {
            try {
                File(dir(app, id), "cover.img").writeBytes(picture.data)
                saved = true
            } catch (e: Exception) {
                EventLog.log("Rip", "Couldn't keep the cover picture: " + e.javaClass.simpleName)
            }
        }
        val note = if (saved) r.coverNote else ""
        change(app, id) { it.copy(meta = r.meta, needsConfirm = r.needsConfirm, confirmed = !r.needsConfirm, identDone = true, hasCover = saved, coverNote = note).touch() }
        EventLog.log("Rip", "Album: " + r.meta.source.label + (if (r.needsConfirm) ", needs your OK" else ""))
        ensureUploader(app)
        wake.trySend(Unit)
    }

    // ------------------------------------------------------------ saving to the network

    private fun ensureUploader(app: Context) {
        synchronized(this) {
            if (uploaderStarted) return
            uploaderStarted = true
        }
        scope.launch(uploadDispatcher) {
            for (signal in wake) {
                try {
                    drain(app)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    EventLog.log("Rip", "Saving loop error: " + e.javaClass.simpleName)
                }
            }
        }
    }

    /** Saves everything that can be saved now, one track at a time, until nothing is left or the network gives up. */
    private suspend fun drain(app: Context) {
        var link: RipNas.Link? = null
        var pw: CharArray? = null
        try {
            while (true) {
                val job = _jobs.value.firstOrNull { it.uploadable && !cancelled.contains(it.id) } ?: break
                val dest = RipPrefs.current()
                if (pw == null) pw = RipPrefs.password()
                val secret = pw
                if (!dest.ready || secret == null) {
                    val msg = "Set up the network destination in Settings \u2192 Music \u2192 Rip CDs" +
                        if (job.ripDone) ", then press Retry. The ripped files stay on the tablet." else ". The ripped files stay on the tablet until then."
                    // A finished rip stops here (so the notification can go away); one still ripping just carries the message.
                    change(app, job.id) { j -> if (j.ripDone) j.copy(stage = JobStage.FAILED, message = msg) else j.copy(message = msg) }
                    break
                }
                try {
                    val l = link ?: RipNas.connect(dest, secret).also { link = it }
                    uploadOne(app, job.id, l, dest)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    try { link?.close() } catch (_: Exception) {}
                    link = null
                    if (cancelled.contains(job.id)) {
                        finishCancel(app, job.id)
                        continue
                    }
                    val n = job.failures + 1
                    EventLog.log("Rip", "Saving failed (" + n + "): " + e.javaClass.simpleName)
                    if (n >= 5) {
                        change(app, job.id) { it.copy(stage = JobStage.FAILED, failures = n, message = "Couldn't save to the network: " + why(e) + ". Fix it, then press Retry.") }
                    } else {
                        val wait = RipPlan.backoffMs(n)
                        change(app, job.id) { it.copy(failures = n, message = "Couldn't save to the network (" + why(e) + "). Trying again in " + wait / 1000 + " s.") }
                        delay(wait)
                    }
                }
            }
        } finally {
            try { link?.close() } catch (_: Exception) {}
            pw?.fill('\u0000')
        }
    }

    private fun loadCover(d: File, job: RipJob): RipCover? {
        if (!job.hasCover) return null
        return try {
            val b = File(d, "cover.img").readBytes()
            val (w, h) = PhotoPrep.bounds(b)
            RipCover(PhotoPrep.sniff(b) ?: "image/jpeg", b, w, h)
        } catch (_: Exception) {
            null
        }
    }

    /** The size the finished file will have, found by writing it into a counter. Lets a retry recognise a file that already arrived. */
    private fun countRetag(src: File, tags: List<Pair<String, String>>, cover: RipCover?): Long {
        val counter = object : OutputStream() {
            var n = 0L
            override fun write(b: Int) { n++ }
            override fun write(b: ByteArray, off: Int, len: Int) { n += len }
        }
        FileInputStream(src).use { FlacHeader.retag(it, counter, tags, cover) }
        return counter.n
    }

    private suspend fun uploadOne(app: Context, id: String, link: RipNas.Link, dest: RipDest) {
        val job = _jobs.value.firstOrNull { it.id == id } ?: return
        val d = dir(app, id)
        val albumDir = RipPlan.albumDir(dest.folder, job.meta)
        RipNas.ensureDir(link.disk, albumDir)
        val idx = job.tracks.indexOfFirst { it.ripped && !it.uploaded }
        if (idx >= 0) {
            val src = ripFile(d, idx)
            if (!src.exists()) throw IOException("The temporary file for track " + (idx + 1) + " is missing.")
            NetBudget.awaitQuiet()
            val cover = loadCover(d, job)
            val tags = RipPlan.tags(job.meta, idx, job.tracks.size, job.discId)
            val expected = countRetag(src, tags, cover)
            val want = RipNas.join(albumDir, RipPlan.trackName(idx, job.meta))
            var path = want
            var already = false
            if (RipNas.exists(link.disk, want)) {
                // The same file from an earlier try that was cut short before it was noted: don't save it twice.
                if (RipNas.sizeOf(link.disk, want) == expected) already = true
                else path = RipPlan.uniqueName(want) { RipNas.exists(link.disk, it) }
            }
            if (!already) {
                val sent = RipNas.write(link.disk, path, { cancelled.contains(id) }) { out ->
                    FileInputStream(src).use { FlacHeader.retag(it, out, tags, cover) }
                }
                val kept = RipNas.sizeOf(link.disk, path)
                if (kept != sent) throw IOException("The server reports $kept bytes for a file of $sent bytes.")
            }
            try { src.delete() } catch (_: Exception) {}
            val upd = change(app, id) { j ->
                j.copy(tracks = j.tracks.mapIndexed { i, t -> if (i == idx) t.copy(uploaded = true) else t }, failures = 0, message = "").touch()
            }
            EventLog.log("Rip", "Saved track " + (idx + 1) + " of " + job.tracks.size)
            finishIfDone(app, upd)
        } else if (job.ripDone && job.hasCover && !job.coverUploaded) {
            val f = File(d, "cover.img")
            val bytes = if (f.exists()) f.readBytes() else ByteArray(0)
            if (bytes.isNotEmpty()) {
                val ext = if (PhotoPrep.sniff(bytes) == "image/png") "png" else "jpg"
                val path = RipNas.join(albumDir, "cover.$ext")
                if (!RipNas.exists(link.disk, path)) {
                    RipNas.write(link.disk, path, { cancelled.contains(id) }) { out -> out.write(bytes) }
                }
            }
            val upd = change(app, id) { j -> j.copy(coverUploaded = true, failures = 0, message = "").touch() }
            finishIfDone(app, upd)
        }
    }

    /** Everything has arrived: the temporary folder (photo, cover, state) is no longer needed. */
    private fun finishIfDone(app: Context, job: RipJob?) {
        if (job == null || job.stage != JobStage.DONE) return
        try { dir(app, job.id).deleteRecursively() } catch (_: Exception) {}
        EventLog.log("Rip", "Saved to the network: " + job.title)
    }
}
