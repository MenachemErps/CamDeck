package app.camdeck.music

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/**
 * Album covers kept on the tablet, so covers of Zemer and network music survive a restart and still show with no internet.
 *
 * Before, covers were only held in memory: every restart downloaded them again, and with no connection the tiles showed a bare note
 * symbol. Now a cover is saved once per album (a JPEG of at most [MAX_PX] pixels, about 40 KB) in the app's private storage, and read
 * from there first. When the folder grows past [MAX_BYTES] the covers that were shown least recently are deleted first.
 *
 * Each save writes its own temporary file, so two screens saving the same album's cover at once can't mix their bytes into a
 * broken picture.
 *
 * [trimPlan] and [fileName] have no Android in them, so they can be tested.
 */
object ArtDiskCache {
    /** The longest side of a saved cover. */
    const val MAX_PX = 480

    /** The most storage the covers may use. */
    const val MAX_BYTES = 150L * 1024L * 1024L

    class Entry(val name: String, val size: Long, val lastUsed: Long)

    /** The file names to delete, least recently used first, until what is left fits in [maxBytes]. Nothing when it already fits. */
    fun trimPlan(entries: List<Entry>, maxBytes: Long): List<String> {
        var total = entries.sumOf { it.size }
        if (total <= maxBytes) return emptyList()
        val out = ArrayList<String>()
        for (e in entries.sortedBy { it.lastUsed }) {
            if (total <= maxBytes) break
            out += e.name
            total -= e.size
        }
        return out
    }

    /** The same name for the same album key, whatever its sign. */
    fun fileName(key: Long): String = "a" + java.lang.Long.toHexString(key) + ".jpg"

    private val saves = AtomicInteger()
    private val tmpIds = AtomicInteger()

    private fun dir(context: Context): File = File(context.filesDir, "covers").also { it.mkdirs() }

    /** The saved cover of the album [key], at most [px] pixels on its longest side, or null when there is none. */
    fun load(context: Context, key: Long, px: Int): Bitmap? = try {
        val f = File(dir(context), fileName(key))
        if (!f.isFile || f.length() == 0L) {
            null
        } else {
            val now = System.currentTimeMillis()
            // "Shown just now": the least recently shown cover is the first to go when the folder is full.
            if (now - f.lastModified() > 3_600_000L) f.setLastModified(now)
            BitmapFactory.decodeFile(f.path)?.let { fitTo(it, px) }
        }
    } catch (_: Throwable) {
        null
    }

    /** Saves [bmp] as the cover of the album [key]. Does nothing when it can't be written. */
    fun save(context: Context, key: Long, bmp: Bitmap) {
        var tmp: File? = null
        try {
            val soft: Bitmap = if (bmp.config == Bitmap.Config.HARDWARE) {
                bmp.copy(Bitmap.Config.ARGB_8888, false) ?: return
            } else {
                bmp
            }
            val small = fitTo(soft, MAX_PX)
            val d = dir(context)
            val f = File(d, fileName(key))
            val t = File(d, f.name + "." + tmpIds.incrementAndGet() + ".tmp")
            tmp = t
            val ok = FileOutputStream(t).use { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            if (!ok || t.length() == 0L || !t.renameTo(f)) {
                t.delete()
                return
            }
            tmp = null
            if (saves.incrementAndGet() % 20 == 1) trim(d)
        } catch (_: Throwable) {
            try { tmp?.delete() } catch (_: Throwable) {}
        }
    }

    /** [b] scaled down so its longest side is [px], or [b] itself when it is already that small. */
    fun fitTo(b: Bitmap, px: Int): Bitmap {
        val longest = maxOf(b.width, b.height)
        if (px <= 0 || longest <= px) return b
        val soft = if (b.config == Bitmap.Config.HARDWARE) (b.copy(Bitmap.Config.ARGB_8888, false) ?: return b) else b
        val s = px.toFloat() / longest
        return Bitmap.createScaledBitmap(
            soft, (soft.width * s).roundToInt().coerceAtLeast(1), (soft.height * s).roundToInt().coerceAtLeast(1), true
        )
    }

    /** Deletes leftovers and, when the folder is too big, the least recently shown covers. Temporary files younger than a minute
     *  may belong to a save in progress, so they stay. */
    private fun trim(d: File) {
        val files = d.listFiles().orEmpty()
        val now = System.currentTimeMillis()
        files.filter { it.name.endsWith(".tmp") && now - it.lastModified() > 60_000L }.forEach { it.delete() }
        val entries = files.filter { it.name.endsWith(".jpg") }.map { Entry(it.name, it.length(), it.lastModified()) }
        for (name in trimPlan(entries, MAX_BYTES)) File(d, name).delete()
    }
}
