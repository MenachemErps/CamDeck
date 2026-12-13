package app.camdeck.protect

import org.json.JSONArray
import org.json.JSONObject

/**
 * One saved detection: what the strip needs, without the picture itself (that is a small file next to the index). [focus] is the part of
 * the picture the small thumbnail shows (the movement found on this tablet, with room around it), or null for the whole picture.
 */
data class SavedDetection(
    val id: String,
    val cameraId: String,
    val cameraName: String,
    val label: String,
    val person: Boolean,
    val at: Long,
    /** A picture file was saved for it. Without one, a placeholder shows after a restart. */
    val picture: Boolean,
    val focus: Focus? = null,
)

/**
 * The list of saved detections as text, and the rules for what is kept. Pure (no Android), so it is unit tested.
 * Reading never throws: anything unreadable gives an empty list or skips that one row.
 *
 * How many are kept: each camera's strip shows at most "Most shown at once" detections (2 to 30, [DetectionLimits]), so each camera keeps
 * that many plus 2 to spare ([perCamera]), the newest ones; a few more than that is never useful after a restart. Never more than
 * [ABS_MAX] in all, however many cameras there are. At roughly 40 to 120 KB a picture that is at most about 5 to 15 MB of storage (an
 * estimate, not measured on the tablet).
 */
object DetectionIndex {
    const val VERSION = 1
    const val INDEX_NAME = "index.json"

    /** Never more than this in all. */
    const val ABS_MAX = 120

    /** An index file bigger than this is ignored: it was not written by this code. (120 rows are about 40 KB.) */
    const val MAX_INDEX_BYTES = 200_000L

    /** How many one camera keeps: what its strip can show (the setting is 2 to 30) plus 2 to spare. */
    fun perCamera(maxShown: Int): Int = DetectionLimits.clampShown(maxShown) + 2

    /** A name that is safe as a file name, whatever the id contains. Empty when nothing usable is left. */
    fun fileName(id: String): String =
        id.filter { (it in 'a'..'z') || (it in 'A'..'Z') || (it in '0'..'9') || it == '-' || it == '_' }.take(64)

    /** Detections older than this (epoch ms) are dropped: the same "keep for" time the strip uses (10 minutes to 24 hours). */
    fun windowStart(nowMs: Long, keepMinutes: Int): Long = nowMs - DetectionLimits.keepMs(keepMinutes)

    fun encode(items: List<SavedDetection>): String {
        val a = JSONArray()
        items.forEach { d ->
            val o = JSONObject().put("id", d.id).put("cam", d.cameraId).put("name", d.cameraName).put("label", d.label)
                .put("person", d.person).put("at", d.at).put("pic", d.picture)
            d.focus?.let { f ->
                o.put("f", JSONArray().put(f.x1.toDouble()).put(f.y1.toDouble()).put(f.x2.toDouble()).put(f.y2.toDouble()))
            }
            a.put(o)
        }
        return JSONObject().put("v", VERSION).put("items", a).toString()
    }

    /** The part of the picture saved under "f", or null when it is missing or isn't a real part of a picture. */
    private fun focusOf(x: JSONObject): Focus? {
        val a = x.optJSONArray("f") ?: return null
        if (a.length() != 4) return null
        return Focus.of(
            a.optDouble(0, -1.0).toFloat(), a.optDouble(1, -1.0).toFloat(),
            a.optDouble(2, -1.0).toFloat(), a.optDouble(3, -1.0).toFloat(),
        )
    }

    fun decode(text: String?): List<SavedDetection> {
        if (text.isNullOrBlank()) return emptyList()
        return try {
            val o = JSONObject(text)
            if (o.optInt("v", 0) != VERSION) return emptyList()
            val a = o.optJSONArray("items") ?: return emptyList()
            val out = ArrayList<SavedDetection>()
            for (i in 0 until a.length()) {
                val x = a.optJSONObject(i) ?: continue
                val id = x.optString("id")
                val at = x.optLong("at", 0L)
                if (fileName(id).isEmpty() || at <= 0L) continue
                out += SavedDetection(
                    id = id,
                    cameraId = x.optString("cam"),
                    cameraName = x.optString("name"),
                    label = x.optString("label").ifBlank { "Motion" },
                    person = x.optBoolean("person"),
                    at = at,
                    picture = x.optBoolean("pic"),
                    focus = focusOf(x),
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * The newest [perCamera] of every camera, then the newest [max] of those, newest first. [items] must already be free of repeats.
     * A busy camera can't crowd out a quiet one.
     */
    fun <T> newestPerCamera(items: List<T>, perCamera: Int, max: Int, cameraOf: (T) -> String, atOf: (T) -> Long): List<T> =
        items.sortedByDescending(atOf).groupBy(cameraOf).values
            .flatMap { it.take(perCamera.coerceAtLeast(1)) }
            .sortedByDescending(atOf).take(max.coerceAtLeast(1))

    /** The saved ones still within the keep time and the per-camera limit, newest first, one per id. */
    fun keep(items: List<SavedDetection>, nowMs: Long, keepMinutes: Int, perCamera: Int, max: Int = ABS_MAX): List<SavedDetection> {
        val start = windowStart(nowMs, keepMinutes)
        val fresh = items.filter { it.at >= start }.sortedByDescending { it.at }.distinctBy { it.id }
        return newestPerCamera(fresh, perCamera, max, { it.cameraId }, { it.at })
    }

    /** Names in the folder that nothing refers to any more (aged out, replaced, half-written): to be deleted. */
    fun orphans(present: Collection<String>, kept: List<SavedDetection>): List<String> {
        val wanted = HashSet<String>()
        wanted += INDEX_NAME
        kept.filter { it.picture }.forEach { wanted += fileName(it.id) + ".jpg" }
        return present.filter { it !in wanted }
    }
}
