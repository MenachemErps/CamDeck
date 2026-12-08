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
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import java.io.IOException
import java.util.EnumSet
import kotlin.math.min

/**
 * Streams a file from a network share to the music player (it is read in pieces as it plays, not
 * copied to the tablet). Addresses look like smb://<share id>/<folder>/<file>; the share id points
 * to a saved [NetShare], so no login details ever appear in an address. Files are opened read-only
 * and other programs can keep using them.
 */
class SmbDataSource : BaseDataSource(true) {
    private var file: com.hierynomus.smbj.share.File? = null
    private var uri: Uri? = null
    private var position = 0L
    private var remaining = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val id = dataSpec.uri.authority ?: throw IOException("Bad network address")
        val path = dataSpec.uri.pathSegments.joinToString("\\")
        try {
            val disk = NetShares.disk(id)
            val f = disk.openFile(
                path,
                EnumSet.of(AccessMask.GENERIC_READ),
                EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ),
                SMB2CreateDisposition.FILE_OPEN,
                EnumSet.noneOf(SMB2CreateOptions::class.java),
            )
            file = f
            val size = f.fileInformation.standardInformation.endOfFile
            position = dataSpec.position
            if (position > size) throw IOException("Read position is past the end of the file")
            remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else size - position
        } catch (e: IOException) {
            NetShares.invalidate(id)
            throw e
        } catch (e: Exception) {
            NetShares.invalidate(id)
            throw IOException(e.message ?: "Network share error", e)
        }
        opened = true
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val f = file ?: throw IOException("File isn't open")
        val want = min(length.toLong(), remaining).toInt()
        val n = try {
            f.read(buffer, position, offset, want)
        } catch (e: Exception) {
            uri?.authority?.let { NetShares.invalidate(it) }
            throw IOException("Lost the connection to the network share", e)
        }
        if (n <= 0) return C.RESULT_END_OF_INPUT
        position += n
        remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        try { file?.close() } catch (_: Exception) {}
        file = null
        if (opened) {
            opened = false
            transferEnded()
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
