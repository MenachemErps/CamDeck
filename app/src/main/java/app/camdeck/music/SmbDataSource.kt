@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package app.camdeck.music

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import app.camdeck.util.NetBudget
import com.hierynomus.mserref.NtStatus
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.util.EnumSet
import kotlin.math.min

/**
 * Plays a file from a network share. Addresses look like smb://<share id>/<folder>/<file>; the
 * share id points to a saved [NetShare], so no login details ever appear in an address. Files are
 * opened read-only and other programs can keep using them.
 *
 * Network use:
 *  - a track already saved by [MusicCache] is read from the tablet, with no network at all (afterwards, now and then, the
 *    share is asked once whether the file changed: [MusicCache.verifyLater]);
 *  - otherwise it is read from the share in 128 KB pieces (before, every small read of the
 *    player was its own request to the server, thousands per track), and a track that streams from
 *    the start is saved as it arrives, so the next play is local;
 *  - the pieces are paced by [NetBudget.playback]: always faster than the music needs, but never a
 *    full-speed burst that would crowd out the camera video on the same Wi-Fi.
 *
 * Stability:
 *  - The player stops a read by interrupting its loading thread (skip, seek, a new queue). That is not a network
 *    failure, so it no longer drops the share's connection ([NetShares.invalidate]); before, skipping quickly through
 *    network songs threw away the connection each time, and the library and the next song had to log in again.
 *  - A seek past the end of the file is the player's mistake, not the network's: it is refused as "position out of range"
 *    and the share's connection is kept (review SD-1: it used to be treated as a network failure and dropped the connection).
 *  - A saved copy that disappears between the check and the open (the cache was trimmed or cleared) is read from the
 *    share instead of failing the song.
 */
class SmbDataSource : BaseDataSource(true) {
    private var file: com.hierynomus.smbj.share.File? = null
    private var local: RandomAccessFile? = null
    private var uri: Uri? = null
    private var position = 0L
    private var remaining = 0L
    private var size = 0L
    private var opened = false
    private var writer: MusicCache.Writer? = null

    /** Read-ahead window: [bufLen] bytes of the file starting at [bufStart]. */
    private val buf = ByteArray(CHUNK)
    private var bufStart = 0L
    private var bufLen = 0

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val id = dataSpec.uri.authority ?: throw IOException("Bad network address")
        position = dataSpec.position
        bufLen = 0

        val saved = try { MusicCache.cached(dataSpec.uri) } catch (_: Exception) { null }
        val raf = saved?.let { f -> try { RandomAccessFile(f, "r") } catch (_: IOException) { null } }
        if (raf != null) {
            size = raf.length()
            if (position > size) {
                raf.close()
                throw pastEnd()
            }
            raf.seek(position)
            local = raf
            try { MusicCache.verifyLater(dataSpec.uri, size) } catch (_: Exception) {}
        } else {
            val f: com.hierynomus.smbj.share.File
            try {
                val (opened, s) = openRemote(dataSpec.uri)
                f = opened
                size = s
            } catch (e: Exception) {
                throw networkFailure(id, e, "Network share error")
            }
            file = f
            // Checked outside the network try: a position past the end is not a network failure (SD-1).
            if (position > size) {
                try { f.close() } catch (_: Exception) {}
                file = null
                throw pastEnd()
            }
            // Only a read that starts at the beginning and runs to the end becomes a saved copy.
            if (position == 0L && dataSpec.length == C.LENGTH_UNSET.toLong()) {
                writer = try { MusicCache.beginWrite(dataSpec.uri, size, mtimeOf(f)) } catch (_: Exception) { null }
            }
        }
        remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) min(dataSpec.length, size - position) else size - position
        opened = true
        transferStarted(dataSpec)
        return remaining
    }

    private fun pastEnd(): IOException = DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)

    /**
     * Turns a failure into the exception the player expects. A stopped read (the thread was interrupted) becomes an
     * [InterruptedIOException] and keeps the share's connection; anything else drops the connection so the next
     * request logs in again.
     */
    private fun networkFailure(id: String?, e: Exception, what: String): IOException {
        if (wasInterrupted(e)) return InterruptedIOException("Stopped").apply { initCause(e) }
        // A missing or locked file says nothing about the connection; keep it for the next song.
        if (!isFileProblem(e)) id?.let { NetShares.invalidate(it) }
        return e as? IOException ?: IOException(e.message ?: what, e)
    }

    /** Fills the read-ahead window from the share, starting at [pos]. */
    private fun fill(pos: Long) {
        val f = file ?: throw IOException("File isn't open")
        val want = min(CHUNK.toLong(), size - pos).toInt()
        NetBudget.playback.acquireBlocking(want)
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException("Stopped")
        var got = 0
        try {
            while (got < want) {
                val n = f.read(buf, pos + got, got, want - got)
                if (n <= 0) break
                got += n
            }
        } catch (e: Exception) {
            writer?.abort()
            writer = null
            val err = networkFailure(uri?.authority, e, "Lost the connection to the network share")
            throw if (err is InterruptedIOException) err else IOException("Lost the connection to the network share", e)
        }
        bufStart = pos
        bufLen = got
        if (got > 0) writer?.append(pos, buf, got)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val want = min(length.toLong(), remaining).toInt()
        val n: Int
        val raf = local
        if (raf != null) {
            n = raf.read(buffer, offset, want)
            if (n <= 0) return C.RESULT_END_OF_INPUT
        } else {
            if (position < bufStart || position >= bufStart + bufLen) fill(position)
            if (bufLen == 0 || position >= bufStart + bufLen) return C.RESULT_END_OF_INPUT
            n = min(want.toLong(), bufStart + bufLen - position).toInt()
            System.arraycopy(buf, (position - bufStart).toInt(), buffer, offset, n)
        }
        position += n
        remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        try { writer?.close() } catch (_: Exception) {}
        writer = null
        try { file?.close() } catch (_: Exception) {}
        file = null
        try { local?.close() } catch (_: Exception) {}
        local = null
        bufLen = 0
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    companion object {
        private const val CHUNK = 128 * 1024

        /** True when [e] (or anything it wraps) says the reading thread was interrupted, rather than the network failing. */
        fun wasInterrupted(e: Throwable): Boolean {
            if (Thread.currentThread().isInterrupted) return true
            var t: Throwable? = e
            var depth = 0
            while (t != null && depth < 8) {
                if (t is InterruptedException || t is InterruptedIOException) return true
                t = t.cause
                depth++
            }
            return false
        }

        /** When the open file was last changed on the share, or -1 when the server doesn't say. Never throws. */
        fun mtimeOf(f: com.hierynomus.smbj.share.File): Long =
            try { f.fileInformation.basicInformation.lastWriteTime.toEpochMillis() } catch (_: Exception) { -1L }

        /** The size and last-changed time of the file at [uri] on the share. Throws when it can't be opened. Never on the main thread. */
        fun remoteStamp(uri: Uri): CacheStamp.Stamp {
            val (f, s) = openRemote(uri)
            try {
                return CacheStamp.Stamp(s, mtimeOf(f))
            } finally {
                try { f.close() } catch (_: Exception) {}
            }
        }

        /**
         * Opens a network-share file read-only. Returns the open file and its size. Never on the main thread.
         *
         * A connection that still looks open can be dead: servers log idle sessions off (Windows after about 15 minutes),
         * and a Wi-Fi change leaves the old socket behind. Before, the first song after a quiet spell then failed and was
         * skipped. Now a failed open drops that connection and tries once more with a fresh login.
         */
        fun openRemote(uri: Uri): Pair<com.hierynomus.smbj.share.File, Long> {
            val id = uri.authority ?: throw IOException("Bad network address")
            return try {
                openOnce(uri, id)
            } catch (e: Exception) {
                if (wasInterrupted(e) || isFileProblem(e)) throw e
                NetShares.invalidate(id)
                openOnce(uri, id)
            }
        }

        private val FILE_PROBLEMS = setOf(
            NtStatus.STATUS_OBJECT_NAME_NOT_FOUND,
            NtStatus.STATUS_OBJECT_PATH_NOT_FOUND,
            NtStatus.STATUS_ACCESS_DENIED,
            NtStatus.STATUS_SHARING_VIOLATION,
            NtStatus.STATUS_DELETE_PENDING,
        )

        /** True when the server answered about this one file (missing, locked, no rights) - the connection itself is fine. */
        fun isFileProblem(e: Throwable): Boolean {
            var c: Throwable? = e
            var depth = 0
            while (c != null && depth < 6) {
                if (c is SMBApiException && c.status in FILE_PROBLEMS) return true
                c = c.cause
                depth++
            }
            return false
        }

        private fun openOnce(uri: Uri, id: String): Pair<com.hierynomus.smbj.share.File, Long> {
            val path = uri.pathSegments.joinToString("\\")
            val disk = NetShares.disk(id)
            val f = disk.openFile(
                path,
                EnumSet.of(AccessMask.GENERIC_READ),
                EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ),
                SMB2CreateDisposition.FILE_OPEN,
                EnumSet.noneOf(SMB2CreateOptions::class.java),
            )
            return try {
                f to f.fileInformation.standardInformation.endOfFile
            } catch (e: Exception) {
                try { f.close() } catch (_: Exception) {}
                throw e
            }
        }
    }
}

/** Music player data source: network-share addresses go to [SmbDataSource], everything else to Media3's default. */
class MusicDataSourceFactory(context: Context) : DataSource.Factory {
    private val defaults = DefaultDataSource.Factory(context.applicationContext)
    override fun createDataSource(): DataSource = RoutingDataSource(defaults.createDataSource())
}

private class RoutingDataSource(private val local: DataSource) : DataSource {
    private val smb = SmbDataSource()
    private var active: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        local.addTransferListener(transferListener)
        smb.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val ds = if (dataSpec.uri.scheme.equals("smb", ignoreCase = true)) smb else local
        active = ds
        return ds.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        (active ?: throw IOException("Not open")).read(buffer, offset, length)

    override fun getUri(): Uri? = active?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders ?: emptyMap()

    override fun close() {
        try { active?.close() } finally { active = null }
    }
}
