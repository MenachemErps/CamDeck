package app.camdeck.music

import android.content.Context
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.EnumSet
import java.util.concurrent.ConcurrentHashMap

/**
 * A file on a network share that Android's MediaMetadataRetriever can read at any position. Reads are paced like the other
 * background downloads ([NetBudget.bulk]). [limit] caps the bytes read in total for one file (not the position), so a tag at the
 * end of a file (M4A) can still be reached, while a damaged file can never pull the whole song.
 *
 * Android's reader only reports "couldn't read the file", so what went wrong is kept here: [readError] (the share failed while
 * reading) and [limitHit] (the cap was reached), so the caller can tell a flaky network or a very big tag from a file that has no tags.
 */
internal class SmbMediaSource(
    private val f: com.hierynomus.smbj.share.File,
    private val length: Long,
    private val limit: Long,
) : MediaDataSource() {
    private var used = 0L

    @Volatile var readError: Exception? = null
        private set
    @Volatile var limitHit = false
        private set

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= length) return -1
        if (size <= 0) return 0
        if (used >= limit) {
            limitHit = true
            throw IOException("read limit reached")
        }
        val want = minOf(size.toLong(), length - position, NetBudget.CHUNK.toLong()).toInt()
        NetBudget.bulk.acquireBlocking(want)
        // Android's native reader expects an IOException; anything else from the SMB library is passed on as one.
        val n = try {
            f.read(buffer, position, offset, want)
        } catch (e: IOException) {
            readError = e
            throw e
        } catch (e: Exception) {
            readError = e
            throw IOException(e.message ?: "network read failed", e)
        }
        if (n <= 0) return -1
        used += n
        return n
    }

    override fun getSize(): Long = length

    override fun close() {}
}

/**
 * Tags of the music on the network shares, the way music players build their library: title, artist, album, album artist,
 * track and disc number and length come from the files themselves. Before, a network song's artist was the share's name,
 * its album the folder name, its title the file name, and it had no length or track number.
 *
 *  - A share scan ([NetShares.scanAll]) uses the tags already read. Files that are new or changed (by size and date) are read
 *    afterwards in the background, one at a time, at the shared background pace, waiting while the cameras settle.
 *  - Every [ROUND] files (and at the end) the songs just read are shown with their tags ([MusicPlayer.applyNetworkTags]). That
 *    happens on the tablet: the shares aren't listed again. Before, each round scanned every share again over the network, so the
 *    first reading of a big library listed every folder of every share dozens of times, next to the live cameras.
 *  - What was read is kept on the tablet ([FILE]), so each file is read once. A file without readable tags is remembered as
 *    having none (it shows by its file name, as before) until it changes.
 *  - [embeddedPicture]: the cover inside a file, used by [MusicCache] when the album folder has no picture.
 *
 * Stability:
 *  - A file the server won't open (no permission, locked, deleted since the scan) is remembered as having no tags and the
 *    reading goes on. Before, it stopped all reading and dropped the list; files come in the same order every scan, so one such
 *    file meant no song after it ever got its tags.
 *  - A read that fails on the network part-way through a file is a network failure, not "no tags": the connection is renewed and
 *    the file read again, and if it still fails the reading stops for this round (the next scan queues it again). Before, such a
 *    file was remembered as having no tags for good (until it changed), so it showed by its file name.
 *  - A file whose tags are bigger than the usual cap (a large cover inside an MP3) is read once more with a higher cap before
 *    it counts as having none.
 *  - A connection that went stale is renewed once before the reading stops for this round.
 *  - Songs queued just as the reader was finishing are no longer left waiting for the next scan.
 *  - An unexpected error in the background reader (for example while the library reloads) is written to Settings \u2192
 *    Diagnostics instead of closing the app, and the next scan starts a new reader.
 */
object NetTags {
    data class Tags(
        val title: String = "",
        val artist: String = "",
        val album: String = "",
        val albumArtist: String = "",
        /** Disc times 1000 plus track, like Android's media library (0 = unknown). */
        val trackNo: Int = 0,
        val durationMs: Long = 0L,
    ) {
        val hasAny: Boolean get() = title.isNotBlank() || album.isNotBlank() || artist.isNotBlank()
    }

    private class Entry(val size: Long, val modified: Long, val tags: Tags)

    /** A file to read: its smb:// address, share id and path on the share, and its size and date. */
    class Pending(val remote: String, val shareId: String, val path: String, val size: Long, val modified: Long)

    private const val FILE = "music_net_tags.json"
    private const val ROUND = 400
    private const val MAX_ENTRIES = 40_000
    private const val TAG_LIMIT = 6L * 1024 * 1024
    private const val PICTURE_LIMIT = 24L * 1024 * 1024

    private val cache = ConcurrentHashMap<String, Entry>()
    @Volatile private var loaded = false
    private val errors = CoroutineExceptionHandler { _, e ->
        EventLog.log("Music", "Tag reader error: ${e.javaClass.simpleName}: ${e.message}")
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + errors)
    private val pending = LinkedHashMap<String, Pending>()
    /** The running reader; only read or changed while holding [pending]. */
    private var job: Job? = null
    private val saveLock = Any()

    /** The tags of [remote] when they were read from this version of the file (same size and date), else null. */
    fun lookup(remote: String, size: Long, modified: Long): Tags? =
        cache[remote]?.takeIf { it.size == size && it.modified == modified }?.tags

    /** The tags last read for [remote], whatever version of the file they came from. For songs whose tags were just read. */
    internal fun latest(remote: String): Tags? = cache[remote]?.tags

    private fun file(ctx: Context) = File(ctx.filesDir, FILE)

    /** Loads what was read before. Call off the main thread. */
    fun load(ctx: Context?) {
        if (loaded || ctx == null) return
        synchronized(this) {
            if (loaded) return
            loaded = true
            try {
                val f = file(ctx)
                if (!f.exists()) return
                val e = JSONObject(f.readText()).optJSONObject("e") ?: return
                val keys = e.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val a = e.optJSONArray(k) ?: continue
                    cache[k] = Entry(
                        a.optLong(0), a.optLong(1),
                        Tags(a.optString(2), a.optString(3), a.optString(4), a.optString(5), a.optInt(6), a.optLong(7)),
                    )
                }
            } catch (_: Exception) {
            }
        }
    }

    /** Writes what is known. Locked: a finishing reader and a new one may both save, and they share the temporary file. */
    private fun save(ctx: Context) = synchronized(saveLock) {
        try {
            val e = JSONObject()
            cache.entries.take(MAX_ENTRIES).forEach { (k, x) ->
                val t = x.tags
                e.put(
                    k,
                    JSONArray().put(x.size).put(x.modified).put(t.title).put(t.artist).put(t.album).put(t.albumArtist)
                        .put(t.trackNo).put(t.durationMs),
                )
            }
            val f = file(ctx)
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(JSONObject().put("v", 1).put("e", e).toString())
            if (!tmp.renameTo(f)) tmp.delete()
        } catch (_: Exception) {
        }
    }

    /** Files found by a scan whose tags aren't known: read them in the background. */
    fun queue(ctx: Context?, list: List<Pending>) {
        if (ctx == null || list.isEmpty()) return
        val app = ctx.applicationContext
        synchronized(pending) {
            list.forEach { pending[it.remote] = it }
            if (job?.isActive == true) return
            job = scope.launch { drain(app) }
        }
        EventLog.log("Music", "Reading the tags of ${list.size} network songs in the background")
    }

    /**
     * The next file to read, or null when there is none. Returning null also marks the reader as finished, in the same lock
     * [queue] uses, so songs queued from now on start a new reader instead of waiting for one that is about to stop.
     */
    private fun next(): Pending? = synchronized(pending) {
        val it = pending.entries.iterator()
        if (!it.hasNext()) {
            job = null
            null
        } else {
            val p = it.next().value
            it.remove()
            p
        }
    }

    /** Gives up on this round: forgets the queue (the next scan queues it again) and lets [queue] start a new reader. */
    private fun stopRound() = synchronized(pending) {
        pending.clear()
        job = null
    }

    private suspend fun drain(ctx: Context) {
        var total = 0
        var withTags = 0
        val readNow = LinkedHashSet<String>()
        while (true) {
            val p = next() ?: break
            if (readNow.size % 25 == 0) NetBudget.awaitQuiet()
            val t = try {
                readOne(p)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (t == null) {
                // The share didn't answer even on a fresh connection: stop for now (the next scan queues the rest again).
                stopRound()
                break
            }
            cache[p.remote] = Entry(p.size, p.modified, t)
            readNow += p.remote
            total++
            if (t.hasAny) withTags++
            if (readNow.size >= ROUND) {
                save(ctx)
                show(ctx, readNow.toSet())
                readNow.clear()
            }
        }
        if (total == 0) return
        save(ctx)
        EventLog.log("Music", "Read the tags of $total network songs ($withTags had tags)")
        if (readNow.isNotEmpty()) show(ctx, readNow.toSet())
    }

    /**
     * The tags of one queued file. A file the server refuses (missing, locked, no rights) gives empty tags, so it is skipped
     * until it changes. Any other failure renews the connection and tries once more; a second failure is thrown.
     */
    private fun readOne(p: Pending): Tags = try {
        readTags(NetShares.disk(p.shareId), p.path)
    } catch (e: Exception) {
        when {
            SmbDataSource.isFileProblem(e) -> Tags()
            SmbDataSource.wasInterrupted(e) -> throw e
            else -> {
                NetShares.invalidate(p.shareId)
                try {
                    readTags(NetShares.disk(p.shareId), p.path)
                } catch (e2: Exception) {
                    if (SmbDataSource.isFileProblem(e2)) Tags() else throw e2
                }
            }
        }
    }

    /**
     * Shows the new tags of [remotes] in the library, worked out on the tablet ([MusicPlayer.applyNetworkTags]). A failure here only
     * means the new tags show at the next library load; the reading goes on.
     */
    private suspend fun show(ctx: Context, remotes: Set<String>) {
        try {
            withContext(Dispatchers.Main) { MusicPlayer.applyNetworkTags(ctx, remotes) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EventLog.log("Music", "Couldn't show the new tags in the library: ${e.javaClass.simpleName}")
        }
    }

    private fun openRead(disk: DiskShare, path: String): com.hierynomus.smbj.share.File = disk.openFile(
        path, EnumSet.of(AccessMask.GENERIC_READ), EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
        EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ), SMB2CreateDisposition.FILE_OPEN,
        EnumSet.noneOf(SMB2CreateOptions::class.java),
    )

    private val LEADING = Regex("^\\s*(\\d{1,4})")

    /** "3/12" or "03" to 3; nothing to 0. */
    internal fun leadingInt(s: String?): Int = s?.let { LEADING.find(it)?.groupValues?.get(1)?.toIntOrNull() } ?: 0

    /** Disc times 1000 plus track, as Android's media library stores it (0 = unknown). */
    internal fun trackNumber(track: String?, disc: String?): Int {
        val t = leadingInt(track)
        if (t <= 0 || t >= 1000) return 0
        val d = leadingInt(disc)
        return if (d in 1..99) d * 1000 + t else t
    }

    /**
     * The tags of one file. Throws when the share can't be reached or fails while the file is read; a file that can't be read gives
     * empty tags. A file whose tags don't fit the usual cap is read once more with the higher one.
     */
    private fun readTags(disk: DiskShare, path: String): Tags =
        readTagsWith(disk, path, TAG_LIMIT) ?: readTagsWith(disk, path, PICTURE_LIMIT) ?: Tags()

    /** [readTags] with a read cap of [limit] bytes; null when the cap was reached before the tags were read. */
    private fun readTagsWith(disk: DiskShare, path: String, limit: Long): Tags? {
        val f = openRead(disk, path)
        try {
            val length = f.fileInformation.standardInformation.endOfFile
            val src = SmbMediaSource(f, length, limit)
            val mmr = MediaMetadataRetriever()
            try {
                try {
                    mmr.setDataSource(src)
                } catch (_: Exception) {
                    // The share failed part-way: a network problem, not a file without tags.
                    src.readError?.let { throw (it as? IOException) ?: IOException(it.message ?: "network read failed", it) }
                    if (!disk.isConnected) throw IOException("disconnected")
                    return if (src.limitHit) null else Tags()
                }
                fun tag(k: Int): String = (mmr.extractMetadata(k) ?: "").trim()
                return Tags(
                    title = tag(MediaMetadataRetriever.METADATA_KEY_TITLE),
                    artist = tag(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                    album = tag(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                    albumArtist = tag(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST),
                    trackNo = trackNumber(
                        mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER),
                        mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER),
                    ),
                    durationMs = tag(MediaMetadataRetriever.METADATA_KEY_DURATION).toLongOrNull() ?: 0L,
                )
            } finally {
                try { mmr.release() } catch (_: Exception) {}
            }
        } finally {
            try { f.close() } catch (_: Exception) {}
        }
    }

    /** The cover picture stored inside a music file on the share, or null. Call off the main thread. */
    fun embeddedPicture(disk: DiskShare, path: String): ByteArray? = try {
        val f = openRead(disk, path)
        try {
            val length = f.fileInformation.standardInformation.endOfFile
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(SmbMediaSource(f, length, PICTURE_LIMIT))
                mmr.embeddedPicture
            } finally {
                try { mmr.release() } catch (_: Exception) {}
            }
        } finally {
            try { f.close() } catch (_: Exception) {}
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}
