package app.camdeck.rip

import app.camdeck.util.NetBudget
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2Dialect
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.IOException
import java.io.OutputStream
import java.util.EnumSet
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Writes to the rip destination over SMB (smbj, the same library the music player uses to read). Same security choices as the
 * read-only shares: no SMB 1, every message signed, encryption on by default, a login always required.
 *
 * A file is written under a name ending in ".part" (which no music player lists), checked to be exactly the size that was sent,
 * and only then renamed to its real name. A crash or a dropped connection therefore never leaves a half-written track that
 * looks finished. Everything written is paced by [NetBudget.bulk], so the camera video keeps its Wi-Fi.
 *
 * The ".part" file is opened with FILE_READ_ATTRIBUTES as well as write and delete access. The size check after writing asks the
 * server for the file's information on that same handle, and GENERIC_WRITE doesn't include reading attributes: a NAS that enforces
 * this (Dec 14 log) answered STATUS_ACCESS_DENIED to every size check, so every file was uploaded in full and then thrown away.
 *
 * Every [connect] has its own SMB client, so its own connection. Before, all jobs shared one client, and smbj hands back the same
 * connection to the same server: when any job finished (the remove-from-tablet check, Test, the CD ripper) it closed that shared
 * connection and every other job using it failed at once with "DiskShare has already been closed" (Dec 15 log: 456 songs in one
 * second). Closing a [Link] now closes only its own connection.
 *
 * No socket read timeout (Dec 16): smbj reads the connection on a thread of its own, and with a read timeout set, a connection that
 * carried nothing for that long made that thread give up and close the connection. The Zemer copy makes each MP3 before sending it
 * (a minute or two per song), so every long song found its connection closed ("DiskShare has already been closed") and the copy
 * stopped after a few songs. A request that gets no answer still fails after the 20 s request timeout.
 *
 * Because of that, a connection whose other end went away without saying so (the NAS restarted, the Wi-Fi moved to another access
 * point) still looks open; only its requests time out. [connectionLost] therefore counts a timeout as a lost connection too (review
 * pass 9), so the copy connects again instead of failing song after song until it gives up.
 *
 * Test (Dec 17): the test file has a name of its own (a short random one) and nothing is deleted before it is written. It used to delete a
 * file called ".camdeck-write-test" first, which was only ever CamDeck's own leftover, but a delete of something that was already there
 * is not something a test should do. If a test is cut off, its small file stays under its own name and is harmless.
 */
object RipNas {
    class Link(private val client: SMBClient, val conn: Connection, val session: Session, val disk: DiskShare) : Closeable {
        /** False once the connection or the share is closed (by either side). */
        val alive: Boolean
            get() = try { disk.isConnected && conn.isConnected } catch (_: Exception) { false }

        override fun close() {
            try { disk.close() } catch (_: Exception) {}
            try { session.close() } catch (_: Exception) {}
            try { conn.close() } catch (_: Exception) {}
            try { client.close() } catch (_: Exception) {}
        }
    }

    private fun config(encrypt: Boolean): SmbConfig {
        val dialects = if (encrypt) arrayOf(SMB2Dialect.SMB_3_1_1, SMB2Dialect.SMB_3_0_2, SMB2Dialect.SMB_3_0)
        else arrayOf(SMB2Dialect.SMB_3_1_1, SMB2Dialect.SMB_3_0_2, SMB2Dialect.SMB_3_0, SMB2Dialect.SMB_2_1, SMB2Dialect.SMB_2_0_2)
        return SmbConfig.builder()
            .withDialects(*dialects)
            .withSigningRequired(true)
            .withEncryptData(encrypt)
            .withTimeout(20, TimeUnit.SECONDS)
            // 0 = no read timeout on the socket: a quiet connection stays open (see the class note).
            .withSoTimeout(0, TimeUnit.SECONDS)
            .build()
    }

    private val encConfig by lazy { config(true) }
    private val plainConfig by lazy { config(false) }

    /** A connection of its own (see the class note). Never call on the main thread. */
    fun connect(d: RipDest, pw: CharArray): Link {
        if (!d.ready) throw IOException("Fill in the server, the share and the username first.")
        val client = SMBClient(if (d.encrypt) encConfig else plainConfig)
        var conn: Connection? = null
        try {
            val c = client.connect(d.host)
            conn = c
            val session = c.authenticate(AuthenticationContext(d.user, pw, d.domain.ifBlank { null }))
            val disk = session.connectShare(d.share) as? DiskShare ?: throw IOException("\"${d.share}\" isn't a shared folder.")
            return Link(client, c, session, disk)
        } catch (e: Exception) {
            try { conn?.close() } catch (_: Exception) {}
            try { client.close() } catch (_: Exception) {}
            throw IOException(friendly(e), e)
        }
    }

    /**
     * True when the messages (and class names) of [e] and its causes say the connection itself is gone or stopped answering,
     * rather than one file failing (pure, unit-tested).
     */
    internal fun lostText(e: Throwable): Boolean {
        val chain = generateSequence(e) { it.cause }.take(20).toList()
        val m = (chain.mapNotNull { it.message } + chain.map { it.javaClass.simpleName }).joinToString(" ").lowercase()
        return "already been closed" in m || "transport" in m || "disconnect" in m || "broken pipe" in m ||
            "connection reset" in m || "timed out" in m || "timeout" in m
    }

    /** True when [e] (or the state of [link]) says the connection itself is gone, rather than one file failing. */
    fun connectionLost(e: Throwable, link: Link): Boolean {
        if (!link.alive) return true
        return lostText(e)
    }

    /**
     * What went wrong, in words. Dec 16: a folder that is no longer on the NAS (moved or removed after its songs were copied) is said
     * plainly; the server's own text (STATUS_OBJECT_PATH_NOT_FOUND ... Create failed for ...) made it look like a fault of the file.
     */
    fun friendly(e: Throwable): String {
        val m = generateSequence(e) { it.cause }.mapNotNull { it.message }.joinToString(" ").lowercase()
        return when {
            "logon_failure" in m || "logon failure" in m -> "Wrong username or password."
            "bad_network_name" in m -> "The server has no share with that name."
            "path_not_found" in m -> "That folder isn't on the NAS (was it moved or removed?)."
            "access_denied" in m -> "This account isn't allowed to write to that share."
            "disk_full" in m || "quota" in m -> "The share is full."
            "already been closed" in m -> "The connection to the NAS was closed."
            "dialect" in m || "negotiat" in m -> "The server doesn't support SMB 3 encryption. Turn off \"Require encryption\" only if the server is old and on your own network."
            "encrypt" in m -> "The server didn't agree to encrypt the connection."
            "timed out" in m || "timeout" in m -> "The server didn't answer. Check the address and that it's switched on."
            "unknownhost" in m || "unable to resolve" in m || "no address" in m -> "Server name not found. Try its IP address instead."
            "refused" in m -> "The server refused the connection (is file sharing on?)."
            else -> e.message ?: e.javaClass.simpleName
        }
    }

    // ------------------------------------------------------------ paths (no network, so they can be tested)

    /** Joins path pieces with backslashes, skipping empty ones. */
    fun join(vararg parts: String): String =
        parts.flatMap { it.replace('/', '\\').split('\\') }.filter { it.isNotEmpty() }.joinToString("\\")

    fun parent(path: String): String = path.substringBeforeLast('\\', "")

    // ------------------------------------------------------------ folders and files

    /** Creates every missing folder along [path]. */
    fun ensureDir(disk: DiskShare, path: String) {
        var cur = ""
        for (seg in path.split('\\').filter { it.isNotEmpty() }) {
            cur = if (cur.isEmpty()) seg else "$cur\\$seg"
            if (!disk.folderExists(cur)) disk.mkdir(cur)
        }
    }

    fun exists(disk: DiskShare, path: String): Boolean = disk.fileExists(path)

    /** Counts and paces what is written, and stops at once when the job was cancelled. */
    private class Paced(private val out: OutputStream, private val cancelled: () -> Boolean) : OutputStream() {
        var count = 0L

        override fun write(b: Int) {
            write(byteArrayOf(b.toByte()), 0, 1)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            var o = off
            var left = len
            while (left > 0) {
                if (cancelled()) throw IOException("Cancelled")
                val n = minOf(left, NetBudget.CHUNK)
                NetBudget.bulk.acquireBlocking(n)
                out.write(b, o, n)
                o += n
                left -= n
                count += n
            }
        }

        override fun flush() = out.flush()
        override fun close() = out.close()
    }

    /**
     * Writes one file: [produce] gets the stream and writes the content. Returns the number of bytes written, after the server
     * confirmed the file has exactly that size and it has its final name. Never call on the main thread.
     */
    fun write(disk: DiskShare, finalPath: String, cancelled: () -> Boolean, produce: (OutputStream) -> Unit): Long {
        val part = "$finalPath.part"
        var f: com.hierynomus.smbj.share.File? = null
        try {
            f = disk.openFile(
                part,
                // FILE_READ_ATTRIBUTES: needed for the size check below (QueryInfo on this handle).
                EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.DELETE, AccessMask.FILE_READ_ATTRIBUTES),
                EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                EnumSet.noneOf(SMB2ShareAccess::class.java),
                SMB2CreateDisposition.FILE_OVERWRITE_IF,
                EnumSet.noneOf(SMB2CreateOptions::class.java),
            )
            val paced = Paced(f.outputStream, cancelled)
            produce(paced)
            paced.flush()
            val sent = paced.count
            val kept = f.fileInformation.standardInformation.endOfFile
            if (kept != sent) throw IOException("The server kept $kept of $sent bytes.")
            f.rename(finalPath, false)
            try { paced.close() } catch (_: Exception) {}
            return sent
        } catch (e: Throwable) {
            try { f?.close() } catch (_: Exception) {}
            f = null
            try { disk.rm(part) } catch (_: Exception) {}
            throw e
        } finally {
            try { f?.close() } catch (_: Exception) {}
        }
    }

    /** The size the server reports for a finished file. */
    fun sizeOf(disk: DiskShare, path: String): Long = disk.getFileInformation(path).standardInformation.endOfFile

    /**
     * Connects with these details and writes and removes a tiny file, so a read-only login is caught before a rip begins. The file has a name
     * of its own, so nothing that is already in the folder is deleted or replaced ([write] never overwrites a finished file: it renames without
     * replacing, and a name that is taken fails the test with the server's answer).
     */
    suspend fun test(d: RipDest, pw: CharArray): String = withContext(Dispatchers.IO) {
        try {
            connect(d, pw).use { link ->
                if (d.folder.isNotBlank()) ensureDir(link.disk, d.folder)
                val probe = join(d.folder, ".camdeck-write-test-" + UUID.randomUUID().toString().take(12))
                write(link.disk, probe, { false }) { it.write("CamDeck write test".toByteArray()) }
                link.disk.rm(probe)
            }
            "\u2705 Connected and able to write (" + (if (d.encrypt) "SMB 3, encrypted and signed" else "signed") + ")."
        } catch (e: Exception) {
            "\u274C " + (e.message ?: friendly(e))
        } finally {
            pw.fill('\u0000')
        }
    }
}
