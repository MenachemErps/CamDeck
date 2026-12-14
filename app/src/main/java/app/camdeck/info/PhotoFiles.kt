package app.camdeck.info

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.exifinterface.media.ExifInterface
import app.camdeck.data.Prefs
import app.camdeck.music.NetShare
import app.camdeck.music.NetShares
import app.camdeck.music.SmbDataSource
import app.camdeck.util.DebugArea
import app.camdeck.util.DebugLog
import app.camdeck.util.EventLog
import app.camdeck.util.NetBudget
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.smbj.share.DiskShare
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import com.hierynomus.smbj.share.File as SmbFile

/**
 * Pictures from a folder on a network share or on this tablet, for the photo card ([PhotoSource]). Off unless chosen in Settings.
 *
 * What it does, and how it is kept light:
 *  - **Looking** ([list]) walks the folder (subfolders too, if switched on) once a day, on an IO thread, and only collects names and
 *    dates: at most [MAX_SCAN] pictures, [MAX_DIRS] folders and [SCAN_BUDGET_MS] ms; then it says it stopped early. NAS housekeeping
 *    folders and hidden folders are skipped. Nothing is downloaded by looking.
 *  - **The daily set**: a number of pictures chosen at random, the same all day ([PhotoFileRules.pick]); a new set at midnight.
 *  - **Making the copies** ([ensure]): when a picture is first needed (it is on screen, next in the slideshow, or the overnight
 *    preload reaches it) its file is read once, and a small and a large copy are saved in the app's cache. One picture at a time
 *    (a lock), a file over [MAX_FILE_BYTES] is refused, only one decode in memory, the answer to an out-of-memory error is to skip
 *    that picture, both while decoding and while reading the file itself (review PF-1: reading a big file into memory could fail
 *    before the decode, and that error wasn't caught). A network file is read in paced pieces ([NetBudget.bulk]) so the cameras keep
 *    their bandwidth. So a folder of big pictures is read a few at a time over the day, never all at once.
 *  - **Read only**: nothing is ever written to, renamed or deleted in the folder. A network share is the one saved under Settings
 *    \u2192 Music (so its encrypted login and the SMB 3 settings are the ones already there); a tablet folder is read through Android's
 *    folder picker, with only the permission you gave.
 *
 * Every failure is an [IOException] with a plain sentence, or a skipped picture; nothing here throws anything else to its callers.
 *
 * With "Photos from a folder" switched on in Settings > Diagnostics > More logging ([DebugLog]), it also writes what it looked at, what
 * each picture cost and why one was skipped. Off, that costs nothing.
 */
object PhotoFiles {
    private const val TAG = "Photos"
    private const val MAX_SCAN = 5_000
    private const val MAX_DIRS = 400
    private const val MAX_DEPTH = 5
    private const val SCAN_BUDGET_MS = 25_000L
    private const val MAX_FILE_BYTES = 30 * 1024 * 1024
    private const val HEAD_BYTES = 128 * 1024
    private const val THUMB_PX = 480
    private const val PREVIEW_PX = 1920
    private const val REFS_KEY = "photo_refs"
    private val IMAGE_MIMES = setOf("image/jpeg", "image/png", "image/webp")

    /** One picture found in the folder. [ref] is where to read it from, [folder] the name of the folder it is in. */
    class Entry(val ref: String, val name: String, val modified: Long, val folder: String)

    /** What looking found, and whether it stopped early (too many pictures, folders or time). */
    class Listing(val entries: List<Entry>, val truncated: Boolean)

    val scanLimit: Int get() = MAX_SCAN

    private val buildLock = Any()
    private val refs = ConcurrentHashMap<String, String>()
    @Volatile private var refsLoaded = false

    /** Milliseconds since [t0] (a System.nanoTime() reading), for the detailed log. */
    private fun ms(t0: Long): Long = (System.nanoTime() - t0) / 1_000_000L

    // ------------------------------------------------------------ the choice

    /** True when [cfg] names a folder that can be looked at. Always false for Immich (that has its own set-up). */
    fun configured(cfg: PhotoSourceConfig): Boolean = when (cfg.source) {
        PhotoSource.IMMICH -> false
        PhotoSource.NETWORK -> {
            NetShares.load()
            cfg.netShareId.isNotBlank() && NetShares.shares.value.any { it.id == cfg.netShareId }
        }
        PhotoSource.DEVICE -> cfg.deviceUri.isNotBlank()
    }

    /** What to tell the user when the source is chosen but not finished. */
    fun notConfiguredText(cfg: PhotoSourceConfig): String = when (cfg.source) {
        PhotoSource.NETWORK ->
            if (NetShares.shares.value.isEmpty()) "Add the network share under Settings \u2192 Music first, then choose it in Settings \u2192 Photos."
            else "Choose a share and folder in Settings \u2192 Photos."
        PhotoSource.DEVICE -> "Choose a folder in Settings \u2192 Photos."
        PhotoSource.IMMICH -> "Finish setting it up in Settings \u2192 Photos."
    }

    /** The folder in words, for Settings. */
    fun describe(cfg: PhotoSourceConfig): String = when (cfg.source) {
        PhotoSource.NETWORK -> {
            val s = NetShares.shares.value.firstOrNull { it.id == cfg.netShareId }
            if (s == null) "" else "\\\\" + s.host + "\\" + s.share + if (cfg.netPath.isNotBlank()) "\\" + cfg.netPath else ""
        }
        PhotoSource.DEVICE -> cfg.deviceName
        PhotoSource.IMMICH -> ""
    }

    /** The name of a folder chosen with the folder picker, for Settings. Never throws. */
    fun treeName(context: Context, tree: Uri): String {
        val name = try {
            val doc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            context.contentResolver.query(doc, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
        return name ?: "Chosen folder"
    }

    // ------------------------------------------------------------ looking

    /** Counts what a look has used, and says when to stop. */
    private class ScanState {
        var dirs = 0
        var files = 0
        var truncated = false
        private val t0 = System.nanoTime()

        fun stop(): Boolean {
            if (truncated) return true
            if (dirs > MAX_DIRS || (System.nanoTime() - t0) / 1_000_000L > SCAN_BUDGET_MS) truncated = true
            return truncated
        }
    }

    /**
     * The pictures in the chosen folder. Blocking (an IO thread). Throws an [IOException] saying in plain words what is wrong; a
     * network connection that went stale is dropped and the look is tried once more with a fresh login.
     */
    fun list(context: Context, cfg: PhotoSourceConfig): Listing {
        val t0 = System.nanoTime()
        DebugLog.d(DebugArea.PHOTOS) { "Looking through the folder (" + cfg.source.key + ", subfolders " + (if (cfg.subfolders) "on" else "off") + ")" }
        try {
            val l = when (cfg.source) {
                PhotoSource.NETWORK -> listNetwork(cfg)
                PhotoSource.DEVICE -> listDevice(context, cfg)
                PhotoSource.IMMICH -> Listing(emptyList(), false)
            }
            DebugLog.d(DebugArea.PHOTOS) {
                "Looked: " + l.entries.size + " picture(s)" + (if (l.truncated) ", stopped early (too many pictures, folders or too long)" else "") + " in " + ms(t0) + " ms"
            }
            return l
        } catch (e: Exception) {
            DebugLog.d(DebugArea.PHOTOS) { "Looking failed after " + ms(t0) + " ms: " + (e.message ?: e.javaClass.simpleName) }
            throw e
        }
    }

    private fun listNetwork(cfg: PhotoSourceConfig): Listing {
        NetShares.load()
        val share = NetShares.shares.value.firstOrNull { it.id == cfg.netShareId }
            ?: throw IOException("That network share isn't saved any more. Add it again under Settings \u2192 Music.")
        val start = NetShare.cleanPath(cfg.netPath)
        var last: Exception? = null
        for (attempt in 0..1) {
            val out = ArrayList<Entry>()
            val st = ScanState()
            try {
                walkNet(NetShares.disk(share.id), share.id, start, 0, if (cfg.subfolders) MAX_DEPTH else 0, out, st)
                return Listing(out, st.truncated)
            } catch (e: Exception) {
                last = e
                val folderProblem = SmbDataSource.isFileProblem(e)
                DebugLog.d(DebugArea.PHOTOS) {
                    "Look try " + (attempt + 1) + " failed (" + e.javaClass.simpleName + ": " + (e.message ?: "") + "); " +
                        (if (folderProblem) "the folder can't be opened, not trying again" else "dropping the connection" + (if (attempt == 0) " and trying again" else ""))
                }
                if (folderProblem) break
                NetShares.invalidate(share.id)
            }
        }
        val err = last
        if (err != null && SmbDataSource.isFileProblem(err)) throw IOException("That folder wasn't found on the share, or this account can't open it.")
        throw if (err is IOException) err else IOException(err?.message ?: "Couldn't read the network share.")
    }

    private fun walkNet(disk: DiskShare, shareId: String, dir: String, depth: Int, maxDepth: Int, out: MutableList<Entry>, st: ScanState) {
        if (st.stop()) return
        st.dirs++
        val dirFlag = FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value
        val hiddenFlag = FileAttributes.FILE_ATTRIBUTE_HIDDEN.value
        val entries = try {
            disk.list(dir)
        } catch (e: Exception) {
            // The starting folder must open, or the look really failed. Below it, one locked or vanished folder is skipped.
            if (depth > 0 && SmbDataSource.isFileProblem(e)) {
                DebugLog.d(DebugArea.PHOTOS) { "Skipped a folder (level " + depth + ") that couldn't be opened: " + e.javaClass.simpleName }
                return
            }
            throw e
        }
        for (f in entries) {
            if (st.stop()) return
            val name = f.fileName
            if (name == "." || name == ".." || name.startsWith(".") || name.startsWith("$")) continue
            if (f.fileAttributes and hiddenFlag != 0L) continue
            val path = if (dir.isEmpty()) name else "$dir\\$name"
            if (f.fileAttributes and dirFlag != 0L) {
                if (depth < maxDepth && !PhotoFileRules.skipDir(name)) walkNet(disk, shareId, path, depth + 1, maxDepth, out, st)
            } else if (PhotoFileRules.isImageName(name) && f.endOfFile in 1L..MAX_FILE_BYTES.toLong()) {
                val modified = try { f.lastWriteTime.toEpochMillis() } catch (_: Exception) { 0L }
                out += Entry(PhotoFileRules.netRef(shareId, path), name, modified, PhotoFileRules.folderOf(path))
                st.files++
                if (st.files >= MAX_SCAN) st.truncated = true
            }
        }
    }

    private fun listDevice(context: Context, cfg: PhotoSourceConfig): Listing {
        val tree = try {
            Uri.parse(cfg.deviceUri)
        } catch (_: Exception) {
            throw IOException("The chosen folder's address isn't valid. Choose it again.")
        }
        val out = ArrayList<Entry>()
        val st = ScanState()
        try {
            walkDevice(context.contentResolver, tree, DocumentsContract.getTreeDocumentId(tree), cfg.deviceName, 0, if (cfg.subfolders) MAX_DEPTH else 0, out, st)
        } catch (e: SecurityException) {
            throw IOException("Access to that folder was lost. Choose it again.")
        } catch (e: IllegalArgumentException) {
            throw IOException("The chosen folder isn't valid any more. Choose it again.")
        }
        return Listing(out, st.truncated)
    }

    private fun walkDevice(resolver: ContentResolver, tree: Uri, docId: String, name: String, depth: Int, maxDepth: Int, out: MutableList<Entry>, st: ScanState) {
        if (st.stop()) return
        st.dirs++
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val cols = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_SIZE)
        val subdirs = ArrayList<Pair<String, String>>()
        val cursor = try {
            resolver.query(children, cols, null, null, null)
        } catch (e: SecurityException) {
            throw e
        } catch (e: Exception) {
            if (depth > 0) {
                DebugLog.d(DebugArea.PHOTOS) { "Skipped a folder (level " + depth + ") that couldn't be read: " + e.javaClass.simpleName }
                return
            }
            throw IOException("Couldn't read that folder.")
        }
        cursor?.use { c ->
            while (c.moveToNext()) {
                if (st.stop()) break
                val id = c.getString(0) ?: continue
                val dn = c.getString(1) ?: continue
                val mime = c.getString(2) ?: ""
                if (dn.startsWith(".")) continue
                if (mime == Document.MIME_TYPE_DIR) {
                    if (depth < maxDepth && !PhotoFileRules.skipDir(dn)) subdirs += id to dn
                } else if (PhotoFileRules.isImageName(dn) || mime in IMAGE_MIMES) {
                    val size = if (c.isNull(4)) 0L else c.getLong(4)
                    if (size in 0L..MAX_FILE_BYTES.toLong()) {
                        val modified = if (c.isNull(3)) 0L else c.getLong(3)
                        out += Entry("d:" + DocumentsContract.buildDocumentUriUsingTree(tree, id), dn, modified, name)
                        st.files++
                        if (st.files >= MAX_SCAN) st.truncated = true
                    }
                }
            }
        }
        for ((id, n) in subdirs) {
            if (st.stop()) return
            walkDevice(resolver, tree, id, n, depth + 1, maxDepth, out, st)
        }
    }

    /** Settings \u2192 Photos \u2192 Test: looks (the same way the photo card does) and says what it found. Never throws. */
    suspend fun test(context: Context, cfg: PhotoSourceConfig): String = withContext(Dispatchers.IO) {
        try {
            if (!configured(cfg)) return@withContext notConfiguredText(cfg)
            val l = list(context, cfg)
            if (l.entries.isEmpty()) {
                "Connected, but no pictures were found there (jpg, png and webp are read)."
            } else {
                "\u2705 Found " + l.entries.size + (if (l.truncated) " or more" else "") + " pictures" +
                    (if (cfg.subfolders) ", subfolders included" else "") + ". A new set of " + minOf(cfg.count, l.entries.size) + " is picked every day." +
                    (if (l.truncated) " Looking stopped early, so the set comes from the first ones found; a smaller folder gives a fairer mix." else "")
            }
        } catch (e: Exception) {
            "\u274C " + (e.message ?: e.javaClass.simpleName)
        }
    }

    // ------------------------------------------------------------ reading

    /** The first bytes of a file ([whole] = false), or all of it when it is no longer than [limit] ([whole] = true, else null). */
    private fun read(context: Context, ref: String, limit: Int, whole: Boolean): ByteArray? =
        when (val r = PhotoFileRules.parseRef(ref)) {
            is PhotoRef.Net -> readNet(r.shareId, r.path, limit, whole)
            is PhotoRef.Dev -> readDevice(context, r.uri, limit, whole)
            null -> throw IOException("Unknown picture address")
        }

    private fun readDevice(context: Context, uri: String, limit: Int, whole: Boolean): ByteArray? {
        val input = context.contentResolver.openInputStream(Uri.parse(uri)) ?: throw IOException("Couldn't open the picture")
        input.use { return drain(it, limit, whole) }
    }

    private fun drain(input: InputStream, limit: Int, whole: Boolean): ByteArray? {
        val out = ByteArrayOutputStream(minOf(limit, 256 * 1024).coerceAtLeast(32))
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (total + n > limit) {
                if (whole) return null
                out.write(buf, 0, limit - total)
                break
            }
            out.write(buf, 0, n)
            total += n
        }
        return out.toByteArray()
    }

    private fun openNet(shareId: String, path: String): Pair<SmbFile, Long> {
        val b = Uri.Builder().scheme("smb").authority(shareId)
        path.split('\\').filter { it.isNotEmpty() }.forEach { b.appendPath(it) }
        return SmbDataSource.openRemote(b.build())
    }

    private fun readNet(shareId: String, path: String, limit: Int, whole: Boolean): ByteArray? {
        val (f, size) = openNet(shareId, path)
        try {
            if (whole && size > limit) {
                DebugLog.d(DebugArea.PHOTOS) { "Not read: " + path.substringAfterLast('\\') + " is " + size / 1024 + " KB, over the limit of " + limit / 1024 + " KB" }
                return null
            }
            val want = minOf(size, limit.toLong()).toInt()
            val buf = ByteArray(want)
            var got = 0
            while (got < want) {
                val n = minOf(NetBudget.CHUNK, want - got)
                NetBudget.bulk.acquireBlocking(n)
                val r = f.read(buf, got.toLong(), got, n)
                if (r <= 0) break
                got += r
            }
            // A whole picture that came up short is damaged or the connection dropped: not a picture.
            if (got < want && whole) {
                DebugLog.d(DebugArea.PHOTOS) { "Short read of " + path.substringAfterLast('\\') + ": got " + got + " of " + want + " bytes" }
                return null
            }
            return if (got == want) buf else buf.copyOf(got)
        } finally {
            try { f.close() } catch (_: Exception) {}
        }
    }

    /** When a picture was taken: the camera's date from the start of the file, else the file's own date, else now. Never throws. */
    fun takenOf(context: Context, e: Entry): LocalDateTime {
        val exifDate = try {
            read(context, e.ref, HEAD_BYTES, false)?.let { head ->
                val x = ExifInterface(ByteArrayInputStream(head))
                x.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: x.getAttribute(ExifInterface.TAG_DATETIME)
            }
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
        val fromCamera = PhotoFileRules.parseExifDate(exifDate)
        DebugLog.d(DebugArea.PHOTOS) { "Date taken for " + e.name + ": " + (if (fromCamera != null) "the camera's own date" else "no usable camera date, using the file's date") }
        return fromCamera ?: PhotoFileRules.fromMillis(e.modified, ZoneId.systemDefault()) ?: LocalDateTime.now()
    }

    // ------------------------------------------------------------ the copies

    private fun loadRefs() {
        if (refsLoaded) return
        synchronized(refs) {
            if (refsLoaded) return
            refsLoaded = true
            try {
                val o = JSONObject(Prefs.getCache(REFS_KEY) ?: "{}")
                o.keys().forEach { k -> o.optString(k).takeIf { it.isNotBlank() }?.let { refs[k] = it } }
            } catch (_: Exception) {
            }
        }
    }

    /** Remembers where each picture of the current list is read from, so a copy lost from the cache can be made again. */
    fun rememberRefs(map: Map<String, String>) {
        loadRefs()
        refs.keys.retainAll(map.keys)
        refs.putAll(map)
        try {
            Prefs.putCache(REFS_KEY, JSONObject(map).toString())
        } catch (_: Exception) {
        }
    }

    private fun refOf(id: String): String? {
        loadRefs()
        return refs[id]
    }

    /**
     * Makes the small and the large copy of picture [id] into [thumb] and [preview] when they aren't there. Blocking (an IO thread),
     * one picture at a time. Throws an [IOException] when the picture can't be read; nothing is left half-written. Running out of
     * memory while reading the file is a skipped picture too (an [IOException]), never an error that closes the app.
     */
    fun ensure(context: Context, id: String, thumb: File, preview: File) {
        synchronized(buildLock) {
            if (thumb.exists() && thumb.length() > 0 && preview.exists() && preview.length() > 0) return
            val t0 = System.nanoTime()
            val ref = refOf(id)
            if (ref == null) {
                DebugLog.d(DebugArea.PHOTOS) { "Picture " + id.take(8) + " is no longer in the list" }
                throw IOException("That picture is no longer in the list.")
            }
            val bytes = try {
                read(context, ref, MAX_FILE_BYTES, true)
            } catch (_: OutOfMemoryError) {
                EventLog.log(TAG, "Not enough memory to read a picture; skipped")
                throw IOException("That picture is too large for the memory left.")
            }
            if (bytes == null) {
                DebugLog.d(DebugArea.PHOTOS) { "Picture " + id.take(8) + ": too large or couldn't be read (" + ms(t0) + " ms)" }
                throw IOException("That picture is too large or couldn't be read.")
            }
            val tRead = ms(t0)
            val ok = makeCopies(bytes, thumb, preview)
            DebugLog.d(DebugArea.PHOTOS) {
                "Picture " + id.take(8) + ": read " + bytes.size / 1024 + " KB in " + tRead + " ms, copies " + (if (ok) "made" else "failed") + " in " + (ms(t0) - tRead) + " ms"
            }
            if (!ok) throw IOException("That picture couldn't be read.")
        }
    }

    private fun orientationOf(bytes: ByteArray): Int = try {
        ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } catch (_: Exception) {
        ExifInterface.ORIENTATION_NORMAL
    }

    /** One decode, scaled while reading, turned upright, then both sizes written. Returns false instead of throwing (including out of memory). */
    private fun makeCopies(bytes: ByteArray, thumb: File, preview: File): Boolean {
        var big: Bitmap? = null
        var small: Bitmap? = null
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
            val opts = BitmapFactory.Options().apply { inSampleSize = PhotoFileRules.sampleFor(bounds.outWidth, bounds.outHeight, PREVIEW_PX) }
            var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return false
            val turn = PhotoFileRules.rotationFor(orientationOf(bytes))
            if (turn != 0) {
                val m = Matrix().apply { postRotate(turn.toFloat()) }
                val r = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                if (r !== bmp) bmp.recycle()
                bmp = r
            }
            val (w, h) = PhotoFileRules.fitSize(bmp.width, bmp.height, PREVIEW_PX)
            if (w != bmp.width || h != bmp.height) {
                val s = Bitmap.createScaledBitmap(bmp, w, h, true)
                if (s !== bmp) bmp.recycle()
                bmp = s
            }
            big = bmp
            val (tw, th) = PhotoFileRules.fitSize(bmp.width, bmp.height, THUMB_PX)
            small = if (tw != bmp.width || th != bmp.height) Bitmap.createScaledBitmap(bmp, tw, th, true) else bmp
            return writeJpeg(small, thumb, 80) && writeJpeg(big, preview, 85)
        } catch (_: OutOfMemoryError) {
            EventLog.log(TAG, "Not enough memory to make a copy of a picture; skipped")
            return false
        } catch (_: Exception) {
            return false
        } finally {
            try { if (small != null && small !== big) small.recycle() } catch (_: Exception) {}
            try { big?.recycle() } catch (_: Exception) {}
        }
    }

    /** Written to a file of its own and then renamed, so a half-written picture is never read. False when it couldn't be saved. */
    private fun writeJpeg(bmp: Bitmap, target: File, quality: Int): Boolean {
        val tmp = File(target.parentFile, target.name + "." + System.nanoTime() + ".tmp")
        return try {
            FileOutputStream(tmp).use { out ->
                if (!bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)) throw IOException("compress failed")
            }
            if (tmp.renameTo(target)) {
                true
            } else {
                tmp.delete()
                false
            }
        } catch (_: Exception) {
            try { tmp.delete() } catch (_: Exception) {}
            false
        }
    }
}
