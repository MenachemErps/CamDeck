package app.camdeck.music

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import app.camdeck.data.Prefs
import app.camdeck.music.ZemerNasPlan.LocalSong
import app.camdeck.music.ZemerNasSchedule.Outcome
import app.camdeck.rip.RipNas
import app.camdeck.rip.RipPrefs
import app.camdeck.util.EventLog
import app.camdeck.util.NetBudget
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.share.DiskShare
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.time.LocalDateTime
import java.util.EnumSet

/** Settings → Music → Zemer downloads to the NAS. Everything off by default. Saved in the small cache store. */
data class ZemerNasConfig(
    val on: Boolean = false,
    /** Folder under the write share's folder (Settings → Rip CDs, or the login on this card) that gets Artist\Album folders. */
    val folder: String = "Zemer",
    /** Offer to remove songs from the tablet once their NAS copy has been checked. Android asks to confirm every time. */
    val deleteAfter: Boolean = false,
) {
    fun toJson(): String = JSONObject().put("on", on).put("folder", folder).put("del", deleteAfter).toString()

    companion object {
        fun fromJson(t: String?): ZemerNasConfig = try {
            if (t.isNullOrBlank()) ZemerNasConfig() else JSONObject(t).let {
                ZemerNasConfig(it.optBoolean("on", false), it.optString("folder", "Zemer").ifBlank { "Zemer" }, it.optBoolean("del", false))
            }
        } catch (_: Exception) {
            ZemerNasConfig()
        }
    }
}

/**
 * Copies the songs Zemer has downloaded on this tablet (its `Music/Zemer` folder, Android's shared music storage) to the NAS, as
 * `<folder>\<album artist>\<album>\NN Title.ext` with a `cover.jpg` in each album folder ([ZemerNasPlan]). Off until switched on.
 *
 * Safe by design:
 *  - every file is written by [RipNas.write] (a `.part` file, the server's size checked, then renamed), then read back from the NAS
 *    and compared byte for byte (SHA-256) with the tablet's file; only a match is recorded as checked ([ZemerNasPlan.Ledger]);
 *  - a file already on the NAS under that name is compared, never overwritten: the same file is adopted, a different one gets "(2)";
 *  - one file at a time, paced by [NetBudget.bulk] like the CD ripper, so the cameras keep their Wi-Fi; nothing runs during
 *    Shabbos / Yom Tov; switching it off stops the copy at the next piece;
 *  - only one copy runs at a time ([runLock]): before, Copy now and the automatic run could both copy the same song at once, and the
 *    one that failed deleted the other's half-written file;
 *  - the copy has an NAS connection of its own ([RipNas.connect]); if it drops anyway (the NAS restarted, Wi-Fi blinked), it connects
 *    again and retries that song, up to [MAX_RECONNECTS] times a run. Before, one dropped connection failed every song left in a second
 *    (Dec 15 log: 456 "DiskShare has already been closed");
 *  - a run that keeps failing stops early: after [GIVE_UP_AFTER] failures in a row with nothing copied yet, or [GIVE_UP_AFTER_PROGRESS]
 *    after some songs went through; the rest is left for the next run. Before, a NAS that refused every file (Dec 14) had all 603
 *    songs uploaded and thrown away, one after another, for an hour;
 *  - every error is caught and shown on the card; a failed file is retried on a later run; the app is never brought down;
 *  - nothing is ever deleted by this job. Removing songs from the tablet is a separate step ([deletable]) that only offers songs whose
 *    NAS copy was checked, is unchanged on the tablet, and is still on the NAS at the right size, and Android itself asks to confirm.
 *
 * In the background: it runs inside CamDeck's own process, which the keep-alive service keeps running, so it goes on with the screen
 * off. After an update or a reboot Android starts CamDeck again (BootReceiver, MY_PACKAGE_REPLACED), the app starts this loop, and the
 * first look is a few minutes later. Each song is recorded as soon as it is checked, so a copy cut off by an update carries on with the
 * next song; a half-written `.part` file is simply written again.
 *
 * How often ([ZemerNasSchedule]): every 6 hours once everything is copied (one look at the tablet's music list, no NAS connection).
 * While songs are waiting it looks sooner: hourly during Shabbos (clock only) and after a run that made progress, and 2, 4, then 6
 * hours after runs that copied nothing (NAS off, or every file refused). Copy now runs at once.
 */
object ZemerNasCopy {
    private const val TAG = "ZemerNAS"
    private const val CFG = "zemer_nas"
    private const val LEDGER = "zemer_nas_ledger"
    private const val FIRST_MS = 5 * 60_000L
    private const val BUF = 64 * 1024
    /** A run that copied nothing stops after this many failures in a row. */
    private const val GIVE_UP_AFTER = 3
    /** A run that did copy some songs stops after this many failures in a row. */
    private const val GIVE_UP_AFTER_PROGRESS = 5
    /** How often one run connects again after the NAS connection dropped. */
    private const val MAX_RECONNECTS = 3

    data class Status(
        val running: Boolean = false,
        val text: String = "",
        /** Songs whose NAS copy is checked. */
        val copied: Int = 0,
        /** Songs Zemer has on the tablet right now. */
        val onTablet: Int = 0,
        val lastRun: Long = 0L,
    )

    private val handler = CoroutineExceptionHandler { _, e -> EventLog.log(TAG, "Unexpected error: " + e.javaClass.simpleName) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + handler)
    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status
    private val _config = MutableStateFlow(ZemerNasConfig())
    val config: StateFlow<ZemerNasConfig> = _config
    @Volatile private var loaded = false
    @Volatile private var job: Job? = null
    @Volatile private var loop: Job? = null
    private val lock = Any()
    /** One copy at a time, whether it was started by the loop or by Copy now. */
    private val runLock = Mutex()

    fun load() {
        if (loaded || !Prefs.ready) return
        synchronized(lock) {
            if (loaded) return
            loaded = true
            _config.value = ZemerNasConfig.fromJson(try { Prefs.getCache(CFG) } catch (_: Exception) { null })
        }
    }

    fun update(change: (ZemerNasConfig) -> ZemerNasConfig) {
        load()
        val next = change(_config.value)
        _config.value = next
        try { Prefs.putCache(CFG, next.toJson()) } catch (_: Exception) {}
    }

    /** Starts the background copy (does nothing while switched off). Safe to call more than once. */
    fun start(context: Context) {
        val app = context.applicationContext
        synchronized(lock) {
            if (loop?.isActive == true) return
            loop = scope.launch {
                delay(FIRST_MS)
                var streak = 0
                while (isActive) {
                    var outcome = Outcome(left = 0)
                    try {
                        load()
                        if (_config.value.on) outcome = runLock.withLock { runOnce(app, "automatic") }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        EventLog.log(TAG, "Copy failed: " + e.javaClass.simpleName)
                        outcome = Outcome(left = 1)
                    }
                    streak = ZemerNasSchedule.nextStreak(outcome, streak)
                    delay(ZemerNasSchedule.nextDelay(outcome, streak))
                }
            }
        }
    }

    /** Copy now. Returns the job, or null when a copy is already running. */
    fun runNow(context: Context): Job? {
        val app = context.applicationContext
        synchronized(lock) {
            if (job?.isActive == true || runLock.isLocked) return null
            val j = scope.launch { runLock.withLock { runOnce(app, "Copy now") } }
            job = j
            return j
        }
    }

    /**
     * True during Shabbos and Yom Tov: the player's lock, or (when the music screen hasn't been opened since the app started, so the
     * player hasn't worked it out) the next lock window from [ShabbosGuard] when it has already begun.
     */
    private fun shabbos(): Boolean {
        if (MusicPlayer.state.value.lockUntil != null) return true
        return try {
            val w = ShabbosGuard.nextWindow() ?: return false
            val now = LocalDateTime.now()
            !now.isBefore(w.start) && now.isBefore(w.end)
        } catch (_: Throwable) {
            false
        }
    }

    private fun set(text: String, running: Boolean? = null) {
        _status.value = _status.value.copy(text = text, running = running ?: _status.value.running)
    }

    private fun ledger(): ZemerNasPlan.Ledger = ZemerNasPlan.Ledger.fromJson(try { Prefs.getCache(LEDGER) } catch (_: Exception) { null })

    private fun saveLedger(l: ZemerNasPlan.Ledger) {
        try { Prefs.putCache(LEDGER, l.toJson()) } catch (_: Exception) {}
    }

    // ------------------------------------------------------------ the songs Zemer saved on the tablet

    /** Zemer's downloads, from Android's music list. Empty when there is no permission or nothing there. Never throws. */
    fun localSongs(context: Context): List<LocalSong> {
        if (!MusicPlayer.hasAudioPermission(context)) return emptyList()
        val out = ArrayList<LocalSong>()
        try {
            val uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            val proj = arrayOf(
                MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, "album_artist",
                MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.TRACK, MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DATE_MODIFIED,
            )
            val (sel, args) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND ${MediaStore.MediaColumns.IS_PENDING} = 0" to arrayOf("Music/Zemer/%")
            } else {
                "${MediaStore.MediaColumns.DATA} LIKE ?" to arrayOf("%/Music/Zemer/%")
            }
            context.contentResolver.query(uri, proj, sel, args, null)?.use { c ->
                while (c.moveToNext()) {
                    val size = c.getLong(7)
                    if (size <= 0) continue
                    out += LocalSong(
                        id = c.getLong(0),
                        title = c.getString(1).orEmpty(),
                        artist = c.getString(2).orEmpty().let { if (it == "<unknown>") "" else it },
                        albumArtist = c.getString(3).orEmpty(),
                        album = c.getString(4).orEmpty(),
                        track = (c.getInt(5) % 1000).coerceAtLeast(0),
                        displayName = c.getString(6).orEmpty(),
                        size = size,
                        modified = c.getLong(8),
                    )
                }
            }
        } catch (e: Exception) {
            EventLog.log(TAG, "Couldn't list Zemer's downloads: " + e.javaClass.simpleName)
        }
        return out
    }

    private fun contentUri(id: Long): Uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)

    // ------------------------------------------------------------ copying

    /** One run. Returns how many songs are still not on the NAS, for [ZemerNasSchedule]. Call only while holding [runLock]. */
    private suspend fun runOnce(context: Context, why: String): Outcome {
        load()
        val cfg = _config.value
        if (!cfg.on) return Outcome(left = 0)
        if (shabbos()) { set("Waiting: Shabbos / Yom Tov."); return Outcome(left = 1, waiting = true) }
        val dest = RipPrefs.current()
        // Nothing can be copied until the login is set; checked again at the normal 6-hour pace.
        if (!dest.ready) { set("Set the NAS login on this card first."); return Outcome(left = 0) }
        val songs = localSongs(context)
        val l = ledger()
        l.prune(songs.map { it.id }.toSet())
        val todo = songs.filter { !l.isCopied(it) }
        _status.value = _status.value.copy(onTablet = songs.size, copied = songs.count { l.mayDelete(it) })
        if (todo.isEmpty()) {
            saveLedger(l)
            _status.value = _status.value.copy(text = if (songs.isEmpty()) "No Zemer downloads on the tablet." else "Everything is on the NAS.", lastRun = System.currentTimeMillis())
            return Outcome(left = 0)
        }
        val pw = RipPrefs.password() ?: run { set("The saved NAS password can't be read. Type it again on this card."); return Outcome(left = 0) }
        set("Connecting\u2026", running = true)
        EventLog.log(TAG, "Copy started ($why): ${todo.size} song(s)")
        var done = 0
        var failed = 0
        var failRun = 0
        var gaveUp: String? = null
        val root = RipNas.join(dest.folder, cfg.folder)
        val cancelled = { !_config.value.on || MusicPlayer.state.value.lockUntil != null }
        // Checked once per file too, so a copy that runs into Shabbos stops there.
        val stopNow = { cancelled() || shabbos() }
        var stoppedForShabbos = false
        try {
            var link = RipNas.connect(dest, pw)
            try {
                var reconnects = 0
                val plan = ZemerNasPlan.plan(todo, root)
                val folders = LinkedHashSet<String>()
                for ((i, c) in plan.withIndex()) {
                    if (stopNow()) {
                        stoppedForShabbos = _config.value.on
                        set("Stopped.")
                        break
                    }
                    set("Copying ${i + 1} of ${plan.size}: ${c.song.title}")
                    var path: String? = null
                    fun attempt(lk: RipNas.Link): Throwable? = try {
                        RipNas.ensureDir(lk.disk, c.folder)
                        path = copyOne(context, lk.disk, c, cancelled)
                        null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        e
                    }
                    var err = attempt(link)
                    // The connection itself dropped (not just this one file): connect again and try this song once more.
                    if (err != null && reconnects < MAX_RECONNECTS && RipNas.connectionLost(err, link)) {
                        reconnects++
                        EventLog.log(TAG, "The NAS connection dropped (" + RipNas.friendly(err) + "); connecting again ($reconnects of $MAX_RECONNECTS)")
                        try { link.close() } catch (_: Exception) {}
                        link = RipNas.connect(dest, pw)
                        err = attempt(link)
                    }
                    val p = path
                    if (err == null && p != null) {
                        l.put(c.song, p, verified = true)
                        saveLedger(l)
                        folders += c.folder
                        done++
                        failRun = 0
                    } else {
                        val e = err ?: IOException("Unknown error")
                        failed++
                        failRun++
                        EventLog.log(TAG, "Couldn't copy \"${c.song.title}\": " + (e.message ?: e.javaClass.simpleName))
                        // Several in a row failed: the rest would most likely fail the same way. Stop and leave them for the next run:
                        // after [GIVE_UP_AFTER] with nothing copied yet, after [GIVE_UP_AFTER_PROGRESS] once some songs went through.
                        val limit = if (done == 0) GIVE_UP_AFTER else GIVE_UP_AFTER_PROGRESS
                        if (failRun >= limit) {
                            gaveUp = "Stopped: $failRun songs in a row failed (" + RipNas.friendly(e) + "). It tries again later."
                            EventLog.log(TAG, "Stopped after $failRun failures in a row; the rest waits for the next run")
                            break
                        }
                    }
                }
                // A cover for every album folder that got songs and has none yet.
                for (f in folders) {
                    if (cancelled()) break
                    try { writeCover(context, link.disk, f, plan.filter { it.folder == f }.map { it.song }, cancelled) } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
                }
            } finally {
                try { link.close() } catch (_: Exception) {}
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            set("Couldn't reach the NAS: " + RipNas.friendly(e), running = false)
            EventLog.log(TAG, "Copy stopped: " + RipNas.friendly(e))
            return Outcome(left = todo.size - done, copied = done)
        } finally {
            pw.fill('\u0000')
            if (_status.value.running) _status.value = _status.value.copy(running = false)
        }
        val copied = songs.count { l.mayDelete(it) }
        _status.value = Status(
            running = false,
            text = gaveUp ?: ("Copied $done" + (if (failed > 0) ", $failed failed (tried again later)" else "") + "."),
            copied = copied, onTablet = songs.size, lastRun = System.currentTimeMillis(),
        )
        EventLog.log(TAG, "Copy done: $done copied, $failed failed")
        if (done > 0) try { MusicPlayer.loadLibrary(context, force = true) } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
        return Outcome(left = (todo.size - done).coerceAtLeast(0), copied = done, waiting = stoppedForShabbos)
    }

    /** Copies one song and checks it; returns where it is on the NAS. Throws when it couldn't be copied or didn't match. */
    private fun copyOne(context: Context, disk: DiskShare, c: ZemerNasPlan.Copy, cancelled: () -> Boolean): String {
        val local = hashLocal(context, c.song.id)
        var path = c.path
        var n = 1
        while (RipNas.exists(disk, path)) {
            // Already there: the same file is adopted, a different one is never overwritten.
            if (RipNas.sizeOf(disk, path) == c.song.size && hashRemote(disk, path, cancelled).contentEquals(local)) return path
            n++
            if (n > 50) throw IOException("Too many files with this name on the NAS.")
            path = c.path.substringBeforeLast('.') + " ($n)." + c.path.substringAfterLast('.')
        }
        val md = MessageDigest.getInstance("SHA-256")
        val sent = RipNas.write(disk, path, cancelled) { out ->
            val input = context.contentResolver.openInputStream(contentUri(c.song.id)) ?: throw IOException("The file can't be opened.")
            input.use { inp ->
                val buf = ByteArray(BUF)
                while (true) {
                    val r = inp.read(buf)
                    if (r < 0) break
                    md.update(buf, 0, r)
                    out.write(buf, 0, r)
                }
            }
        }
        val sentHash = md.digest()
        if (sent != c.song.size || !sentHash.contentEquals(local)) {
            try { disk.rm(path) } catch (_: Exception) {}
            throw IOException("The file changed while it was copied.")
        }
        // Read it back from the NAS: only a byte-for-byte match counts.
        if (!hashRemote(disk, path, cancelled).contentEquals(local)) {
            try { disk.rm(path) } catch (_: Exception) {}
            throw IOException("The copy on the NAS didn't match.")
        }
        return path
    }

    private fun hashLocal(context: Context, id: Long): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        val input = context.contentResolver.openInputStream(contentUri(id)) ?: throw IOException("The file can't be opened.")
        input.use { inp ->
            val buf = ByteArray(BUF)
            while (true) {
                val r = inp.read(buf)
                if (r < 0) break
                md.update(buf, 0, r)
            }
        }
        return md.digest()
    }

    private fun hashRemote(disk: DiskShare, path: String, cancelled: () -> Boolean): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        val f = disk.openFile(
            path,
            EnumSet.of(AccessMask.GENERIC_READ),
            EnumSet.noneOf(FileAttributes::class.java),
            EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ),
            SMB2CreateDisposition.FILE_OPEN,
            EnumSet.noneOf(SMB2CreateOptions::class.java),
        )
        try {
            f.inputStream.use { inp ->
                val buf = ByteArray(NetBudget.CHUNK)
                while (true) {
                    if (cancelled()) throw IOException("Cancelled")
                    NetBudget.bulk.acquireBlocking(buf.size)
                    val r = inp.read(buf)
                    if (r < 0) break
                    md.update(buf, 0, r)
                }
            }
        } finally {
            try { f.close() } catch (_: Exception) {}
        }
        return md.digest()
    }

    /** cover.jpg for an album folder that has none: the picture inside one of its songs, else the saved cover of the same album elsewhere. */
    private suspend fun writeCover(context: Context, disk: DiskShare, folder: String, songs: List<LocalSong>, cancelled: () -> Boolean) {
        val path = RipNas.join(folder, "cover.jpg")
        if (RipNas.exists(disk, path) || RipNas.exists(disk, RipNas.join(folder, "folder.jpg"))) return
        val bmp = songs.firstNotNullOfOrNull { embedded(context, it.id) } ?: savedCover(context, songs.first()) ?: return
        val bytes = ByteArrayOutputStream().use { o ->
            ArtDiskCache.fitTo(bmp, 1000).compress(Bitmap.CompressFormat.JPEG, 90, o)
            o.toByteArray()
        }
        if (bytes.isEmpty()) return
        RipNas.write(disk, path, cancelled) { it.write(bytes) }
    }

    private fun embedded(context: Context, id: Long): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, contentUri(id))
            r.embeddedPicture?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        } catch (_: Throwable) {
            null
        } finally {
            try { r.release() } catch (_: Throwable) {}
        }
    }

    /** The cover CamDeck already saved for this album in Zemer or on a share ([AlbumCopies]), fetched once if it isn't saved yet. */
    private suspend fun savedCover(context: Context, s: LocalSong): Bitmap? {
        for (t in AlbumCopies.named(s.album, s.albumArtist.ifBlank { s.artist })) {
            if (!t.isZemer && !t.isNetwork) continue
            ArtDiskCache.load(context, t.albumId, ArtDiskCache.MAX_PX)?.let { return it }
            val b = try { MusicPlayer.art(context, t, ArtDiskCache.MAX_PX) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
            if (b != null) {
                ArtDiskCache.save(context, t.albumId, b)
                return b
            }
        }
        return null
    }

    // ------------------------------------------------------------ removing from the tablet

    /**
     * The songs that may be removed from the tablet now: their NAS copy was checked, they are unchanged on the tablet, and the NAS
     * still has the file at the right size (asked again here, just before). Empty on any doubt. Never call on the main thread.
     */
    suspend fun deletable(context: Context): List<Uri> = withContext(Dispatchers.IO) {
        load()
        val songs = localSongs(context)
        val l = ledger()
        val candidates = songs.filter { l.mayDelete(it) }
        if (candidates.isEmpty()) return@withContext emptyList()
        val dest = RipPrefs.current()
        val pw = RipPrefs.password() ?: return@withContext emptyList()
        try {
            RipNas.connect(dest, pw).use { link ->
                candidates.filter { s ->
                    val p = l.entries[s.id]?.path ?: return@filter false
                    try { RipNas.exists(link.disk, p) && RipNas.sizeOf(link.disk, p) == s.size } catch (_: Exception) { false }
                }.take(500).map { contentUri(it.id) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            set("Couldn't check the NAS before removing: " + RipNas.friendly(e))
            emptyList()
        } finally {
            pw.fill('\u0000')
        }
    }

    /** After Android removed songs: the library is read again so the albums play from the NAS. */
    fun afterDelete(context: Context, removed: Int) {
        EventLog.log(TAG, "Removed $removed song(s) from the tablet after copying them to the NAS")
        set("Removed $removed song(s) from the tablet.")
        val app = context.applicationContext
        scope.launch {
            try { MusicPlayer.loadLibrary(app, force = true) } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
            val songs = localSongs(app)
            val l = ledger()
            _status.value = _status.value.copy(onTablet = songs.size, copied = songs.count { l.mayDelete(it) })
        }
    }

    /** Fills in the counts on the card without copying anything. */
    fun refreshCounts(context: Context) {
        val app = context.applicationContext
        scope.launch {
            val songs = localSongs(app)
            val l = ledger()
            _status.value = _status.value.copy(onTablet = songs.size, copied = songs.count { l.mayDelete(it) })
        }
    }
}
