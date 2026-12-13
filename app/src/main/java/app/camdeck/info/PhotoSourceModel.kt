package app.camdeck.info

import org.json.JSONObject
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Random

/**
 * Where the photo card gets its pictures (Settings \u2192 Photos \u2192 Pictures from). Immich is how it always worked and stays the default;
 * the two folder sources do nothing at all unless chosen.
 */
enum class PhotoSource(val key: String) {
    IMMICH("immich"),
    NETWORK("network"),
    DEVICE("device");

    companion object {
        /** The source saved under [key]; anything unknown (or nothing saved yet) is [IMMICH]. */
        fun of(key: String?): PhotoSource = PhotoSource.entries.firstOrNull { it.key == key } ?: IMMICH
    }
}

/**
 * The choice and its details. [netShareId] is a share saved under Settings \u2192 Music (its login is kept there, so none is kept here);
 * [netPath] is a folder inside that share. [deviceUri] is a folder chosen with Android's folder picker; Android keeps the permission
 * to read it. [count] is how many pictures are in the daily set.
 */
data class PhotoSourceConfig(
    val source: PhotoSource = PhotoSource.IMMICH,
    val netShareId: String = "",
    val netPath: String = "",
    val deviceUri: String = "",
    val deviceName: String = "",
    val count: Int = DEFAULT_COUNT,
    val subfolders: Boolean = true,
) {
    /** What the list depends on. Part of the list's signature, so changing any of it builds a new list. Immich's stays as it always was. */
    fun tag(): String = when (source) {
        PhotoSource.IMMICH -> "immich"
        PhotoSource.NETWORK -> "net:$netShareId:$netPath:$subfolders:$count"
        PhotoSource.DEVICE -> "dev:$deviceUri:$subfolders:$count"
    }

    fun toJson(): String = JSONObject().put("source", source.key).put("share", netShareId).put("path", netPath)
        .put("uri", deviceUri).put("name", deviceName).put("count", count).put("sub", subfolders).toString()

    companion object {
        const val DEFAULT_COUNT = 30
        val COUNT_RANGE: IntRange = 10..60

        /** Reads saved text. Never throws: anything unreadable is the default (Immich). */
        fun fromJson(text: String?): PhotoSourceConfig {
            if (text.isNullOrBlank()) return PhotoSourceConfig()
            return try {
                val o = JSONObject(text)
                PhotoSourceConfig(
                    source = PhotoSource.of(o.optString("source")),
                    netShareId = o.optString("share"),
                    netPath = o.optString("path"),
                    deviceUri = o.optString("uri"),
                    deviceName = o.optString("name"),
                    count = o.optInt("count", DEFAULT_COUNT).coerceIn(COUNT_RANGE.first, COUNT_RANGE.last),
                    subfolders = o.optBoolean("sub", true),
                )
            } catch (_: Exception) {
                PhotoSourceConfig()
            }
        }
    }
}

/** Where one picture is read from, from its saved address. */
sealed class PhotoRef {
    /** A file on a saved network share: the share's id and the path inside it (backslashes). */
    class Net(val shareId: String, val path: String) : PhotoRef()

    /** A document in the folder chosen on this tablet: its address. */
    class Dev(val uri: String) : PhotoRef()
}

/**
 * The pure rules for folder photos: which files count, which folders are skipped, how a picture gets its id and its date, how the
 * daily set is chosen and how a picture is scaled and turned. No Android and no network, so it is unit tested.
 */
object PhotoFileRules {
    /** Only these are read: what Android's own decoder handles everywhere. */
    val IMAGE_EXT = setOf("jpg", "jpeg", "png", "webp")

    /** NAS housekeeping folders (recycle bins, thumbnail stores), never pictures to show. Compared lowercase. */
    private val SKIP_DIRS = setOf("@eadir", "#recycle", "@recycle", "#snapshot", "@tmp", "system volume information")

    private val EXIF_FORMAT = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")
    private val TAKEN_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")

    fun isImageName(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in IMAGE_EXT

    /** A folder that is hidden (starts with a dot or a dollar sign) or a NAS housekeeping folder. */
    fun skipDir(name: String): Boolean {
        val n = name.lowercase()
        return n.startsWith(".") || n.startsWith("$") || n in SKIP_DIRS
    }

    // ---- addresses and ids

    fun netRef(shareId: String, path: String): String = "n:$shareId:$path"

    /** Null for anything that isn't an address this code made. */
    fun parseRef(ref: String): PhotoRef? = when {
        ref.startsWith("n:") -> {
            val rest = ref.substring(2)
            val i = rest.indexOf(':')
            if (i <= 0 || i == rest.length - 1) null else PhotoRef.Net(rest.substring(0, i), rest.substring(i + 1))
        }
        ref.startsWith("d:") && ref.length > 2 -> PhotoRef.Dev(ref.substring(2))
        else -> null
    }

    /** A short name that is safe as a file name: "f" and 16 hex digits of a hash of the address. Immich's ids are longer, so they can't be confused. */
    fun idFor(ref: String): String {
        val d = MessageDigest.getInstance("SHA-256").digest(ref.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder("f")
        for (i in 0 until 8) sb.append(String.format("%02x", d[i].toInt() and 0xff))
        return sb.toString()
    }

    fun isFileId(id: String): Boolean = id.length == 17 && id[0] == 'f' && id.substring(1).all { it in '0'..'9' || it in 'a'..'f' }

    /** The last folder name before the file, for the line under the picture. */
    fun folderOf(path: String): String {
        val parts = path.replace('\\', '/').split('/').filter { it.isNotEmpty() }
        return if (parts.size >= 2) parts[parts.size - 2] else ""
    }

    // ---- the daily set

    /**
     * [n] of [items], the same ones all day: the order they were found in doesn't matter (they are sorted by [keyOf] first), and the
     * shuffle is seeded. A different [seed] (a new day, a changed setting) gives a different set. All of them, sorted, when there are
     * no more than [n].
     */
    fun <T> pick(items: List<T>, n: Int, seed: Long, keyOf: (T) -> String): List<T> {
        if (n <= 0 || items.isEmpty()) return emptyList()
        val sorted = items.sortedBy(keyOf)
        if (sorted.size <= n) return sorted
        val shuffled = sorted.toMutableList()
        java.util.Collections.shuffle(shuffled, Random(seed))
        return shuffled.take(n)
    }

    // ---- dates

    /** The camera's "date taken" ("2019:11:05 20:15:00"). Null when it isn't one, or the year is nonsense (a camera with no clock set). */
    fun parseExifDate(text: String?): LocalDateTime? {
        val t = text?.trim() ?: return null
        if (t.length < 19) return null
        return try {
            val dt = LocalDateTime.parse(t.substring(0, 19), EXIF_FORMAT)
            if (dt.year in 1971..2100) dt else null
        } catch (_: Exception) {
            null
        }
    }

    fun fromMillis(ms: Long, zone: ZoneId): LocalDateTime? = if (ms <= 0L) null else LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), zone)

    /** The form the photo list keeps ("2019-11-05T20:15:00"). */
    fun takenText(dt: LocalDateTime): String = TAKEN_FORMAT.format(dt)

    // ---- scaling and turning

    /** Degrees to turn a picture upright for an EXIF orientation. Mirrored orientations are rare and left as they are. */
    fun rotationFor(orientation: Int): Int = when (orientation) {
        3 -> 180
        6 -> 90
        8 -> 270
        else -> 0
    }

    /** The decoder's sample size (a power of two) that keeps the long side at or above [target]. */
    fun sampleFor(w: Int, h: Int, target: Int): Int {
        if (w <= 0 || h <= 0 || target <= 0) return 1
        var s = 1
        while (maxOf(w, h) / (s * 2) >= target) s *= 2
        return s
    }

    /** [w] by [h] scaled down (never up) so the long side is at most [max], keeping the shape. */
    fun fitSize(w: Int, h: Int, max: Int): Pair<Int, Int> {
        if (w <= 0 || h <= 0 || max <= 0) return w to h
        val long = maxOf(w, h)
        if (long <= max) return w to h
        val s = max.toDouble() / long
        return maxOf(1, Math.round(w * s).toInt()) to maxOf(1, Math.round(h * s).toInt())
    }
}
