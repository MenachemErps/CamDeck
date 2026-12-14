package app.camdeck.motion

import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * A trip line in grid pixels. [direction]: 0 = either way, 1 = only from the "+" side to the "-" side, -1 = the reverse.
 * The side of a point P is dx * (Py - Ay) - dy * (Px - Ax), where (dx, dy) runs from A to B.
 */
class LineSpec(val ax: Float, val ay: Float, val bx: Float, val by: Float, val direction: Int)

/** What the analyzer needs to know. All sizes are in grid pixels. */
class MotionParams(
    /** How much a pixel's brightness (0..255) has to differ from the learned background to count as changed. */
    val noise: Int,
    /** Share of a zone that has to be changed. */
    val zoneRatio: Float,
    /** And at least this many changed pixels (a speck of noise in a tiny zone is not movement). */
    val zoneMinPixels: Int,
    /** Movement has to last this many checks in a row. */
    val minFrames: Int,
    /** The moving blob must be at least this many pixels to be followed for the line. */
    val minBlob: Int,
    /** Zones as x1, y1, x2, y2 (x2 and y2 not included). Empty means the whole picture. */
    val zones: List<IntArray>,
    val line: LineSpec?,
    /** False when only the line is wanted: movement is then not reported for the zones or the whole picture. */
    val watchZones: Boolean = true,
) {
    companion object {
        /** Sensitivity 1 (needs big, clear movement) to 5 (picks up small, faint movement). */
        fun forSensitivity(
            level: Int, w: Int, h: Int, zones: List<IntArray>, line: LineSpec?, watchZones: Boolean = true,
        ): MotionParams {
            val i = level.coerceIn(1, 5) - 1
            val area = w * h
            val share = floatArrayOf(0.0040f, 0.0030f, 0.0020f, 0.0015f, 0.0010f)[i]
            return MotionParams(
                noise = intArrayOf(34, 27, 21, 16, 12)[i],
                zoneRatio = floatArrayOf(0.050f, 0.030f, 0.018f, 0.010f, 0.005f)[i],
                zoneMinPixels = maxOf(6, (area * share).toInt()),
                minFrames = 2,
                minBlob = maxOf(8, (area * share * 1.5f).toInt()),
                zones = zones,
                line = line,
                watchZones = watchZones,
            )
        }
    }
}

/**
 * One check's answer. [zoneActive]: movement in a zone has lasted [MotionParams.minFrames] checks (it stays true while
 * the movement goes on; the caller applies a quiet period between events). [crossing]: 1 or -1 when something crossed
 * the line this check in a direction that counts, else 0. [lightChange]: the whole picture changed at once (lights,
 * the camera's night mode, exposure), which is not movement.
 *
 * [box]: x1, y1, x2, y2 as fractions of the picture (0..1) around the biggest moving blob (inside the zones, when zones are used),
 * only when the caller asked for it ([MotionAnalyzer.step]'s wantBox) and something is being reported; null otherwise, and null
 * when the biggest blob is too small to be the thing that moved. With no zone movement but a crossing, it is [lineBox].
 *
 * [lineBox]: the same, around the blob that crossed the line, when there is a crossing and the box was asked for. A crossing is decided
 * on the blob followed over the whole picture, which can be outside every zone, so a "Line crossed" detection uses this box and not the
 * zone one (before, it zoomed onto, and showed ML Kit, whatever was moving inside the zones instead of what crossed).
 */
class MotionResult(
    val zoneActive: Boolean,
    val zoneRatio: Float,
    val crossing: Int,
    val lightChange: Boolean,
    val changedRatio: Float,
    val box: FloatArray? = null,
    val lineBox: FloatArray? = null,
) {
    companion object {
        val NONE = MotionResult(false, 0f, 0, false, 0f)
    }
}

/** Brightness of ARGB pixels (0..255), whole numbers only: 77 + 150 + 29 = 256. Pure, so it is tested. */
object Luma {
    fun of(argb: IntArray): IntArray = IntArray(argb.size) { i ->
        val c = argb[i]
        (((c shr 16) and 255) * 77 + ((c shr 8) and 255) * 150 + (c and 255) * 29) shr 8
    }
}

/**
 * Movement in a small grayscale copy of the camera picture, in the way the usual open-source detectors do it
 * (Motion's changed-pixel threshold with noise level, minimum motion frames and light-switch filter; ZoneMinder's
 * zones with their own pixel thresholds; Frigate's running-average background on a shrunk picture):
 *
 *  1. A background is learned as a running average of the picture. A pixel whose brightness differs from it by more
 *     than the noise level is "changed". Changed pixels are learned slowly, so something that stops moving is only
 *     absorbed into the background after about a minute, and gradual daylight changes are followed quickly.
 *  2. If more than half the picture changes at once, that is a lighting change (lights on, IR night mode, exposure):
 *     the background is reset and nothing is reported for a few checks.
 *  3. Zones: the share of changed pixels inside a zone has to pass the threshold for [MotionParams.minFrames] checks
 *     in a row.
 *  4. Line: the biggest changed blob is followed; when its centre goes from one side of the line to the other, between
 *     the line's two ends, in a direction that counts, that is a crossing.
 *  5. Box (only when asked): the bounding box of the biggest changed blob, for zooming a thumbnail onto the movement; for a crossing, the
 *     box of the blob that crossed.
 *
 * Pure arithmetic on arrays: no Android, so it is unit tested. The work per check is a few passes over
 * w * h numbers (14,400 for the 160 x 90 grid CamDeck uses), allocation-free after construction. The blob search (also a
 * pass over the grid) runs only for the line, and for the box only when something is about to be reported.
 */
class MotionAnalyzer(val w: Int, val h: Int) {
    private val n = w * h
    private val bg = FloatArray(n)
    private val mask = ByteArray(n)
    private val zmask = ByteArray(n)
    private val seen = ByteArray(n)
    private val queue = IntArray(n)
    private var primed = false
    private var zoneStreak = 0
    private var settle = 0
    private var hasPrev = false
    private var prevX = 0f
    private var prevY = 0f
    private var prevAt = 0L
    private var blobSize = 0
    private var blobX = 0f
    private var blobY = 0f
    private var blobMinX = 0
    private var blobMinY = 0
    private var blobMaxX = 0
    private var blobMaxY = 0
    // The box of the blob the line follows, from this check (kept apart: the zone box search reuses the blob fields).
    private var lineMinX = 0
    private var lineMinY = 0
    private var lineMaxX = 0
    private var lineMaxY = 0

    /** Forget the background and any followed movement (a camera restart, a changed setting). */
    fun reset() {
        primed = false
        zoneStreak = 0
        settle = 0
        hasPrev = false
    }

    /**
     * [luma]: brightness 0..255 of every grid pixel, row by row. [nowMs]: any steadily increasing clock. [wantBox]: also work out
     * [MotionResult.box] (and [MotionResult.lineBox]) when something is being reported (it costs one more pass over the grid, so ask only
     * when it will be used).
     */
    fun step(luma: IntArray, p: MotionParams, nowMs: Long, wantBox: Boolean = false): MotionResult {
        if (n <= 0 || luma.size != n) return MotionResult.NONE
        if (!primed) {
            for (i in 0 until n) bg[i] = luma[i].toFloat()
            primed = true
            return MotionResult.NONE
        }
        val noise = p.noise.toFloat()
        var changed = 0
        for (i in 0 until n) {
            val d = luma[i] - bg[i]
            if (d > noise || d < -noise) {
                mask[i] = 1
                changed++
            } else {
                mask[i] = 0
            }
        }
        val ratio = changed.toFloat() / n
        if (ratio > LIGHT_CHANGE_RATIO) {
            for (i in 0 until n) bg[i] = luma[i].toFloat()
            zoneStreak = 0
            hasPrev = false
            settle = SETTLE_FRAMES
            return MotionResult(false, 0f, 0, true, ratio)
        }
        for (i in 0 until n) {
            val rate = if (mask[i].toInt() == 1) LEARN_SLOW else LEARN_FAST
            bg[i] += (luma[i] - bg[i]) * rate
        }
        if (settle > 0) {
            settle--
            return MotionResult(false, 0f, 0, false, ratio)
        }

        var hit = false
        var bestRatio = 0f
        if (p.watchZones) {
            if (p.zones.isEmpty()) {
                hit = changed >= p.zoneMinPixels && ratio >= p.zoneRatio
                bestRatio = ratio
            } else {
                for (z in p.zones) {
                    val x1 = z[0].coerceIn(0, w)
                    val y1 = z[1].coerceIn(0, h)
                    val x2 = z[2].coerceIn(x1, w)
                    val y2 = z[3].coerceIn(y1, h)
                    val area = (x2 - x1) * (y2 - y1)
                    if (area <= 0) continue
                    var c = 0
                    for (y in y1 until y2) {
                        val row = y * w
                        for (x in x1 until x2) c += mask[row + x].toInt()
                    }
                    val r = c.toFloat() / area
                    if (r > bestRatio) bestRatio = r
                    if (c >= p.zoneMinPixels && r >= p.zoneRatio) hit = true
                }
            }
        }
        zoneStreak = if (hit) zoneStreak + 1 else 0

        var crossing = 0
        val line = p.line
        if (line != null) crossing = trackLine(line, p.minBlob, nowMs) else hasPrev = false
        val active = zoneStreak >= p.minFrames
        // The crossing blob's box first: the zone box search below reuses the blob fields.
        val lineBox = if (wantBox && crossing != 0) {
            floatArrayOf(
                lineMinX.toFloat() / w, lineMinY.toFloat() / h,
                (lineMaxX + 1).toFloat() / w, (lineMaxY + 1).toFloat() / h,
            )
        } else {
            null
        }
        val box = when {
            !wantBox -> null
            active -> motionBox(p)
            crossing != 0 -> lineBox
            else -> null
        }
        return MotionResult(active, bestRatio, crossing, false, ratio, box, lineBox)
    }

    /**
     * The box around the biggest changed blob, as fractions of the picture. With zones drawn only the changes inside them count, so a
     * bigger movement outside every zone can't pull the box away from the one that was reported. Null when that blob is too small to be
     * the thing that moved (scattered noise), so the caller shows the whole picture.
     */
    private fun motionBox(p: MotionParams): FloatArray? {
        val m = if (p.watchZones && p.zones.isNotEmpty()) {
            zoneMask(p)
            zmask
        } else {
            mask
        }
        largestBlob(m)
        if (blobSize < p.minBlob.coerceAtLeast(MIN_BOX_BLOB)) return null
        return floatArrayOf(
            blobMinX.toFloat() / w, blobMinY.toFloat() / h,
            (blobMaxX + 1).toFloat() / w, (blobMaxY + 1).toFloat() / h,
        )
    }

    /** [mask] cut down to the zones. */
    private fun zoneMask(p: MotionParams) {
        java.util.Arrays.fill(zmask, 0.toByte())
        for (z in p.zones) {
            val x1 = z[0].coerceIn(0, w)
            val y1 = z[1].coerceIn(0, h)
            val x2 = z[2].coerceIn(x1, w)
            val y2 = z[3].coerceIn(y1, h)
            for (y in y1 until y2) {
                val row = y * w
                for (x in x1 until x2) zmask[row + x] = mask[row + x]
            }
        }
    }

    private fun trackLine(line: LineSpec, minBlob: Int, nowMs: Long): Int {
        largestBlob(mask)
        if (blobSize < minBlob) {
            hasPrev = false
            return 0
        }
        lineMinX = blobMinX
        lineMinY = blobMinY
        lineMaxX = blobMaxX
        lineMaxY = blobMaxY
        val cx = blobX
        val cy = blobY
        var result = 0
        if (hasPrev && nowMs - prevAt <= TRACK_GAP_MS && hypot(cx - prevX, cy - prevY) <= w * MAX_JUMP) {
            val dx = line.bx - line.ax
            val dy = line.by - line.ay
            val len = sqrt(dx * dx + dy * dy)
            if (len > 0.5f) {
                val sp = dx * (prevY - line.ay) - dy * (prevX - line.ax)
                val sc = dx * (cy - line.ay) - dy * (cx - line.ax)
                val eps = SIDE_MARGIN * len
                val dir = when {
                    sp > eps && sc < -eps -> 1
                    sp < -eps && sc > eps -> -1
                    else -> 0
                }
                if (dir != 0 && (line.direction == 0 || line.direction == dir)) {
                    // Where the movement met the line, and whether that is between the line's two ends.
                    val u = sp / (sp - sc)
                    val qx = prevX + u * (cx - prevX)
                    val qy = prevY + u * (cy - prevY)
                    val t = ((qx - line.ax) * dx + (qy - line.ay) * dy) / (len * len)
                    if (t in 0f..1f) result = dir
                }
            }
        }
        hasPrev = true
        prevX = cx
        prevY = cy
        prevAt = nowMs
        return result
    }

    /**
     * Finds the biggest group of touching changed pixels in [m]: its size, centre and bounding box end up in [blobSize], [blobX], [blobY]
     * and [blobMinX] .. [blobMaxY].
     */
    private fun largestBlob(m: ByteArray) {
        java.util.Arrays.fill(seen, 0.toByte())
        blobSize = 0
        blobX = 0f
        blobY = 0f
        blobMinX = 0
        blobMinY = 0
        blobMaxX = 0
        blobMaxY = 0
        for (start in 0 until n) {
            if (m[start].toInt() == 0 || seen[start].toInt() == 1) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            seen[start] = 1
            var size = 0
            var sx = 0L
            var sy = 0L
            var minX = w
            var minY = h
            var maxX = -1
            var maxY = -1
            while (head < tail) {
                val i = queue[head++]
                val x = i % w
                val y = i / w
                size++
                sx += x
                sy += y
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                if (x > 0 && m[i - 1].toInt() == 1 && seen[i - 1].toInt() == 0) {
                    seen[i - 1] = 1
                    queue[tail++] = i - 1
                }
                if (x < w - 1 && m[i + 1].toInt() == 1 && seen[i + 1].toInt() == 0) {
                    seen[i + 1] = 1
                    queue[tail++] = i + 1
                }
                if (y > 0 && m[i - w].toInt() == 1 && seen[i - w].toInt() == 0) {
                    seen[i - w] = 1
                    queue[tail++] = i - w
                }
                if (y < h - 1 && m[i + w].toInt() == 1 && seen[i + w].toInt() == 0) {
                    seen[i + w] = 1
                    queue[tail++] = i + w
                }
            }
            if (size > blobSize) {
                blobSize = size
                blobX = sx.toFloat() / size
                blobY = sy.toFloat() / size
                blobMinX = minX
                blobMinY = minY
                blobMaxX = maxX
                blobMaxY = maxY
            }
        }
    }

    private companion object {
        /** More than this share of the picture changing at once is a lighting change, not movement. */
        const val LIGHT_CHANGE_RATIO = 0.5f
        /** Checks to stay quiet after a lighting change, while the background settles. */
        const val SETTLE_FRAMES = 3
        /** How fast the background follows pixels that are not changed / that are changed. */
        const val LEARN_FAST = 0.05f
        const val LEARN_SLOW = 0.01f
        /** A followed blob that is not seen for this long is a new one. */
        const val TRACK_GAP_MS = 2_000L
        /** A blob that jumps further than this share of the picture's width between two checks is not the same one. */
        const val MAX_JUMP = 0.5f
        /** Both sides of the line must be at least this far (in pixels) from it, so a blob on the line does not count. */
        const val SIDE_MARGIN = 0.75f
        /** The box is only reported around a blob of at least this many pixels (or the sensitivity's own minimum, if bigger). */
        const val MIN_BOX_BLOB = 4
    }
}
