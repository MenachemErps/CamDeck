package app.camdeck.motion

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** The box a "Line crossed" detection zooms onto, and shows ML Kit, is the thing that crossed. */
class LineBoxTest {
    private val w = 40
    private val h = 30

    private fun flat(v: Int) = IntArray(w * h) { v }

    private fun withBlock(x: Int, y: Int, size: Int, v: Int = 200): IntArray {
        val f = flat(100)
        for (yy in y until y + size) for (xx in x until x + size) f[yy * w + xx] = v
        return f
    }

    private fun params(zones: List<IntArray>, line: LineSpec?) = MotionParams(
        noise = 20, zoneRatio = 0.01f, zoneMinPixels = 6, minFrames = 2, minBlob = 8, zones = zones, line = line
    )

    @Test
    fun aCrossingOutsideEveryZoneGetsTheBoxOfWhatCrossed() {
        // The zone is a strip on the right; the line is in the middle; the block crosses the line without entering the zone.
        val p = params(listOf(intArrayOf(30, 0, 40, 30)), LineSpec(20f, 0f, 20f, 30f, 0))
        val a = MotionAnalyzer(w, h)
        a.step(flat(100), p, 0L)
        a.step(withBlock(8, 10, 6), p, 500L, wantBox = true)
        val r = a.step(withBlock(24, 10, 6), p, 1000L, wantBox = true)
        assertEquals(1, r.crossing)
        assertFalse(r.zoneActive)
        val expected = floatArrayOf(24f / 40f, 10f / 30f, 30f / 40f, 16f / 30f)
        assertArrayEquals(expected, r.lineBox, 0.001f)
        // With nothing moving in the zone, the box is the crossing's too (before, it was looked for inside the zone and was missing).
        assertArrayEquals(expected, r.box, 0.001f)
    }

    @Test
    fun noLineBoxWithoutACrossingOrWhenNotAskedFor() {
        val p = params(emptyList(), LineSpec(20f, 0f, 20f, 30f, 0))
        val a = MotionAnalyzer(w, h)
        a.step(flat(100), p, 0L)
        a.step(withBlock(2, 10, 6), p, 500L, wantBox = true)
        // Moving on one side of the line: no crossing, no line box.
        val sameSide = a.step(withBlock(10, 10, 6), p, 1000L, wantBox = true)
        assertEquals(0, sameSide.crossing)
        assertNull(sameSide.lineBox)

        val b = MotionAnalyzer(w, h)
        b.step(flat(100), p, 0L)
        b.step(withBlock(8, 10, 6), p, 500L)
        val notAsked = b.step(withBlock(24, 10, 6), p, 1000L)
        assertEquals(1, notAsked.crossing)
        assertNull(notAsked.lineBox)
        assertNull(notAsked.box)
    }

    @Test
    fun zoneMovementKeepsItsOwnBoxWhileTheCrossingKeepsTheLineBox() {
        // Something keeps moving in the right-hand zone while a block crosses the line on the left.
        val p = params(listOf(intArrayOf(32, 0, 40, 30)), LineSpec(20f, 0f, 20f, 30f, 0))
        fun frame(blockX: Int): IntArray {
            val f = withBlock(blockX, 10, 6)
            for (yy in 20 until 26) for (xx in 33 until 39) f[yy * w + xx] = 220
            return f
        }
        val a = MotionAnalyzer(w, h)
        a.step(flat(100), p, 0L)
        a.step(frame(8), p, 500L, wantBox = true)
        val r = a.step(frame(24), p, 1000L, wantBox = true)
        assertEquals(1, r.crossing)
        val zoneBox = r.box
        assertNotNull(zoneBox)
        assertEquals(33f / 40f, zoneBox!![0], 0.001f)
        assertArrayEquals(floatArrayOf(24f / 40f, 10f / 30f, 30f / 40f, 16f / 30f), r.lineBox, 0.001f)
    }
}
