package app.camdeck.info

import kotlin.math.ceil

/**
 * The pure rules for playing Immich videos in the photo viewer: what a video's length text means, which server answers are
 * accepted as a video, and the time text the player shows. No Android classes, so they are unit tested ([VideoRulesTest]).
 *
 * Videos have no length or size limit: they are streamed from Immich while they play and never saved on the tablet, so there is
 * nothing to fill up. Only the picture (a small snapshot) is kept.
 */
object VideoRules {
    /**
     * Immich's "duration" text ("0:00:12.345000", "00:12", "12.5") in whole seconds, rounded up. 0 when it is missing,
     * "null", unreadable or zero (a picture has no length; a video with an unknown length just shows "Video" without a time).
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

    /** A server answer that says it is something other than a video (an error page, JSON) is refused. No type at all is accepted. */
    fun looksLikeVideo(contentType: String?): Boolean {
        val t = contentType?.trim()?.lowercase().orEmpty()
        if (t.isEmpty()) return true
        return t.startsWith("video/") || t.startsWith("application/octet-stream")
    }

    /** Why a video isn't shown: the one-line [note] for the viewer, and whether the same answer is expected next time ([remember]). */
    class Problem(val note: String, val remember: Boolean)

    /**
     * The wording for a video that can't be played. [httpCode] is Immich's answer when there was one (null otherwise),
     * [networkTrouble] is true for a lost or timed-out connection, and [errorName] names any other player error. Only a problem
     * that will happen again (a format the tablet can't decode, or an unusable player) is worth [Problem.remember]ing; a wrong key,
     * a missing video or trouble with the network may be different on the next tap, so those can be tried again.
     */
    fun problem(httpCode: Int?, networkTrouble: Boolean, errorName: String): Problem = when {
        httpCode == 401 || httpCode == 403 ->
            Problem("Immich wouldn't send this video (the API key needs the asset.view permission).", false)
        httpCode == 404 -> Problem("Immich has no playable copy of this video.", false)
        httpCode != null && httpCode in 300..399 ->
            Problem("Immich sent this video request somewhere else, so only its picture is shown.", false)
        httpCode != null ->
            Problem("Immich couldn't send this video (error $httpCode), so only its picture is shown. Tap play to try again.", false)
        networkTrouble ->
            Problem("The connection to Immich was lost, so only the picture is shown. Tap play to try again.", false)
        else -> Problem("This tablet couldn't play this video ($errorName), so only its picture is shown.", true)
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
