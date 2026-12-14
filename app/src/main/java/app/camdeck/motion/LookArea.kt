package app.camdeck.motion

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Which part of a movement picture ML Kit is shown when it names what moved (Settings \u2192 Cameras \u2192 What moved). Pure (no Android), so
 * it is unit tested.
 *
 * Why: ML Kit's image labeling names everything in the picture it is given, not only the thing that moved. The zoom part around the movement
 * ([CropMath]) is padded and is never smaller than 40% of the picture, and with no zoom part the whole picture is looked at, so on a street a
 * person walking up to the door came back as "Car" because a parked car or the road was in the same picture. Now only the camera's
 * **look area** is shown: the boxes drawn for it under Movement detection (green), or the detection zones when no look area is drawn, or the
 * whole picture when neither is. Everything outside it is painted [GREY], so ML Kit can't see it.
 *
 *  1. [plan]: the part to cut out is the zoom part cut down to the box around the look area (so the picture ML Kit gets isn't mostly grey), and
 *     the look-area boxes inside that part, as fractions of it. When the look area and the zoom part don't meet at all, the look is skipped
 *     ([Plan.skip]): the movement was outside what may be looked at, and the detection is kept as plain Motion, as for any look that can't be done.
 *  2. [mask]: paints every pixel outside the boxes grey and counts what is left.
 *  3. [worthLooking]: a piece too small, or with almost nothing left visible, is not looked at (kept as plain Motion).
 */
object LookArea {
    /** What ML Kit sees in place of everything outside the look area: a flat mid grey, which it doesn't take for anything. */
    const val GREY: Int = -0x7f7f80 // 0xFF808080

    /** The smallest piece, in pixels on either side, worth showing to ML Kit. */
    const val MIN_SIDE_PX = 24

    /** At least this share of the piece has to be left visible after the grey is painted. */
    const val MIN_VISIBLE_SHARE = 0.02f

    /**
     * [region]: x1, y1, x2, y2 as fractions of the whole picture, or null for the whole picture. [boxes]: the look area inside [region], as
     * fractions of the region; empty means nothing is painted grey. [skip]: don't look at all.
     */
    class Plan(val region: FloatArray?, val boxes: List<MotionZone>, val skip: Boolean)

    /** [focus]: the zoom part (x1, y1, x2, y2 as fractions of the picture) or null for the whole picture. [area]: the look area; empty means all of it. */
    fun plan(focus: FloatArray?, area: List<MotionZone>): Plan {
        val f = cleanFocus(focus)
        val clipped = ArrayList<FloatArray>()
        for (z in area) {
            val x1 = max(min(z.x1, z.x2).coerceIn(0f, 1f), f[0])
            val y1 = max(min(z.y1, z.y2).coerceIn(0f, 1f), f[1])
            val x2 = min(max(z.x1, z.x2).coerceIn(0f, 1f), f[2])
            val y2 = min(max(z.y1, z.y2).coerceIn(0f, 1f), f[3])
            if (x2 > x1 && y2 > y1) clipped += floatArrayOf(x1, y1, x2, y2)
        }
        if (area.none { validBox(it) }) return Plan(focus?.let { f }, emptyList(), false)
        if (clipped.isEmpty()) return Plan(null, emptyList(), true)
        var rx1 = 1f
        var ry1 = 1f
        var rx2 = 0f
        var ry2 = 0f
        for (c in clipped) {
            rx1 = min(rx1, c[0]); ry1 = min(ry1, c[1]); rx2 = max(rx2, c[2]); ry2 = max(ry2, c[3])
        }
        val rw = rx2 - rx1
        val rh = ry2 - ry1
        val boxes = clipped.map { c ->
            MotionZone(
                ((c[0] - rx1) / rw).coerceIn(0f, 1f), ((c[1] - ry1) / rh).coerceIn(0f, 1f),
                ((c[2] - rx1) / rw).coerceIn(0f, 1f), ((c[3] - ry1) / rh).coerceIn(0f, 1f),
            )
        }
        val whole = rx1 <= 0f && ry1 <= 0f && rx2 >= 1f && ry2 >= 1f
        return Plan(if (whole) null else floatArrayOf(rx1, ry1, rx2, ry2), boxes, false)
    }

    /**
     * Paints every pixel of [pixels] ([w] x [h], row by row) that is outside all of [boxes] (fractions of the piece) [GREY] and returns how many
     * were left as they were. Empty [boxes] paints nothing. A box edge that falls inside a pixel keeps that pixel.
     */
    fun mask(pixels: IntArray, w: Int, h: Int, boxes: List<MotionZone>): Int {
        if (w <= 0 || h <= 0 || pixels.size < w * h) return 0
        if (boxes.isEmpty()) return w * h
        val n = boxes.size
        val r = IntArray(n * 4)
        for (i in 0 until n) {
            val b = boxes[i]
            r[i * 4] = floor(b.x1.coerceIn(0f, 1f) * w).toInt().coerceIn(0, w)
            r[i * 4 + 1] = floor(b.y1.coerceIn(0f, 1f) * h).toInt().coerceIn(0, h)
            r[i * 4 + 2] = ceil(b.x2.coerceIn(0f, 1f) * w).toInt().coerceIn(0, w)
            r[i * 4 + 3] = ceil(b.y2.coerceIn(0f, 1f) * h).toInt().coerceIn(0, h)
        }
        var visible = 0
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var inside = false
                var i = 0
                while (i < n) {
                    val k = i * 4
                    if (x >= r[k] && x < r[k + 2] && y >= r[k + 1] && y < r[k + 3]) {
                        inside = true
                        break
                    }
                    i++
                }
                if (inside) visible++ else pixels[row + x] = GREY
            }
        }
        return visible
    }

    /** Whether a [w] x [h] piece with [visible] pixels left after [mask] is worth showing to ML Kit. */
    fun worthLooking(visible: Int, w: Int, h: Int): Boolean {
        if (w < MIN_SIDE_PX || h < MIN_SIDE_PX) return false
        return visible >= max(1, (w.toLong() * h * MIN_VISIBLE_SHARE).toInt())
    }

    private fun validBox(z: MotionZone): Boolean {
        val x1 = min(z.x1, z.x2).coerceIn(0f, 1f)
        val x2 = max(z.x1, z.x2).coerceIn(0f, 1f)
        val y1 = min(z.y1, z.y2).coerceIn(0f, 1f)
        val y2 = max(z.y1, z.y2).coerceIn(0f, 1f)
        return x2 > x1 && y2 > y1
    }

    private fun cleanFocus(focus: FloatArray?): FloatArray {
        if (focus == null || focus.size < 4 || focus.any { it.isNaN() || it.isInfinite() }) return floatArrayOf(0f, 0f, 1f, 1f)
        val x1 = min(focus[0], focus[2]).coerceIn(0f, 1f)
        val y1 = min(focus[1], focus[3]).coerceIn(0f, 1f)
        val x2 = max(focus[0], focus[2]).coerceIn(0f, 1f)
        val y2 = max(focus[1], focus[3]).coerceIn(0f, 1f)
        if (x2 <= x1 || y2 <= y1) return floatArrayOf(0f, 0f, 1f, 1f)
        return floatArrayOf(x1, y1, x2, y2)
    }
}
