package app.camdeck.music

import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import app.camdeck.data.Prefs
import app.camdeck.util.EventLog
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2Dialect
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.abs

/** A shared folder on a PC or NAS (Windows, Samba, Synology, QNAP…). */
data class NetShare(
    val id: String = UUID.randomUUID().toString().replace("-", "").take(12),
    val name: String = "",
    val host: String = "",
    val share: String = "",
    val folder: String = "",
    val user: String = "",
    val domain: String = "",
    /** Only SMB 3 with encryption. Off: SMB 2.0.2–3.1.1, still signed. */
    val encrypt: Boolean = true,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("host", host).put("share", share)
        .put("folder", folder).put("user", user).put("domain", domain).put("encrypt", encrypt)

    val label: String get() = name.ifBlank { share.ifBlank { host } }
    val display: String get() = "\\\\$host\\$share" + if (folder.isNotBlank()) "\\" + folder.replace('/', '\\') else ""

    companion object {
        fun fromJson(o: JSONObject) = NetShare(
            id = o.optString("id").ifBlank { UUID.randomUUID().toString().replace("-", "").take(12) },
            name = o.optString("name"), host = o.optString("host"), share = o.optString("share"),
            folder = o.optString("folder"), user = o.optString("user"), domain = o.optString("domain"),
            encrypt = o.optBoolean("encrypt", true),
        )

        /** Accepts "nas", "192.168.1.5", "\\\\nas", "smb://nas" and drops anything after the host. */
        fun cleanHost(s: String): String =
            s.trim().removePrefix("smb://").trim('\\', '/').substringBefore('\\').substringBefore('/')

        fun cleanPath(s: String): String = s.trim().replace('/', '\\').trim('\\')
    }
}

/**
 * Network music over SMB, built on smbj (github.com/hierynomus/smbj, Apache-2.0), the SMB2/SMB3
 * library used by open-source Android clients such as Material Files and SambaLite. The security
 * choices follow SambaLite's published design:
 *  - SMB1 is never used (old and insecure); only SMB 2.0.2 to 3.1.1;
 *  - every message is signed, so nobody on the network can alter what is sent;
 *  - with "Require encryption" (on by default) only SMB 3 is allowed and all traffic is encrypted;
 *    if the server can't do that, the connection fails instead of falling back silently;
 *  - passwords are encrypted with a key kept in the Android Keystore (it never leaves the tablet's
 *    secure hardware), never logged, never in backups or exports, and wiped from memory after use;
 *  - CamDeck only opens files for reading: it never writes, renames or deletes anything on the share;
 *  - a login is required (guest access can't be signed, so it isn't offered).
 *
 * Threading: the saved list and the open connections have separate locks. Before, one lock covered
 * both, so while a slow or unreachable server was connecting (up to 20 s) the screen froze if it
 * opened Settings → Music or saved a share at the same moment, and Android could close the app as
 * "not responding". Closing a connection now happens in the background.
 *
 * A saved list that can't be read is copied aside first ("smb_shares_corrupt", kept, never replaced by a later failure) and the
 * event log says so. Before, it came back empty and the next save of a share wrote over it, losing every other share.
 *
 * A share saved or removed before the saved list could be read (storage not ready yet, or reading it failed) is refused and
 * [status] says so. Before, the change was made to an empty list and saved, which wiped every other share. A failure to write
 * the list is logged and the change still applies until the app restarts; before, it came out of the Save button and closed the app.
 *
 * Scanning:
 *  - a subfolder the account can't open (or that vanished mid-scan) is skipped instead of failing the whole share;
 *  - NAS housekeeping folders (Synology @eaDir and #recycle, QNAP @Recycle, Windows recycle bins) are not searched, so
 *    deleted songs and thumbnails don't show up as music;
 *  - a connection that went stale while idle is dropped and the share is scanned once more with a fresh login;
 *  - up to [MAX_FILES] songs per share, [MAX_DEPTH] folders deep (before: 5,000 and 8, silently). When a share has more, [notice]
 *    says so, so a folder that looks short on the tablet is explained.
 *
 * Songs are listed by their tags once they have been read ([NetTags]), like other music players, and keep their file name for the
 * PC-style folder view. Tags read after a scan are put into the songs already listed with [retag], without asking the share again.
 */
object NetShares {
    private const val KEY_ALIAS = "camdeck_smb"
    private const val MAX_FILES = 20_000
    private const val MAX_DEPTH = 12
    val AUDIO = setOf("mp3", "m4a", "aac", "flac", "ogg", "oga", "opus", "wav", "wma", "mka")

    /** NAS housekeeping folders: recycle bins and thumbnail stores, never music to list. Compared lowercase. */
    private val SKIP_DIRS = setOf("@eadir", "#recycle", "@recycle", "#snapshot", "@tmp", "system volume information", "\$recycle.bin")

    private val _shares = MutableStateFlow<List<NetShare>>(emptyList())
    val shares: StateFlow<List<NetShare>> = _shares
    private val _status = MutableStateFlow("")
    /** Shares that failed in the last scan (empty when all answered). A failed scan isn't saved. */
    val status: StateFlow<String> = _status
    private val _notice = MutableStateFlow("")
    /** Shares that answered but had more songs than are listed (the scan is still saved). */
    val notice: StateFlow<String> = _notice
    @Volatile private var loaded = false
    private val listLock = Any()
    private val connLock = Any()
    private val keyLock = Any()

    // ------------------------------------------------------------ saved list

    /**
     * Reads the saved list once. When storage isn't ready, or reading it fails, nothing is marked as read, so it is tried again
     * later and no change can be saved over it in the meantime.
     */
    fun load() {
        if (loaded || !Prefs.ready) return
        synchronized(listLock) {
            if (loaded) return
            val raw = try {
                Prefs.getCache("smb_shares")
            } catch (e: Exception) {
                EventLog.log("Music", "Couldn't read the saved network shares yet: ${e.javaClass.simpleName}")
                return
            }
            loaded = true
            if (raw == null) return
            _shares.value = try {
                val a = JSONArray(raw)
                (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(NetShare::fromJson) }
            } catch (_: Exception) {
                try {
                    if (Prefs.getCache("smb_shares_corrupt") == null) Prefs.putCache("smb_shares_corrupt", raw)
                    EventLog.log("Music", "The saved network shares couldn't be read. The original is kept as smb_shares_corrupt; add the shares again in Settings \u2192 Music.")
                } catch (_: Exception) {
                }
                emptyList()
            }
        }
    }

    private fun persist(list: List<NetShare>) {
        _shares.value = list
        try {
            Prefs.putCache("smb_shares", JSONArray().apply { list.forEach { put(it.toJson()) } }.toString())
        } catch (e: Exception) {
            EventLog.log("Music", "Couldn't save the network shares: ${e.javaClass.simpleName}")
        }
    }

    /** True when the saved list has been read, so a change may be saved; otherwise [status] says to try again. */
    private fun readyToChange(): Boolean {
        load()
        if (loaded) return true
        _status.value = "The saved network shares aren't loaded yet. Try again in a moment."
        EventLog.log("Music", "A network share change was made before the saved list was read; ignored so the list isn't replaced")
        return false
    }

    /**
     * [password] null or empty keeps the saved one. If the Keystore can't encrypt the password (a rare device fault),
     * the share is still saved and [status] says the password must be entered again; before, that error crashed the app.
     * False (nothing saved) when the saved list hasn't been read yet.
     */
    fun save(s: NetShare, password: CharArray?): Boolean {
        if (!readyToChange()) {
            password?.fill('\u0000')
            return false
        }
        val clean = s.copy(host = NetShare.cleanHost(s.host), share = NetShare.cleanPath(s.share), folder = NetShare.cleanPath(s.folder), user = s.user.trim(), domain = s.domain.trim())
        synchronized(listLock) {
            if (password != null && password.isNotEmpty()) {
                try {
                    Prefs.putCache("smbpw_${clean.id}", encrypt(password))
                } catch (e: Exception) {
                    EventLog.log("Music", "Couldn't store the password for ${clean.label}: ${e.javaClass.simpleName}")
                    _status.value = "${clean.label}: the password couldn't be stored securely on this tablet. Enter it again."
                } finally {
                    password.fill('\u0000')
                }
            }
            persist(_shares.value.filter { it.id != clean.id } + clean)
        }
        invalidate(clean.id)
        EventLog.log("Music", "Saved network share ${clean.label}")
        return true
    }

    /** False (nothing removed) when the saved list hasn't been read yet. */
    fun remove(id: String): Boolean {
        if (!readyToChange()) return false
        synchronized(listLock) {
            persist(_shares.value.filter { it.id != id })
            try { Prefs.removeCache("smbpw_$id") } catch (_: Exception) {}
        }
        invalidate(id)
        return true
    }

    fun hasPassword(id: String): Boolean = try { Prefs.getCache("smbpw_$id") != null } catch (_: Exception) { false }

    // ------------------------------------------------------------ password encryption (Android Keystore)

    /** Locked so two threads can't both find no key and each make one (the second would replace the first). */
    private fun key(): SecretKey {
        synchronized(keyLock) {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return existing
            val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            g.init(
                KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            return g.generateKey()
        }
    }

    private fun encrypt(pw: CharArray): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val bytes = String(pw).toByteArray(Charsets.UTF_8)
        val ct = c.doFinal(bytes)
        bytes.fill(0)
        return Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)
    }

    /** The saved password, or null when there is none or it can't be decrypted (then it must be typed again). */
    private fun password(id: String): CharArray? {
        return try {
            val s = Prefs.getCache("smbpw_$id") ?: return null
            val (iv, ct) = s.split(":", limit = 2).let { Base64.decode(it[0], Base64.NO_WRAP) to Base64.decode(it[1], Base64.NO_WRAP) }
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            val bytes = c.doFinal(ct)
            val chars = String(bytes, Charsets.UTF_8).toCharArray()
            bytes.fill(0)
            chars
        } catch (_: Exception) {
            null
        }
    }

    // ------------------------------------------------------------ connections

    private fun config(encrypt: Boolean): SmbConfig {
        val dialects = if (encrypt) arrayOf(SMB2Dialect.SMB_3_1_1, SMB2Dialect.SMB_3_0_2, SMB2Dialect.SMB_3_0)
        else arrayOf(SMB2Dialect.SMB_3_1_1, SMB2Dialect.SMB_3_0_2, SMB2Dialect.SMB_3_0, SMB2Dialect.SMB_2_1, SMB2Dialect.SMB_2_0_2)
        return SmbConfig.builder()
            .withDialects(*dialects)
            .withSigningRequired(true)
            .withEncryptData(encrypt)
            .withTimeout(20, TimeUnit.SECONDS)
            .withSoTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private val encClient by lazy { SMBClient(config(true)) }
    private val plainClient by lazy { SMBClient(config(false)) }
    private fun client(encrypt: Boolean) = if (encrypt) encClient else plainClient

    private class Open(val conn: Connection, val session: Session, val disk: DiskShare)
    private val opens = ConcurrentHashMap<String, Open>()

    private fun connectTo(s: NetShare, pw: CharArray): Open {
        if (s.host.isBlank() || s.share.isBlank()) throw IOException("Server and share name are both needed.")
        if (s.user.isBlank()) throw IOException("A username is needed (guest access isn't allowed).")
        val conn = client(s.encrypt).connect(s.host)
        try {
            val session = conn.authenticate(AuthenticationContext(s.user, pw, s.domain.ifBlank { null }))
            val disk = session.connectShare(s.share) as? DiskShare ?: throw IOException("\"${s.share}\" isn't a shared folder.")
            return Open(conn, session, disk)
        } catch (e: Exception) {
            try { conn.close() } catch (_: Exception) {}
            throw e
        }
    }

    /** An open, connected share; reconnects when the old connection dropped. Never call on the main thread. */
    fun disk(id: String): DiskShare {
        load()
        opens[id]?.let { o -> if (o.conn.isConnected && o.disk.isConnected) return o.disk }
        synchronized(connLock) {
            // Another thread may have connected while this one waited.
            opens[id]?.let { o ->
                if (o.conn.isConnected && o.disk.isConnected) return o.disk
                opens.remove(id)
                closeLater(o)
            }
            val s = _shares.value.firstOrNull { it.id == id } ?: throw IOException("That network share was removed.")
            val pw = password(id) ?: throw IOException("No password saved for ${s.label}. Open Settings \u2192 Music and enter it again.")
            try {
                val o = connectTo(s, pw)
                opens[id] = o
                return o.disk
            } catch (e: Exception) {
                throw IOException(friendly(e), e)
            } finally {
                pw.fill('\u0000')
            }
        }
    }

    /** Forgets the connection to a share; it is closed in the background, so this never blocks. */
    fun invalidate(id: String) {
        opens.remove(id)?.let { closeLater(it) }
    }

    private fun closeLater(o: Open) {
        Thread({ closeQuiet(o) }, "smb-close").apply { isDaemon = true }.start()
    }

    private fun closeQuiet(o: Open) {
        try { o.disk.close() } catch (_: Exception) {}
        try { o.session.close() } catch (_: Exception) {}
        try { o.conn.close() } catch (_: Exception) {}
    }

    private fun friendly(e: Throwable): String {
        val m = generateSequence(e) { it.cause }.mapNotNull { it.message }.joinToString(" ").lowercase()
        return when {
            "logon_failure" in m || "logon failure" in m -> "Wrong username or password."
            "bad_network_name" in m -> "The server has no share with that name."
            "access_denied" in m -> "This account isn't allowed to open that share."
            "dialect" in m || "negotiat" in m -> "The server doesn't support SMB 3 encryption. Turn off \"Require encryption\" only if the server is old and on your own network."
            "encrypt" in m -> "The server didn't agree to encrypt the connection."
            "timed out" in m || "timeout" in m -> "The server didn't answer. Check the address and that it's switched on."
            "unknownhost" in m || "unable to resolve" in m || "no address" in m -> "Server name not found. Try its IP address instead."
            "refused" in m -> "The server refused the connection (is file sharing on?)."
            else -> e.message ?: e.javaClass.simpleName
        }
    }

    // ------------------------------------------------------------ test and scan

    /** Connects with these details without saving them. [password] empty = use the saved one. */
    suspend fun test(s: NetShare, password: CharArray?): String = withContext(Dispatchers.IO) {
        val clean = s.copy(host = NetShare.cleanHost(s.host), share = NetShare.cleanPath(s.share), folder = NetShare.cleanPath(s.folder))
        val pw = if (password != null && password.isNotEmpty()) password.copyOf() else password(clean.id)
            ?: return@withContext "Enter the password."
        try {
            val o = connectTo(clean, pw)
            try {
                val items = o.disk.list(clean.folder).filter { it.fileName != "." && it.fileName != ".." }
                val audio = items.count { it.fileName.substringAfterLast('.', "").lowercase() in AUDIO }
                "\u2705 Connected (" + (if (clean.encrypt) "SMB 3, encrypted and signed" else "signed") +
                    "). ${items.size} items in that folder, $audio of them audio files (subfolders are searched too)."
            } finally {
                closeQuiet(o)
            }
        } catch (e: Exception) {
            "\u274C " + friendly(e)
        } finally {
            pw.fill('\u0000')
        }
    }

    /** Browser folder for a share: "\uD83C\uDF10 Name" plus the path below the share's starting folder. */
    private fun browserFolder(s: NetShare, dir: String): String {
        val root = "\uD83C\uDF10 " + s.label.replace('/', ' ')
        val rel = (if (s.folder.isNotEmpty() && dir.startsWith(s.folder, ignoreCase = true)) dir.substring(s.folder.length) else dir)
            .trim('\\').replace('\\', '/')
        return if (rel.isEmpty()) root else "$root/$rel"
    }

    private fun remoteOf(s: NetShare, path: String): String {
        val b = Uri.Builder().scheme("smb").authority(s.id)
        path.split('\\').filter { it.isNotEmpty() }.forEach { b.appendPath(it) }
        return b.build().toString()
    }

    /**
     * One network song. With its tags ([NetTags]) it is listed the way other music players do it: title, artist, album artist, album,
     * track number and length from the file, and the songs of one album together (by album artist and album; without an album artist,
     * by album within its folder). Without tags (not read yet, or the file has none) it is as before: the file name, the share's
     * name as the artist, and the folder as the album (and the same album id as before, so its cover and pin stay).
     */
    private fun trackFor(s: NetShare, path: String, dir: String, name: String, remote: String, tags: NetTags.Tags?): MusicPlayer.Track {
        val folderAlbum = dir.substringAfterLast('\\').ifBlank { s.label }
        val t = tags?.takeIf { it.hasAny }
        val tagAlbum = t?.album?.trim().orEmpty()
        val albumArtist = t?.albumArtist?.trim().orEmpty()
        val albumKey = when {
            tagAlbum.isEmpty() -> s.id + "|" + dir
            albumArtist.isNotEmpty() -> s.id + "|aa|" + albumArtist.lowercase() + "|" + tagAlbum.lowercase()
            else -> s.id + "|" + dir + "|al|" + tagAlbum.lowercase()
        }
        return MusicPlayer.Track(
            id = -(abs((s.id + "|" + path).hashCode().toLong()) + 1),
            title = t?.title?.trim()?.ifBlank { null } ?: name.substringBeforeLast('.'),
            artist = t?.artist?.trim()?.ifBlank { null } ?: albumArtist.ifBlank { s.label },
            album = tagAlbum.ifBlank { folderAlbum },
            albumId = -(abs(albumKey.hashCode().toLong()) + 1),
            durationMs = t?.durationMs ?: 0L,
            remote = remote,
            folder = browserFolder(s, dir),
            trackNo = t?.trackNo ?: 0,
            albumArtist = albumArtist,
            file = name,
        )
    }

    /**
     * [tracks] again, with the tags just read for the songs in [remotes] ([NetTags]), worked out on the tablet: the share isn't
     * asked. The address of a network song holds the share and the path on it, which is everything a scan would have used, so a
     * song comes out exactly as the next scan would list it. Songs not in [remotes], tablet songs and songs of a share that was
     * removed stay as they are. Before, showing new tags meant scanning every share again over the network.
     */
    fun retag(tracks: List<MusicPlayer.Track>, remotes: Set<String>): List<MusicPlayer.Track> {
        if (remotes.isEmpty()) return tracks
        val byId = _shares.value.associateBy { it.id }
        return tracks.map { t ->
            if (!t.isNetwork || t.remote !in remotes) return@map t
            val tags = NetTags.latest(t.remote) ?: return@map t
            val u = Uri.parse(t.remote)
            val s = byId[u.authority] ?: return@map t
            val segs = u.pathSegments
            if (segs.isNullOrEmpty()) return@map t
            trackFor(s, segs.joinToString("\\"), segs.dropLast(1).joinToString("\\"), segs.last(), t.remote, tags)
        }
    }

    private fun walk(
        disk: DiskShare, s: NetShare, dir: String, depth: Int, out: MutableList<MusicPlayer.Track>, unread: MutableList<NetTags.Pending>,
    ) {
        if (depth > MAX_DEPTH || out.size >= MAX_FILES) return
        val dirFlag = FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value
        val hiddenFlag = FileAttributes.FILE_ATTRIBUTE_HIDDEN.value
        val entries = try {
            disk.list(dir)
        } catch (e: Exception) {
            // The starting folder must open, or the share really failed. Below it, one locked or vanished folder is skipped.
            if (depth > 0 && SmbDataSource.isFileProblem(e)) {
                EventLog.log("Music", "Network share ${s.label}: skipped a folder it can't open")
                return
            }
            throw e
        }
        for (f in entries) {
            val name = f.fileName
            if (name == "." || name == ".." || name.startsWith(".") || name.startsWith("$")) continue
            if (f.fileAttributes and hiddenFlag != 0L) continue
            val path = if (dir.isEmpty()) name else "$dir\\$name"
            if (f.fileAttributes and dirFlag != 0L) {
                if (name.lowercase() in SKIP_DIRS) continue
                walk(disk, s, path, depth + 1, out, unread)
            } else if (name.substringAfterLast('.', "").lowercase() in AUDIO) {
                val remote = remoteOf(s, path)
                val size = f.endOfFile
                val modified = try { f.lastWriteTime.toEpochMillis() } catch (_: Exception) { 0L }
                val tags = NetTags.lookup(remote, size, modified)
                if (tags == null) unread += NetTags.Pending(remote, s.id, path, size, modified)
                out += trackFor(s, path, dir, name, remote, tags)
            }
            if (out.size >= MAX_FILES) return
        }
    }

    /** Failures a fresh connection can't fix (wrong details, removed share), so a rescan isn't worth it. */
    private fun isPermanent(e: Exception): Boolean {
        val m = friendly(e)
        return m.startsWith("Wrong username") || m.startsWith("No password") || m.startsWith("That network share was removed") ||
            m.startsWith("The server has no share") || m.startsWith("This account isn't allowed") || m.startsWith("A username is needed") ||
            m.startsWith("Server and share name")
    }

    /**
     * Audio files on every saved share, with the tags read so far. Songs whose tags aren't known yet are read in the background
     * afterwards ([NetTags.queue]). Errors are reported in [status] and don't stop the other shares.
     *
     * A share whose scan fails is tried once more on a fresh connection: a connection that still looks open can have been
     * logged off by the server while the tablet was idle, and before, that made the whole share vanish from the library until
     * the next rescan.
     */
    suspend fun scanAll(): List<MusicPlayer.Track> = withContext(Dispatchers.IO) {
        load()
        NetTags.load(MusicCache.context)
        val all = ArrayList<MusicPlayer.Track>()
        val problems = ArrayList<String>()
        val notes = ArrayList<String>()
        val unread = ArrayList<NetTags.Pending>()
        for (s in _shares.value) {
            ensureActive()
            var found = ArrayList<MusicPlayer.Track>()
            var pending = ArrayList<NetTags.Pending>()
            var failure: Exception? = null
            for (attempt in 0..1) {
                found = ArrayList()
                pending = ArrayList()
                failure = null
                try {
                    walk(disk(s.id), s, s.folder, 0, found, pending)
                    break
                } catch (e: Exception) {
                    failure = e
                    invalidate(s.id)
                    if (isPermanent(e)) break
                    ensureActive()
                }
            }
            val err = failure
            if (err == null) {
                EventLog.log("Music", "Network share ${s.label}: ${found.size} tracks")
                if (found.size >= MAX_FILES) {
                    notes += "${s.label}: only the first ${"%,d".format(MAX_FILES)} songs are listed. Choose a smaller starting folder in Settings \u2192 Music to see the rest."
                }
            } else {
                problems += "${s.label}: ${err.message ?: friendly(err)}"
                EventLog.log("Music", "Network share ${s.label} failed: ${err.javaClass.simpleName}")
            }
            // Whatever was found before a failure is still listed, as before.
            all += found
            unread += pending
        }
        _status.value = problems.joinToString("\n")
        _notice.value = notes.joinToString("\n")
        NetTags.queue(MusicCache.context, unread)
        all
    }
}
