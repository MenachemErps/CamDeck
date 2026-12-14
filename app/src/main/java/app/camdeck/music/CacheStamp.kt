package app.camdeck.music

/**
 * What a saved network song looked like on the share when it was saved: its size and last-changed time (review MC-1). Pure, so
 * it is unit tested (CacheStampTest).
 *
 * The saved copy is played straight from the tablet (no network). Afterwards, at most every [CHECK_EVERY_MS] for each song and
 * only once the cameras are settled, the share is asked once for the file's size and time; when either changed, the saved copy
 * is deleted and the next play fetches the new file. A song saved before this change has no stamp: then only the size is compared.
 */
object CacheStamp {
    const val CHECK_EVERY_MS = 6 * 3_600_000L

    data class Stamp(val size: Long, val modified: Long)

    fun format(s: Stamp): String = "${s.size},${s.modified}"

    fun parse(text: String?): Stamp? {
        val p = text?.trim()?.split(',') ?: return null
        if (p.size != 2) return null
        val size = p[0].toLongOrNull() ?: return null
        val mod = p[1].toLongOrNull() ?: return null
        return Stamp(size, mod)
    }

    /**
     * True when the file on the share is no longer the one that was saved. [saved] null = an older copy without a stamp, judged by
     * [cachedLength]. An unknown time (-1 or 0) on either side is not compared.
     */
    fun stale(saved: Stamp?, cachedLength: Long, remote: Stamp): Boolean {
        if (saved == null) return remote.size != cachedLength
        if (saved.size != remote.size) return true
        return saved.modified > 0 && remote.modified > 0 && saved.modified != remote.modified
    }

    fun due(lastCheck: Long?, now: Long): Boolean = lastCheck == null || now - lastCheck >= CHECK_EVERY_MS || now < lastCheck
}
