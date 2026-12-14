package app.camdeck.info

import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * Rules for the invitation photo (review IS-2 and IS-3). No Android in here, so they are unit tested (InvitePhotoRulesTest).
 *
 *  - IS-2: the picked file was read whole before anything checked it, so a large video picked by mistake could fill the tablet's
 *    memory. Now its size is asked first and a file over [MAX_BYTES] is refused; when the size isn't known, reading stops at the limit.
 *  - IS-3: unsaved invitation photos are cleaned up an hour after they were made, when the next scan starts. A draft still open in
 *    the editor (left open over an hour, then a second scan) lost its photo. Photos of drafts from the last [DRAFT_KEEP_MS] are kept.
 */
object InvitePhotoRules {
    const val MAX_BYTES = 40L * 1024 * 1024
    const val ORPHAN_AGE_MS = 3_600_000L
    const val DRAFT_KEEP_MS = 24 * 3_600_000L
    const val MAX_DRAFTS = 5
    const val TOO_BIG = "This file is larger than 40 MB. Pick a photo or a screenshot of the invitation instead."

    /** True when the size the picker reported is over the limit. An unknown size is checked while reading ([readAtMost]). */
    fun tooBig(size: Long?): Boolean = size != null && size > MAX_BYTES

    /** Reads [input] whole, or returns null as soon as it is longer than [max] bytes. Never holds more than [max] + one buffer. */
    fun readAtMost(input: InputStream, max: Long = MAX_BYTES): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > max) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** Drafts still worth protecting: made within [DRAFT_KEEP_MS], newest [MAX_DRAFTS]. */
    fun liveDrafts(drafts: Map<String, Long>, now: Long): Set<String> =
        drafts.entries.filter { now - it.value in 0 until DRAFT_KEEP_MS }.sortedByDescending { it.value }.take(MAX_DRAFTS).map { it.key }.toSet()

    /** A stored photo is deleted when no event uses it, it isn't an open draft's, and it is over an hour old. */
    fun shouldDelete(path: String, lastModified: Long, now: Long, used: Set<String>, openDrafts: Set<String>): Boolean =
        path !in used && path !in openDrafts && lastModified < now - ORPHAN_AGE_MS
}
