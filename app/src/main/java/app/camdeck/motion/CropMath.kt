package app.camdeck.motion

import app.camdeck.protect.Focus
import kotlin.math.max

/**
 * Which part of a picture the small thumbnail should show, given the box around the movement. Pure (no Android), so it is unit tested.
 *
 * Not too tight: the box gets [PAD] of its own size added on every side, and the part is never smaller than [MIN_SHARE] of the picture
 * either way, so a small movement still shows its surroundings. The part has the shape of the thumbnail (16:9) so nothing is stretched
 * or cut off again, it is moved to stay inside the picture, and when it would be [MAX_SHARE] or more of the picture there is nothing to
 * zoom into and the whole picture is shown (null).
 */
object CropMath {
    const val PAD = 0.6f
    const val MIN_SHARE = 0.4f
    const val MAX_SHARE = 0.85f
    const val TILE_ASPECT = 16f / 9f

    /** [box] is x1, y1, x2, y2 as fractions of the picture. Null for a missing, empty or nonsensical box. */
    fun focus(box: FloatArray?, imgW: Int, imgH: Int, tileAspect: Float = TILE_ASPECT): Focus? {
        if (box == null || box.size < 4 || imgW <= 0 || imgH <= 0 || tileAspect <= 0f) return null
        if (box.any { it.isNaN() || it.isInfinite() }) return null
        val pw = imgW.toFloat()
        val ph = imgH.toFloat()
        val bx1 = box[0].coerceIn(0f, 1f) * pw
        val by1 = box[1].coerceIn(0f, 1f) * ph
        val bx2 = box[2].coerceIn(0f, 1f) * pw
        val by2 = box[3].coerceIn(0f, 1f) * ph
        val bw = bx2 - bx1
        val bh = by2 - by1
        if (bw <= 0f || bh <= 0f) return null

        var w = max(bw * (1f + 2f * PAD), pw * MIN_SHARE)
        var h = max(bh * (1f + 2f * PAD), ph * MIN_SHARE)
        // The shape of the thumbnail: grow whichever side is short.
        if (w / h < tileAspect) w = h * tileAspect else h = w / tileAspect
        // Fit inside the picture, keeping that shape (height first, then width).
        if (h > ph) {
            h = ph
            w = h * tileAspect
        }
        if (w > pw) {
            w = pw
            h = w / tileAspect
        }
        if ((w * h) / (pw * ph) > MAX_SHARE) return null

        val cx = (bx1 + bx2) / 2f
        val cy = (by1 + by2) / 2f
        val x1 = (cx - w / 2f).coerceIn(0f, pw - w)
        val y1 = (cy - h / 2f).coerceIn(0f, ph - h)
        return Focus.of(
            (x1 / pw).coerceIn(0f, 1f), (y1 / ph).coerceIn(0f, 1f),
            ((x1 + w) / pw).coerceIn(0f, 1f), ((y1 + h) / ph).coerceIn(0f, 1f),
        )
    }
}
