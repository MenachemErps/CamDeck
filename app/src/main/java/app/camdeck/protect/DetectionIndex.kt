package app.camdeck.protect

import org.json.JSONArray
import org.json.JSONObject

/** One saved detection: what the strip needs, without the picture itself (that is a small file next to the index). */
data class SavedDetection(
    val id: String,
    val cameraId: String,
    val cameraName: String,
    val label: String,
    val person: Boolean,
    val at: Long,
    /** A picture file was saved for it. Without one, a placeholder shows after a restart. */
    val picture: Boolean,
)

/**
 * The list of saved detections as text, and the rules for what is kept. Pure (no Android), so it is unit tested.
 * Reading never throws: anything unreadable gives an empty list or skips that one row.
 */
object DetectionIndex {
    const val VERSION = 1
    const val INDEX_NAME = "index.json"

    /** At most this many are kept in all (the strip itself shows at most 12 per source). */
    const val MAX_ITEMS = 24

    /** An index file bigger than this is ignored: it was not written by this code. */
    const val MAX_INDEX_BYTES = 200_000L

    /** A name that is safe as a file name, whatever the id contains. Empty when nothing usable is left. */
    fun fileName(id: String): String =
        id.filter { (it in 'a'..'z') || (it in 'A'..'Z') || (it in '0'..'9') || it == '-' || it == '_' }.take(64)

    /** Detections older than this (epoch ms) are dropped: the same "keep for" time the strip uses (10 minutes to 4 hours). */
    fun windowStart(nowMs: Long, keepMinutes: Int): Long = nowMs - keepMinutes.coerceIn(10, 240) * 60_000L

    fun encode(items: List<SavedDetection>): String {
        val a = JSONArray()
        items.forEach { d ->
            a.put(
                JSONObject().put("id", d.id).put("cam", d.cameraId).put("name", d.cameraName).put("label", d.label)
                    .put("person", d.person).put("at", d.at).put("pic", d.picture)
            )
        }
        return JSONObject().put("v", VERSION).put("items", a).toString()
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
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** The newest [max] that are still within the keep time, newest first, one per id. */
    fun keep(items: List<SavedDetection>, nowMs: Long, keepMinutes: Int, max: Int = MAX_ITEMS): List<SavedDetection> {
        val start = windowStart(nowMs, keepMinutes)
        return items.filter { it.at >= start }.sortedByDescending { it.at }.distinctBy { it.id }.take(max)
    }

    /** Names in the folder that nothing refers to any more (aged out, replaced, half-written): to be deleted. */
    fun orphans(present: Collection<String>, kept: List<SavedDetection>): List<String> {
        val wanted = HashSet<String>()
        wanted += INDEX_NAME
        kept.filter { it.picture }.forEach { wanted += fileName(it.id) + ".jpg" }
        return present.filter { it !in wanted }
    }
}
