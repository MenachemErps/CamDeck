package app.camdeck.music

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import app.camdeck.data.ExtraPrefs
import app.camdeck.util.EventLog
import app.camdeck.util.NetBudget
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.share.DiskShare
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.EnumSet
import java.util.concurrent.atomic.AtomicInteger

/**
 * Network music saved on the tablet, so a track is pulled from the share once instead of every
 * time it plays (repeat, a favourite folder, restarts).
 *
 *  - While a track streams from the start, what arrives is also written to a file; when the
 *    whole track has arrived it becomes a cached copy and every later play reads the file.
 *  - The next network track in the queue is downloaded ahead while the current one plays, so a
 *    short Wi-Fi drop doesn't stop the music. It waits until the cameras are settled and then
 *    runs at the shared background pace ([NetBudget.bulk]), slowing to a trickle whenever a
 *    camera starts or freezes. Before, it pulled the whole file at full Wi-Fi speed, which could
 *    make the live video stutter for several seconds at every track change.
 *  - Album art for network tracks, the way music players find it: a picture in the album's folder
 *    (cover / folder / front / album art by name first, otherwise the largest picture there) is the
 *    whole folder's cover; a folder without one uses each song's own picture, read from the share
 *    without downloading the whole song ([NetTags.embeddedPicture]). Before, the picture inside the
 *    first song looked up was saved as the whole folder's cover, so in a folder of singles by
 *    different artists every song showed that one song's cover.
 *  - Oldest-played copies are removed above the size set in Settings → Music (1 GB by default,
 *    never more than a quarter of the space the cache could have, see [CacheLimit]). 0 turns the cache off.
 *  - A song replaced on the share is noticed (review MC-1): each copy keeps the size and last-changed time the file had when it
 *    was saved ([CacheStamp], a small "<key>.meta" file). After a saved copy plays, the share is asked once (at most every 6 hours
 *    per song, after the cameras settle) for the file's size and time; when they changed, the copy is deleted and the next play
 *    fetches the new file. Playback itself never waits for this check.
 *
 * Stability:
 *  - A half-downloaded track (".part") left behind when the app was closed or crashed mid-download is deleted at the next start.
 *    Before, these were skipped by the size trim and by Clear, so they used storage for good.
 *  - A download still under way doesn't count towards the trim: before, a big ".part" (which can't be removed while it is written)
 *    made the trim remove extra finished songs to make up for it.
 *  - Each cover save writes its own temporary file. Before, the player and a finished download could save the same song's cover
 *    at the same moment into one temporary file and leave a broken picture.
 *  - A folder the share refuses (missing, no rights) only stops the cover lookup for that song. Before, any failure stopped every
 *    cover lookup for 5 minutes; that pause is now kept for real network failures.
 *
 * Everything here is read-only towards the share; files are only written in the app's own
 * cache folder.
 */
object MusicCache {
    private var appContext: Context? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writing = HashSet<String>()
    private var prefetchJob: Job? = null
    private val artLookups = HashSet<String>()
    /** At most two cover lookups at once; after a network failure, none for 5 minutes. */
    private val artGate = Semaphore(2)
    @Volatile private var artFailAt = 0L
    private val tmpIds = AtomicInteger()
    /** When each saved song was last checked against the share (MC-1). In memory only; at most one check at a time. */
    private val lastVerified = HashMap<String, Long>()
    private val verifyGate = Semaphore(1)

    /** "This folder has no picture of its own" (each song's own cover is used). */
    private const val NO_PICTURE = ".nopic3"
    /** "This song has no cover" (no folder picture and none inside the song). */
    private const val NO_ART = ".noart3"
    private const val RECHECK_MS = 3 * 86_400_000L

    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        // Once, after the update that reads network tags: forget the saved list of network songs (it was made without tags), so
        // the shares are listed again and their tags read.
        try {
            val marker = File(app.filesDir, "music_net_tags.v1")
            if (!marker.exists()) {
                File(app.filesDir, "music_network_index.json").delete()
                marker.writeText("")
            }
        } catch (_: Exception) {
        }
        // Leftovers of downloads and cover saves cut off by a crash or a restart, cleaned before any writer can start: writers
        // need the folder this run creates, and the first play is seconds away, while this takes milliseconds. A part file of a
        // writer that did start anyway is simply lost (that copy is not saved); playback is not affected.
        val now = System.currentTimeMillis()
        scope.launch {
            try {
                root()?.listFiles()?.filter { it.name.endsWith(".part") && it.lastModified() < now }?.forEach { it.delete() }
                artDir()?.listFiles()?.filter { it.name.endsWith(".tmp") && it.lastModified() < now }?.forEach { it.delete() }
                // A stamp whose copy is gone (trimmed by an older version) is removed too.
                root()?.listFiles()?.filter { it.name.endsWith(META) && !File(it.parentFile, it.name.removeSuffix(META)).exists() }?.forEach { it.delete() }
                // Once, after the update that stopped using one song's picture as the whole folder's cover: the folder covers saved
                // before (and the old "no cover" answers) are forgotten, so each folder is looked up again the new way.
                val artMarker = File(app.filesDir, "music_art.v3")
                if (!artMarker.exists()) {
                    artDir()?.listFiles()?.filter { it.name.startsWith("f") }?.forEach { it.delete() }
                    artMarker.writeText("")
                }
            } catch (_: Exception) {
            }
        }
    }

    /** The app, for the other music helpers ([NetTags]); null before [init]. */
    val context: Context? get() = appContext

    private const val META = ".meta"

    private fun root(): File? = appContext?.let { File(it.cacheDir, "music").apply { mkdirs() } }
    private fun artDir(): File? = appContext?.let { File(it.cacheDir, "music_art").apply { mkdirs() } }

    private fun limitBytes(): Long {
        val mb = try { ExtraPrefs.current.musicCacheMb } catch (_: Exception) { 1024 }
        if (mb <= 0) return 0
        val free = root()?.usableSpace ?: 0L
        return CacheLimit.bytes(mb * 1024L * 1024L, free, currentSize())
    }

    val enabled: Boolean get() = appContext != null && limitBytes() > 0

    fun keyOf(uri: Uri): String {
        val d = MessageDigest.getInstance("SHA-1").digest(uri.toString().toByteArray(Charsets.UTF_8))
        return d.joinToString("") { "%02x".format(it) }.take(32)
    }

    /** The folder part of a network address (for folder art). */
    fun folderKeyOf(uri: Uri): String = keyOf(uri.buildUpon().path(uri.pathSegments.dropLast(1).joinToString("/")).build())

    /** The complete cached copy of [uri], or null. */
    fun cached(uri: Uri): File? {
        val r = root() ?: return null
        val f = File(r, keyOf(uri))
        if (!f.exists() || f.length() == 0L) return null
        f.setLastModified(System.currentTimeMillis())
        return f
    }

    /** Finished copies and their stamps; a download still under way (".part") isn't counted. */
    fun currentSize(): Long = root()?.listFiles()?.filter { !it.name.endsWith(".part") }?.sumOf { it.length() } ?: 0L

    fun clear() {
        prefetchJob?.cancel()
        root()?.listFiles()?.forEach { f -> if (!f.name.endsWith(".part")) f.delete() }
        artDir()?.listFiles()?.forEach { it.delete() }
        synchronized(lastVerified) { lastVerified.clear() }
        EventLog.log("Music", "Network music cache cleared")
    }

    /** Removes the oldest-played copies (and their stamps) until the cache fits its limit. Downloads under way aren't counted. */
    fun trim() {
        val r = root() ?: return
        val limit = limitBytes()
        val all = r.listFiles() ?: return
        val done = all.filter { !it.name.endsWith(".part") }
        val files = done.filter { !it.name.endsWith(META) }.sortedBy { it.lastModified() }
        var total = done.sumOf { it.length() }
        for (f in files) {
            if (total <= limit) break
            val meta = File(r, f.name + META)
            total -= f.length() + (if (meta.exists()) meta.length() else 0L)
            f.delete()
            meta.delete()
        }
    }

    // ------------------------------------------------------------ is the saved copy still the file on the share? (MC-1)

    private fun readStamp(key: String): CacheStamp.Stamp? =
        try { root()?.let { File(it, key + META) }?.takeIf { it.exists() }?.readText()?.let { CacheStamp.parse(it) } } catch (_: Exception) { null }

    private fun writeStamp(key: String, s: CacheStamp.Stamp) {
        try { root()?.let { File(it, key + META).writeText(CacheStamp.format(s)) } } catch (_: Exception) {}
    }

    /**
     * A saved copy of [uri] ([cachedLength] bytes) has just started playing from the tablet. Later, in the background, the share is
     * asked whether the file changed; a changed file's copy is deleted so the next play fetches it. At most every 6 hours per song,
     * one check at a time, after the cameras settle. A share that can't be reached changes nothing. Never throws.
     */
    fun verifyLater(uri: Uri, cachedLength: Long) {
        val key = keyOf(uri)
        val now = System.currentTimeMillis()
        synchronized(lastVerified) {
            if (!CacheStamp.due(lastVerified[key], now)) return
            lastVerified[key] = now
            if (lastVerified.size > 2000) lastVerified.clear()
        }
        scope.launch {
            try {
                verifyGate.withPermit {
                    delay(20_000)
                    NetBudget.awaitQuiet(120_000)
                    val remote = SmbDataSource.remoteStamp(uri)
                    val saved = readStamp(key)
                    if (CacheStamp.stale(saved, cachedLength, remote)) {
                        root()?.let { r ->
                            File(r, key).delete()
                            File(r, key + META).delete()
                        }
                        artFile("t$key")?.delete()
                        artDir()?.let { File(it, "t$key$NO_ART").delete() }
                        EventLog.log("Music", "A song changed on the network share; it will be fetched again next time")
                    } else if (saved == null) {
                        writeStamp(key, remote)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The share is off, the file is gone, or the network dropped: keep the copy, try again in 6 hours.
            }
        }
    }

    // ------------------------------------------------------------ writing while streaming

    /** Writes a track that is streaming from the start; only one writer per track at a time. */
    class Writer internal constructor(
        private val key: String,
        private val part: File,
        private val finalFile: File,
        val size: Long,
        private val modified: Long,
    ) {
        private val out = RandomAccessFile(part, "rw")
        var written = 0L
            private set
        private var dead = false

        /** Only data that continues exactly where the file ends is kept; a jump (seek) stops the copy. */
        fun append(pos: Long, data: ByteArray, len: Int) {
            if (dead) return
            if (pos != written) {
                abort()
                return
            }
            try {
                out.write(data, 0, len)
                written += len
            } catch (_: IOException) {
                abort()
            }
        }

        fun close() {
            if (dead) return
            dead = true
            try { out.close() } catch (_: Exception) {}
            if (written == size && size > 0 && part.renameTo(finalFile)) {
                MusicCache.writeStamp(key, CacheStamp.Stamp(size, modified))
                MusicCache.done(key, finalFile)
            } else {
                part.delete()
            }
            MusicCache.release(key)
        }

        fun abort() {
            if (dead) return
            dead = true
            try { out.close() } catch (_: Exception) {}
            part.delete()
            MusicCache.release(key)
        }
    }

    private fun release(key: String) {
        synchronized(writing) { writing.remove(key) }
    }

    /** [modified] = when the file was last changed on the share (-1 when unknown), kept with the copy (MC-1). */
    fun beginWrite(uri: Uri, size: Long, modified: Long = -1L): Writer? {
        if (!enabled || size <= 0 || size > 1_500L * 1024 * 1024) return null
        val r = root() ?: return null
        val key = keyOf(uri)
        synchronized(writing) { if (!writing.add(key)) return null }
        return try {
            Writer(key, File(r, "$key.part"), File(r, key), size, modified)
        } catch (_: Exception) {
            release(key)
            null
        }
    }

    /** A track has been saved completely: take its album art out of the file, then keep the cache in size. */
    private fun done(key: String, f: File) {
        synchronized(lastVerified) { lastVerified[key] = System.currentTimeMillis() }
        scope.launch {
            try {
                if (artFile("t$key")?.exists() != true) {
                    val mmr = MediaMetadataRetriever()
                    try {
                        mmr.setDataSource(f.path)
                        mmr.embeddedPicture?.let { saveArt("t$key", it) }
                    } finally {
                        try { mmr.release() } catch (_: Exception) {}
                    }
                }
            } catch (_: Exception) {
            }
            trim()
        }
    }

    // ------------------------------------------------------------ download ahead

    /**
     * Downloads [t] completely in the background, unless it is cached already. Starts after
     * [delayMs] (so the track that just started has filled its own buffer first) and once the
     * cameras are settled, then runs at the shared background pace. Null only stops a download ahead that is waiting or running.
     */
    fun prefetch(t: MusicPlayer.Track?, delayMs: Long = 30_000) {
        prefetchJob?.cancel()
        if (t == null || !t.isNetwork || !enabled) return
        prefetchJob = scope.launch {
            delay(delayMs)
            NetBudget.awaitQuiet(120_000)
            val uri = t.uri
            if (cached(uri) != null) return@launch
            val opened = try { SmbDataSource.openRemote(uri) } catch (e: Exception) { return@launch }
            val (file, size) = opened
            val w = beginWrite(uri, size, SmbDataSource.mtimeOf(file))
            if (w == null) {
                try { file.close() } catch (_: Exception) {}
                return@launch
            }
            val buf = ByteArray(NetBudget.CHUNK)
            try {
                var pos = 0L
                while (pos < size) {
                    ensureActive()
                    val want = minOf(buf.size.toLong(), size - pos).toInt()
                    NetBudget.bulk.acquire(want)
                    val n = file.read(buf, pos, 0, want)
                    if (n <= 0) break
                    w.append(pos, buf, n)
                    pos += n
                }
                w.close()
                if (pos == size) EventLog.log("Music", "Saved the next track ahead: \u201C${t.title}\u201D")
            } catch (e: CancellationException) {
                w.abort()
                throw e
            } catch (_: Exception) {
                w.abort()
            } finally {
                try { file.close() } catch (_: Exception) {}
            }
        }
    }

    // ------------------------------------------------------------ album art for network tracks

    private fun artFile(name: String): File? = artDir()?.let { File(it, "$name.jpg") }

    /** Saves a picture (any format Android can read), scaled down to 640 px, as JPEG. */
    fun saveArt(name: String, bytes: ByteArray): Boolean {
        val f = artFile(name) ?: return false
        var tmp: File? = null
        return try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            if (o.outWidth <= 0) return false
            var s = 1
            while (o.outWidth / (s * 2) >= 640 && o.outHeight / (s * 2) >= 640) s *= 2
            val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s }) ?: return false
            val t = File(f.parentFile, f.name + "." + tmpIds.incrementAndGet() + ".tmp")
            tmp = t
            val ok = FileOutputStream(t).use { b.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            if (ok && t.length() > 0 && t.renameTo(f)) {
                tmp = null
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        } catch (_: OutOfMemoryError) {
            // MC-2: a cover too big for the memory left is skipped instead of closing the app.
            false
        } finally {
            try { tmp?.delete() } catch (_: Exception) {}
        }
    }

    private fun loadArt(name: String, px: Int): Bitmap? {
        val f = artFile(name) ?: return null
        if (!f.exists()) return null
        return try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, o)
            var s = 1
            while (o.outWidth / (s * 2) >= px && o.outHeight / (s * 2) >= px) s *= 2
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
        } catch (_: OutOfMemoryError) {
            // MC-2: no cover this time rather than a crash.
            null
        }
    }

    /** Art saved for this track or its folder; null when there is none (yet). No network. */
    fun savedArt(t: MusicPlayer.Track, px: Int): Bitmap? =
        loadArt("t" + keyOf(t.uri), px) ?: loadArt("f" + folderKeyOf(t.uri), px)

    /** The player read a picture from the track while playing it. Returns true when it was new. */
    fun artFromPlayer(t: MusicPlayer.Track, bytes: ByteArray): Boolean {
        val name = "t" + keyOf(t.uri)
        if (artFile(name)?.exists() == true) return false
        return saveArt(name, bytes)
    }

    private val COVER = Regex("^(cover|folder|front|album|albumart)[^.]*\\.(jpe?g|png|webp)$", RegexOption.IGNORE_CASE)
    private val PICTURE = Regex("^[^.].*\\.(jpe?g|png|webp)$", RegexOption.IGNORE_CASE)
    private val ORDER = listOf("cover", "folder", "front", "albumart", "album")

    /** A marker written less than [RECHECK_MS] ago. */
    private fun recent(f: File): Boolean = f.exists() && System.currentTimeMillis() - f.lastModified() < RECHECK_MS

    /**
     * Looks once for the song's cover: a picture next to it on the share (cover.jpg, folder.jpg …, or the largest picture there),
     * which then counts for the whole folder; when the folder has none, the picture inside the song itself, which counts for that
     * song only. Found or not, the answer is remembered (a missing one is checked again after 3 days), so scrolling a long list
     * lists each folder once and reads each song at most once. Returns true when new art was saved.
     */
    suspend fun lookUpFolderArt(t: MusicPlayer.Track): Boolean = withContext(Dispatchers.IO) {
        val uri = t.uri
        val fk = "f" + folderKeyOf(uri)
        val tk = "t" + keyOf(uri)
        if (artFile(fk)?.exists() == true || artFile(tk)?.exists() == true) return@withContext false
        val dir = artDir() ?: return@withContext false
        val folderNoPicture = File(dir, fk + NO_PICTURE)
        val trackNone = File(dir, tk + NO_ART)
        if (recent(trackNone)) return@withContext false
        if (System.currentTimeMillis() - artFailAt < 5 * 60_000L) return@withContext false
        synchronized(artLookups) { if (!artLookups.add(tk)) return@withContext false }
        try {
            artGate.withPermit { artFromShare(uri, fk, tk, folderNoPicture, trackNone) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A folder or file the share refuses only ends this song's lookup; a network failure pauses all lookups for a while.
            if (SmbDataSource.isFileProblem(e)) {
                noCover(trackNone)
            } else {
                artFailAt = System.currentTimeMillis()
            }
            false
        } finally {
            synchronized(artLookups) { artLookups.remove(tk) }
        }
    }

    private fun noCover(marker: File) {
        try {
            marker.writeText("")
            marker.setLastModified(System.currentTimeMillis())
        } catch (_: Exception) {
        }
    }

    private fun artFromShare(uri: Uri, fk: String, tk: String, folderNoPicture: File, trackNone: File): Boolean {
        val id = uri.authority ?: return false
        val disk = NetShares.disk(id)
        if (!recent(folderNoPicture)) {
            // Another song of this folder may have found the folder's cover meanwhile.
            if (artFile(fk)?.exists() == true) return true
            val dir = uri.pathSegments.dropLast(1).joinToString("\\")
            val pictures = disk.list(dir).filter { PICTURE.matches(it.fileName) && it.endOfFile in 1..(8L * 1024 * 1024) }
            // A cover by its usual name first; otherwise any picture in the folder (the largest: usually the front cover).
            val pick = pictures.filter { COVER.matches(it.fileName) }
                .minByOrNull { f -> ORDER.indexOfFirst { f.fileName.lowercase().startsWith(it) }.let { if (it < 0) 99 else it } }
                ?: pictures.maxByOrNull { it.endOfFile }
            if (pick != null) {
                val path = if (dir.isEmpty()) pick.fileName else dir + "\\" + pick.fileName
                val bytes = readPicture(disk, path, pick.endOfFile.toInt())
                if (bytes != null && saveArt(fk, bytes)) return true
            }
            // No picture of its own (or none that could be read): every song of this folder uses its own cover.
            noCover(folderNoPicture)
        }
        val track = uri.pathSegments.joinToString("\\")
        val ok = NetTags.embeddedPicture(disk, track)?.let { saveArt(tk, it) } == true
        if (!ok) noCover(trackNone)
        return ok
    }

    /** A picture file of [size] bytes from the share, paced like the other background downloads; null when it came short. */
    private fun readPicture(disk: DiskShare, path: String, size: Int): ByteArray? {
        val f = disk.openFile(
            path, EnumSet.of(AccessMask.GENERIC_READ), EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
            EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ), SMB2CreateDisposition.FILE_OPEN,
            EnumSet.noneOf(SMB2CreateOptions::class.java),
        )
        try {
            val out = ByteArray(size)
            var pos = 0
            while (pos < size) {
                // A cover can be several MB.
                val want = minOf(NetBudget.CHUNK, size - pos)
                NetBudget.bulk.acquireBlocking(want)
                val n = f.read(out, pos.toLong(), pos, want)
                if (n <= 0) break
                pos += n
            }
            return if (pos == size) out else null
        } finally {
            try { f.close() } catch (_: Exception) {}
        }
    }
}
