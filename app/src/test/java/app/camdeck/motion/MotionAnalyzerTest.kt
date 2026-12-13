package app.camdeck.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionAnalyzerTest {
    private val w = 40
    private val h = 30

    private fun flat(v: Int) = IntArray(w * h) { v }

    private fun block(f: IntArray, x: Int, y: Int, size: Int, v: Int = 200) {
        for (yy in y until y + size) for (xx in x until x + size) f[yy * w + xx] = v
    }

    private fun withBlock(x: Int, y: Int, size: Int, v: Int = 200): IntArray {
        val f = flat(100)
        block(f, x, y, size, v)
        return f
    }

    private fun params(zones: List<IntArray> = emptyList(), line: LineSpec? = null) = MotionParams(
        noise = 20, zoneRatio = 0.01f, zoneMinPixels = 6, minFrames = 2, minBlob = 8, zones = zones, line = line
    )

    /** A block moves from [from] to [to] (x positions of its left edge), on a still picture. Returns the last answer. */
    private fun move(analyzer: MotionAnalyzer, p: MotionParams, from: Int, to: Int): MotionResult {
        analyzer.step(flat(100), p, 0L)
        analyzer.step(withBlock(from, 10, 6), p, 500L)
        return analyzer.step(withBlock(to, 10, 6), p, 1000L)
    }

    @Test
    fun aStillPictureNeverTriggers() {
        val a = MotionAnalyzer(w, h)
        val p = params(line = LineSpec(20f, 0f, 20f, 30f, 0))
        for (i in 0 until 6) {
            val r = a.step(flat(100), p, i * 500L)
            assertFalse(r.zoneActive)
            assertEquals(0, r.crossing)
        }
    }

    @Test
    fun movementInTheWholePictureTriggersAfterTwoChecks() {
        val a = MotionAnalyzer(w, h)
        val p = params()
        a.step(flat(100), p, 0L)
        assertFalse(a.step(withBlock(8, 10, 8), p, 500L).zoneActive)
        assertTrue(a.step(withBlock(8, 10, 8), p, 1000L).zoneActive)
    }

    @Test
    fun movementOutsideTheZoneIsIgnoredAndInsideIsNot() {
        val zone = listOf(intArrayOf(20, 0, 40, 30))
        val outside = MotionAnalyzer(w, h)
        val p = params(zones = zone)
        outside.step(flat(100), p, 0L)
        for (i in 1..3) assertFalse(outside.step(withBlock(2, 10, 8), p, i * 500L).zoneActive)

        val inside = MotionAnalyzer(w, h)
        inside.step(flat(100), p, 0L)
        inside.step(withBlock(26, 10, 8), p, 500L)
        assertTrue(inside.step(withBlock(26, 10, 8), p, 1000L).zoneActive)
    }

    @Test
    fun aLightingChangeIsNotMotion() {
        val a = MotionAnalyzer(w, h)
        val p = params()
        a.step(flat(100), p, 0L)
        val r = a.step(flat(200), p, 500L)
        assertTrue(r.lightChange)
        assertFalse(r.zoneActive)
        for (i in 2..6) assertFalse(a.step(flat(200), p, i * 500L).zoneActive)
    }

    @Test
    fun crossingTheLineLeftToRightIsSeenAsOneDirection() {
        val line = LineSpec(20f, 0f, 20f, 30f, 0)
        assertEquals(1, move(MotionAnalyzer(w, h), params(line = line), 8, 24).crossing)
    }

    @Test
    fun crossingTheLineRightToLeftIsSeenAsTheOther() {
        val line = LineSpec(20f, 0f, 20f, 30f, 0)
        assertEquals(-1, move(MotionAnalyzer(w, h), params(line = line), 24, 8).crossing)
    }

    @Test
    fun aLineThatCountsOneDirectionIgnoresTheOther() {
        val oneWay = LineSpec(20f, 0f, 20f, 30f, 1)
        assertEquals(1, move(MotionAnalyzer(w, h), params(line = oneWay), 8, 24).crossing)
        assertEquals(0, move(MotionAnalyzer(w, h), params(line = oneWay), 24, 8).crossing)
        val otherWay = LineSpec(20f, 0f, 20f, 30f, -1)
        assertEquals(0, move(MotionAnalyzer(w, h), params(line = otherWay), 8, 24).crossing)
        assertEquals(-1, move(MotionAnalyzer(w, h), params(line = otherWay), 24, 8).crossing)
    }

    @Test
    fun passingBesideTheEndOfTheLineIsNotACrossing() {
        val shortLine = LineSpec(20f, 0f, 20f, 5f, 0)
        assertEquals(0, move(MotionAnalyzer(w, h), params(line = shortLine), 8, 24).crossing)
    }

    @Test
    fun movingOnOneSideOfTheLineIsNotACrossing() {
        val line = LineSpec(20f, 0f, 20f, 30f, 0)
        assertEquals(0, move(MotionAnalyzer(w, h), params(line = line), 2, 12).crossing)
    }

    @Test
    fun aLineAloneDoesNotReportZoneMovement() {
        val line = LineSpec(20f, 0f, 20f, 30f, 0)
        val p = MotionParams(
            noise = 20, zoneRatio = 0.01f, zoneMinPixels = 6, minFrames = 2, minBlob = 8,
            zones = emptyList(), line = line, watchZones = false
        )
        val r = move(MotionAnalyzer(w, h), p, 8, 24)
        assertFalse(r.zoneActive)
        assertEquals(1, r.crossing)
    }

    @Test
    fun aPictureOfTheWrongSizeIsIgnored() {
        val a = MotionAnalyzer(w, h)
        val r = a.step(IntArray(10), params(), 0L)
        assertFalse(r.zoneActive)
        assertEquals(0, r.crossing)
    }

    @Test
    fun sensitivityGivesLooserThresholdsAtTheTopEnd() {
        val low = MotionParams.forSensitivity(1, 160, 90, emptyList(), null)
        val high = MotionParams.forSensitivity(5, 160, 90, emptyList(), null)
        assertTrue(low.noise > high.noise)
        assertTrue(low.zoneRatio > high.zoneRatio)
        assertTrue(low.zoneMinPixels > high.zoneMinPixels)
        assertEquals(low.noise, MotionParams.forSensitivity(-4, 160, 90, emptyList(), null).noise)
        assertEquals(high.noise, MotionParams.forSensitivity(99, 160, 90, emptyList(), null).noise)
    }

    @Test
    fun brightnessOfWhiteBlackAndRed() {
        val l = Luma.of(intArrayOf(0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFFFF0000.toInt()))
        assertEquals(255, l[0])
        assertEquals(0, l[1])
        assertEquals(76, l[2])
    }

    // ---- the box around the movement

    @Test
    fun theBoxIsTheMovingBlockAsFractionsOfThePicture() {
        val a = MotionAnalyzer(w, h)
        val p = params()
        a.step(flat(100), p, 0L)
        a.step(withBlock(8, 10, 8), p, 500L, wantBox = true)
        val r = a.step(withBlock(8, 10, 8), p, 1000L, wantBox = true)
        assertTrue(r.zoneActive)
        val b = r.box
        assertNotNull(b)
        assertEquals(8f / 40f, b!![0], 0.001f)
        assertEquals(10f / 30f, b[1], 0.001f)
        assertEquals(16f / 40f, b[2], 0.001f)
        assertEquals(18f / 30f, b[3], 0.001f)
    }

    @Test
    fun noBoxUnlessItIsAskedFor() {
        val a = MotionAnalyzer(w, h)
        val p = params()
        a.step(flat(100), p, 0L)
        a.step(withBlock(8, 10, 8), p, 500L)
        val r = a.step(withBlock(8, 10, 8), p, 1000L)
        assertTrue(r.zoneActive)
        assertNull(r.box)
    }

    @Test
    fun noBoxWhileNothingIsBeingReported() {
        val a = MotionAnalyzer(w, h)
        val p = params()
        a.step(flat(100), p, 0L)
        // The first check with movement is not yet a detection (two in a row are needed).
        val first = a.step(withBlock(8, 10, 8), p, 500L, wantBox = true)
        assertFalse(first.zoneActive)
        assertNull(first.box)
        // A still picture is nothing to report either.
        val still = MotionAnalyzer(w, h)
        still.step(flat(100), p, 0L)
        assertNull(still.step(flat(100), p, 500L, wantBox = true).box)
    }

    @Test
    fun withZonesTheBoxStaysOnTheMovementInsideThem() {
        val zone = listOf(intArrayOf(20, 0, 40, 30))
        val p = params(zones = zone)
        // A bigger movement outside the zone, a smaller one inside it.
        fun frame(): IntArray {
            val f = flat(100)
            block(f, 2, 10, 12)
            block(f, 26, 10, 8)
            return f
        }
        val a = MotionAnalyzer(w, h)
        a.step(flat(100), p, 0L)
        a.step(frame(), p, 500L, wantBox = true)
        val r = a.step(frame(), p, 1000L, wantBox = true)
        assertTrue(r.zoneActive)
        val b = r.box
        assertNotNull(b)
        assertEquals(26f / 40f, b!![0], 0.001f)
        assertEquals(34f / 40f, b[2], 0.001f)
    }

    @Test
    fun aCrossingAlsoCarriesTheBox() {
        val line = LineSpec(20f, 0f, 20f, 30f, 0)
        val p = params(line = line)
        val a = MotionAnalyzer(w, h)
        a.step(flat(100), p, 0L)
        a.step(withBlock(8, 10, 6), p, 500L, wantBox = true)
        val r = a.step(withBlock(24, 10, 6), p, 1000L, wantBox = true)
        assertEquals(1, r.crossing)
        assertNotNull(r.box)
    }

    @Test
    fun scatteredSpecksAreReportedButGiveNoBoxBecauseNoneOfThemIsAThing() {
        val p = params()
        // Fourteen single pixels on a diagonal, none touching another by an edge: enough changed pixels to be reported,
        // but no group of them is as big as the minimum blob.
        fun specks(): IntArray {
            val f = flat(100)
            for (i in 0 until 14) f[(1 + 2 * i) * w + (1 + 2 * i)] = 220
            return f
        }
        val a = MotionAnalyzer(w, h)
        a.step(flat(100), p, 0L)
        a.step(specks(), p, 500L, wantBox = true)
        val r = a.step(specks(), p, 1000L, wantBox = true)
        assertTrue(r.zoneActive)
        assertNull(r.box)
    }
}
