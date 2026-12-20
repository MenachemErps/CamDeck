package app.camdeck.info

import kotlin.math.ceil

/**
 * The pure rules for playing Immich videos in the photo viewer: what a video's length text means, which videos are
 * saved on the tablet, and the time text the player shows. No Android classes, so they are unit tested ([VideoRulesTest]).
 *
 * A video is only ever saved when it is short ([MAX_SECONDS]) and small ([MAX_BYTES]); all saved videos together stay
 * under [BUDGET_BYTES]. The size is read from the server's answer before the video is downloaded, and again while it is
 * being written, so a video that is too big is dropped without filling the tablet.
 */
object VideoRules {
    /** Longest video that is saved and played. Longer ones keep showing their still picture. */
    const val MAX_SECONDS = 300

    /** Largest single video file that is saved. */
    const val MAX_BYTES = 600L * 1024 * 1024

    /** All saved videos together, separate from the 300 MiB still-picture cache. */
    const val BUDGET_BYTES = 1024L * 1024 * 1024

    /** Leave room for the tablet and its other features even when a video is large. */
    const val FREE_RESERVE_BYTES = 256L * 1024 * 1024

    enum class Verdict { OK, TOO_BIG, NO_ROOM }

    /**
     * Immich's "duration" text ("0:00:12.345000", "00:12", "12.5") in whole seconds, rounded up. 0 when it is missing,
     * "null", unreadable or zero (a picture has no length; a video with an unknown length is judged by its size instead).
     */
    fun parseDuration(text: String?): Int {
        val t = text?.trim().orEmpty()
        if (t.isEmpty() || t == "null") return 0
        val parts = t.split(':')
        if (parts.size > 3) return 0
        val nums = parts.map { it.trim().toDoubleOrNull() ?: return 0 }
        if (nums.any { it < 0.0 || it.isNaN() || it.isInfinite() }) return 0
        val seconds = when (nums.size) {
            3 -> nums[0] * 3600 + nums[1] * 60 + nums[2]
            2 -> nums[0] * 60 + nums[1]
            else -> nums[0]
        }
        return ceil(seconds).coerceIn(0.0, 1_000_000.0).toInt()
    }

    /** True when a video of [seconds] may be saved. 0 means unknown and passes; the size limit decides then. */
    fun lengthOk(seconds: Int): Boolean = seconds in 0..MAX_SECONDS

    /** Revisit the same list after a duration or storage policy change instead of trusting an old preload marker. */
    fun preloadMarker(listMarker: String): String = "$listMarker|$MAX_SECONDS|$MAX_BYTES|$BUDGET_BYTES|$FREE_RESERVE_BYTES"

    /**
     * [size] bytes of one video (the announced size, or how much has been written so far) against the limits, with
     * [usedByOthers] bytes of other videos already saved. A size of 0 or less (not announced) is OK until bytes arrive.
     */
    fun verdict(size: Long, usedByOthers: Long): Verdict = when {
        size > MAX_BYTES -> Verdict.TOO_BIG
        size > 0 && usedByOthers > BUDGET_BYTES - size -> Verdict.NO_ROOM
        else -> Verdict.OK
    }

    /** Whether the file or next chunk can be written without using the reserved free disk space. */
    fun fitsFreeSpace(nextBytes: Long, usableBytes: Long): Boolean =
        usableBytes >= FREE_RESERVE_BYTES && nextBytes.coerceAtLeast(0L) <= usableBytes - FREE_RESERVE_BYTES

    /** A server answer that says it is something other than a video (an error page, JSON) is refused. No type at all is accepted. */
    fun looksLikeVideo(contentType: String?): Boolean {
        val t = contentType?.trim()?.lowercase().orEmpty()
        if (t.isEmpty()) return true
        return t.startsWith("video/") || t.startsWith("application/octet-stream")
    }

    /** "0:07", "1:05", "1:02:03" for the player's time text. Anything negative or unknown shows "0:00". */
    fun clock(ms: Long): String {
        val total = if (ms <= 0) 0L else ms / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        val mm = m.toString().padStart(2, '0')
        val ss = s.toString().padStart(2, '0')
        return if (h > 0) "$h:$mm:$ss" else "$m:$ss"
    }
}
