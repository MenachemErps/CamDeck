package app.camdeck.motion

/**
 * The numbers and the two small decisions behind "Get a picture now" in the zone and line editor (Settings \u2192 Cameras \u2192 Movement
 * detection on this tablet). Pure (no Android), so it is unit tested. The part that opens the camera is `ui/MotionPictureGrab.kt`.
 */
object PictureGrabRules {
    /** Width of the picture that is taken, the same as the one the detector saves for the editor. */
    const val WIDTH = 480

    /** The camera has this long to give its first picture before the attempt is given up. */
    const val TOTAL_MS = 25_000L

    /** Once pictures are arriving, wait this long before taking one, so the first frame isn't a half-drawn one. */
    const val SETTLE_MS = 700L

    /** How often the camera is looked at while waiting. */
    const val POLL_MS = 500L

    /** A picture whose average brightness (0..255) is below this is treated as black: a video surface that hasn't been drawn yet. */
    const val BLACK_BELOW = 2.0

    /** True for a picture that is (almost) all black, or has no pixels. Looks at every fifth pixel, which is plenty to tell. */
    fun isBlack(luma: IntArray): Boolean {
        if (luma.isEmpty()) return true
        var sum = 0L
        var n = 0
        var i = 0
        while (i < luma.size) {
            sum += luma[i]
            n++
            i += 5
        }
        return sum.toDouble() / n < BLACK_BELOW
    }

    /** What to say when no picture came in time; [last] is what the camera was doing at the end ("connecting", "no picture yet" ...). */
    fun timeoutText(seconds: Long, last: String): String {
        val why = last.trim()
        return "The camera didn't give a picture in $seconds seconds" + (if (why.isEmpty()) "" else " ($why)") + "."
    }
}
