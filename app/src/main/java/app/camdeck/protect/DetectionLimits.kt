package app.camdeck.protect

/**
 * The limits of the detection strip, in one place so the strip, the live list, the saved copy and the settings can't disagree. Pure (no
 * Android), so it is unit tested.
 *
 *  - **How many are shown**: 2 to [MAX_SHOWN] (30) per camera ("Most shown at once").
 *  - **How long they are kept**: [MIN_KEEP_MIN] minutes to [MAX_KEEP_MIN] (24 hours).
 *  - **What that costs**: pictures held in memory are bounded by [MEMORY_BUDGET_BYTES] ([DetectionBudget] drops the oldest ones first) and by
 *    a count per camera ([rawPerCamera]) and in all ([MAX_KEPT_ALL]); pictures saved to storage are bounded by [DetectionIndex.ABS_MAX] and
 *    by the per-camera count there. So a long keep time or many cameras can never grow either without limit.
 */
object DetectionLimits {
    const val MIN_SHOWN = 2
    const val MAX_SHOWN = 30
    const val MIN_KEEP_MIN = 10
    const val MAX_KEEP_MIN = 24 * 60

    /** Most pictures of UniFi detections held in memory at once (the tablet's own detections are bounded by count, see LocalMotion). */
    const val MEMORY_BUDGET_BYTES = 48L * 1024 * 1024

    /** Most UniFi detections held in memory in all, whatever the number of cameras. */
    const val MAX_KEPT_ALL = 120

    /** Per camera, the number held in memory is twice what the strip shows (an event can come in twos and threes), within these. */
    const val MIN_RAW = 12
    const val MAX_RAW = 60

    /** The choices for "Keep each detection for", in minutes. A saved value that isn't one of them is added to the list when it is shown. */
    val KEEP_CHOICES: List<Int> = listOf(30, 60, 120, 240, 480, 720, 1440)

    fun clampShown(n: Int): Int = n.coerceIn(MIN_SHOWN, MAX_SHOWN)

    fun clampKeep(minutes: Int): Int = minutes.coerceIn(MIN_KEEP_MIN, MAX_KEEP_MIN)

    /** The keep time in milliseconds, held to its range. */
    fun keepMs(minutes: Int): Long = clampKeep(minutes) * 60_000L

    /** How many detections of one camera are held in memory for a strip that shows [maxShown]. */
    fun rawPerCamera(maxShown: Int): Int = (clampShown(maxShown) * 2).coerceIn(MIN_RAW, MAX_RAW)

    /** The keep-time choices, with [current] among them (sorted, once each). */
    fun keepChoices(current: Int): List<Int> = (KEEP_CHOICES + clampKeep(current)).distinct().sorted()

    /** "30 min", "90 min", "1 h", "24 h". */
    fun keepLabel(minutes: Int): String = if (minutes >= 60 && minutes % 60 == 0) "${minutes / 60} h" else "$minutes min"
}

/**
 * Keeps what is in memory within a number of bytes by dropping the **oldest** pictures first. Pure, so it is unit tested.
 *
 *  - The newest picture is always kept, even if it alone is over the budget (there is always something to show).
 *  - Strictly oldest first: once one picture doesn't fit, no older picture is kept either, so the list never has gaps (a smaller, older
 *    one squeezed in after a bigger, newer one was dropped).
 *  - An item with no picture (0 bytes: still loading, or failed) costs nothing and is always kept; the counts elsewhere bound those.
 *  - The result keeps the order of [items].
 */
object DetectionBudget {
    fun <T> trim(items: List<T>, budget: Long, bytesOf: (T) -> Long, atOf: (T) -> Long): List<T> {
        if (items.size < 2) return items
        val keep = BooleanArray(items.size)
        var used = 0L
        var any = false
        var full = false
        for (i in items.indices.sortedByDescending { atOf(items[it]) }) {
            val b = bytesOf(items[i]).coerceAtLeast(0L)
            if (b == 0L) {
                keep[i] = true
            } else if (!full) {
                if (!any || used + b <= budget) {
                    keep[i] = true
                    used += b
                    any = true
                } else {
                    full = true
                }
            }
        }
        return if (keep.all { it }) items else items.filterIndexed { i, _ -> keep[i] }
    }
}
