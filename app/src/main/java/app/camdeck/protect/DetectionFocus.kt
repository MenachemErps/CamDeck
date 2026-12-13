package app.camdeck.protect

/** A part of a detection's picture, as fractions of it (0 = left / top, 1 = right / bottom). */
data class Focus(val x1: Float, val y1: Float, val x2: Float, val y2: Float) {
    companion object {
        /** Null for anything that isn't a real part of a picture: not a number, outside 0..1, or smaller than 5% either way. */
        fun of(x1: Float, y1: Float, x2: Float, y2: Float): Focus? {
            val v = floatArrayOf(x1, y1, x2, y2)
            if (v.any { it.isNaN() || it.isInfinite() || it < 0f || it > 1f }) return null
            if (x2 - x1 < 0.05f || y2 - y1 < 0.05f) return null
            return Focus(x1, y1, x2, y2)
        }
    }
}

/**
 * Which part of its picture the small thumbnail of a detection shows (the movement, with room around it), by detection id. Kept
 * beside the detection list instead of inside [Detection] so the UniFi code is untouched. Bounded (the newest [MAX] ids: enough for the
 * tablet's own detections of every camera at 30 shown each), saved with the other saved detections ([DetectionStore]) and gone when they
 * are. Never throws.
 */
object DetectionFocus {
    private const val MAX = 128
    private val map = LinkedHashMap<String, Focus>()

    @Synchronized
    fun put(id: String, f: Focus?) {
        if (f == null) return
        map.remove(id)
        map[id] = f
        while (map.size > MAX) {
            val oldest = map.keys.first()
            map.remove(oldest)
        }
    }

    @Synchronized
    fun of(id: String): Focus? = map[id]

    @Synchronized
    fun remove(id: String) {
        map.remove(id)
    }

    @Synchronized
    fun clear() {
        map.clear()
    }
}
