@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package app.camdeck.music

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import app.camdeck.util.NetBudget
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import java.io.IOException
import java.io.RandomAccessFile
import java.util.EnumSet
import kotlin.math.min

/**
 * Plays a file from a network share. Addresses look like smb://<share id>/<folder>/<file>; the
 * share id points to a saved [NetShare], so no login details ever appear in an address. Files are
 * opened read-only and other programs can keep using them.
 *
 * Network use:
 *  - a track already saved by [MusicCache] is read from the tablet, with no network at all;
 *  - otherwise it is read from the share in 128 KB pieces (before, every small read of the
 *    player was its own request to the server, thousands per track), and a track that streams from
 *    the start is saved as it arrives, so the next play is local;
 *  - the pieces are paced by [NetBudget.playback]: always faster than the music needs, but never a
 *    full-speed burst that would crowd out the camera video on the same Wi-Fi.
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
        if (saved != null) {
            val raf = RandomAccessFile(saved, "r")
            size = raf.length()
            if (position > size) {
                raf.close()
                throw IOException("Read position is past the end of the file")
            }
            raf.seek(position)
            local = raf
        } else {
            try {
                val (f, s) = openRemote(dataSpec.uri)
                file = f
                size = s
                if (position > size) throw IOException("Read position is past the end of the file")
            } catch (e: IOException) {
                NetShares.invalidate(id)
                throw e
            } catch (e: Exception) {
                NetShares.invalidate(id)
                throw IOException(e.message ?: "Network share error", e)
            }
            // Only a read that starts at the beginning and runs to the end becomes a saved copy.
            if (position == 0L && dataSpec.length == C.LENGTH_UNSET.toLong()) {
                writer = try { MusicCache.beginWrite(dataSpec.uri, size) } catch (_: Exception) { null }
            }
        }
        remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) min(dataSpec.length, size - position) else size - position
        opened = true
        transferStarted(dataSpec)
        return remaining
    }

    /** Fills the read-ahead window from the share, starting at [pos]. */
    private fun fill(pos: Long) {
        val f = file ?: throw IOException("File isn't open")
        val want = min(CHUNK.toLong(), size - pos).toInt()
        NetBudget.playback.acquireBlocking(want)
        var got = 0
        try {
            while (got < want) {
                val n = f.read(buf, pos + got, got, want - got)
                if (n <= 0) break
                got += n
            }
        } catch (e: Exception) {
            uri?.authority?.let { NetShares.invalidate(it) }
            writer?.abort()
            writer = null
            throw IOException("Lost the connection to the network share", e)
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

        /** Opens a network-share file read-only. Returns the open file and its size. Never on the main thread. */
        fun openRemote(uri: Uri): Pair<com.hierynomus.smbj.share.File, Long> {
            val id = uri.authority ?: throw IOException("Bad network address")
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
