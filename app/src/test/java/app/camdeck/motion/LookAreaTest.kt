package app.camdeck.motion

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LookAreaTest {
    private fun near(expected: FloatArray, actual: FloatArray?) {
        assertArrayEquals(expected, actual, 0.0001f)
    }

    // ---- which part is cut out

    @Test
    fun withNoLookAreaTheZoomPartIsUsedAsBefore() {
        val focus = floatArrayOf(0.1f, 0.2f, 0.5f, 0.6f)
        val p = LookArea.plan(focus, emptyList())
        assertFalse(p.skip)
        near(focus, p.region)
        assertTrue(p.boxes.isEmpty())
        // And with no zoom part either, the whole picture, nothing painted.
        val whole = LookArea.plan(null, emptyList())
        assertFalse(whole.skip)
        assertNull(whole.region)
        assertTrue(whole.boxes.isEmpty())
    }

    @Test
    fun theWholePictureIsCutDownToTheLookArea() {
        // The door and walkway on the right half; the road (the left half) is never shown.
        val p = LookArea.plan(null, listOf(MotionZone(0.5f, 0.2f, 1f, 1f)))
        assertFalse(p.skip)
        near(floatArrayOf(0.5f, 0.2f, 1f, 1f), p.region)
        assertEquals(1, p.boxes.size)
        assertEquals(MotionZone(0f, 0f, 1f, 1f), p.boxes[0])
    }

    @Test
    fun theZoomPartIsCutDownToWhereItMeetsTheLookArea() {
        // The padded zoom part reaches over the road on the left; only its right part is in the look area.
        val focus = floatArrayOf(0.3f, 0.2f, 0.7f, 0.6f)
        val p = LookArea.plan(focus, listOf(MotionZone(0.5f, 0f, 1f, 1f)))
        assertFalse(p.skip)
        near(floatArrayOf(0.5f, 0.2f, 0.7f, 0.6f), p.region)
        assertEquals(MotionZone(0f, 0f, 1f, 1f), p.boxes[0])
    }

    @Test
    fun twoBoxesGiveTheBoxAroundBothAndEachIsKeptInsideIt() {
        val p = LookArea.plan(null, listOf(MotionZone(0f, 0f, 0.25f, 0.5f), MotionZone(0.75f, 0.5f, 1f, 1f)))
        assertNull(p.region) // together they reach every edge
        assertEquals(2, p.boxes.size)
        assertEquals(MotionZone(0f, 0f, 0.25f, 0.5f), p.boxes[0])
        assertEquals(MotionZone(0.75f, 0.5f, 1f, 1f), p.boxes[1])
    }

    @Test
    fun aMovementOutsideTheLookAreaIsNotLookedAt() {
        val focus = floatArrayOf(0f, 0f, 0.4f, 0.4f)
        val p = LookArea.plan(focus, listOf(MotionZone(0.6f, 0.6f, 1f, 1f)))
        assertTrue(p.skip)
    }

    @Test
    fun emptyOrBackwardsBoxesAreHandled() {
        // A box drawn from bottom-right to top-left is the same box.
        val p = LookArea.plan(null, listOf(MotionZone(1f, 1f, 0.5f, 0.5f)))
        near(floatArrayOf(0.5f, 0.5f, 1f, 1f), p.region)
        // A box with no size is no look area at all.
        val flat = LookArea.plan(null, listOf(MotionZone(0.3f, 0.3f, 0.3f, 0.8f)))
        assertFalse(flat.skip)
        assertNull(flat.region)
        assertTrue(flat.boxes.isEmpty())
    }

    @Test
    fun aNonsenseZoomPartMeansTheWholePicture() {
        val p = LookArea.plan(floatArrayOf(Float.NaN, 0f, 1f, 1f), listOf(MotionZone(0f, 0.5f, 1f, 1f)))
        near(floatArrayOf(0f, 0.5f, 1f, 1f), p.region)
    }

    // ---- painting the rest grey

    @Test
    fun everythingOutsideTheBoxesIsGreyAndTheRestIsUntouched() {
        val w = 10
        val h = 4
        val px = IntArray(w * h) { it }
        // The left half of the piece.
        val visible = LookArea.mask(px, w, h, listOf(MotionZone(0f, 0f, 0.5f, 1f)))
        assertEquals(20, visible)
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            if (x < 5) assertEquals(i, px[i]) else assertEquals(LookArea.GREY, px[i])
        }
    }

    @Test
    fun withNoBoxesNothingIsPainted() {
        val px = IntArray(12) { 7 }
        assertEquals(12, LookArea.mask(px, 4, 3, emptyList()))
        assertTrue(px.all { it == 7 })
    }

    @Test
    fun aPixelCutByTheBoxEdgeIsKept() {
        val px = IntArray(10) { 1 }
        // 0.25 of 10 pixels ends inside the third pixel, so three are kept.
        assertEquals(3, LookArea.mask(px, 10, 1, listOf(MotionZone(0f, 0f, 0.25f, 1f))))
    }

    @Test
    fun theWrongSizeOfPictureIsLeftAlone() {
        val px = IntArray(5) { 1 }
        assertEquals(0, LookArea.mask(px, 10, 10, listOf(MotionZone(0f, 0f, 0.5f, 0.5f))))
        assertTrue(px.all { it == 1 })
    }

    @Test
    fun greyIsOpaqueMidGrey() {
        assertEquals(0xFF808080.toInt(), LookArea.GREY)
    }

    // ---- worth a look

    @Test
    fun tooSmallOrAlmostAllGreyIsNotLookedAt() {
        assertFalse(LookArea.worthLooking(500, 20, 100))
        assertFalse(LookArea.worthLooking(500, 100, 20))
        // 2% of 100 x 100 is 200 pixels.
        assertFalse(LookArea.worthLooking(199, 100, 100))
        assertTrue(LookArea.worthLooking(200, 100, 100))
        assertTrue(LookArea.worthLooking(10_000, 100, 100))
    }
}
