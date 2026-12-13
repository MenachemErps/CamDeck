package app.camdeck.motion

import app.camdeck.protect.Focus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CropMathTest {
    private fun assertFocus(expected: Focus, actual: Focus?, tol: Float = 0.001f) {
        assertNotNull(actual)
        assertEquals(expected.x1, actual!!.x1, tol)
        assertEquals(expected.y1, actual.y1, tol)
        assertEquals(expected.x2, actual.x2, tol)
        assertEquals(expected.y2, actual.y2, tol)
    }

    @Test
    fun aSmallMovementInTheMiddleGetsRoomAroundItAndTheShapeOfTheThumbnail() {
        val f = CropMath.focus(floatArrayOf(0.45f, 0.4f, 0.55f, 0.6f), 480, 270)
        assertFocus(Focus(0.28f, 0.28f, 0.72f, 0.72f), f)
        // 16:9 in pixels.
        val w = (f!!.x2 - f.x1) * 480
        val h = (f.y2 - f.y1) * 270
        assertEquals(16f / 9f, w / h, 0.01f)
    }

    @Test
    fun aMovementInACornerIsMovedInsideThePicture() {
        val f = CropMath.focus(floatArrayOf(0f, 0f, 0.1f, 0.1f), 480, 270)
        assertNotNull(f)
        assertEquals(0f, f!!.x1, 0.0001f)
        assertEquals(0f, f.y1, 0.0001f)
        assertEquals(0.4f, f.x2, 0.01f)
        assertEquals(0.4f, f.y2, 0.01f)
    }

    @Test
    fun aMovementAtTheFarEdgeIsMovedInsideToo() {
        val f = CropMath.focus(floatArrayOf(0.92f, 0.9f, 1f, 1f), 480, 270)
        assertNotNull(f)
        assertEquals(1f, f!!.x2, 0.0001f)
        assertEquals(1f, f.y2, 0.0001f)
        assertTrue(f.x1 >= 0f && f.y1 >= 0f)
    }

    @Test
    fun whenTheMovementFillsMostOfThePictureThereIsNothingToZoomInto() {
        assertNull(CropMath.focus(floatArrayOf(0.02f, 0.02f, 0.98f, 0.98f), 480, 270))
        assertNull(CropMath.focus(floatArrayOf(0f, 0f, 1f, 1f), 480, 270))
    }

    @Test
    fun aPictureThatIsNotSixteenByNineKeepsTheThumbnailsShape() {
        val f = CropMath.focus(floatArrayOf(0.4f, 0.4f, 0.6f, 0.6f), 640, 480)
        assertNotNull(f)
        val w = (f!!.x2 - f.x1) * 640
        val h = (f.y2 - f.y1) * 480
        assertEquals(16f / 9f, w / h, 0.02f)
        assertTrue(f.x1 >= 0f && f.y1 >= 0f && f.x2 <= 1f && f.y2 <= 1f)
    }

    @Test
    fun nothingUsableGivesNull() {
        assertNull(CropMath.focus(null, 480, 270))
        assertNull(CropMath.focus(floatArrayOf(0.1f, 0.1f), 480, 270))
        assertNull(CropMath.focus(floatArrayOf(0.5f, 0.5f, 0.5f, 0.5f), 480, 270))
        assertNull(CropMath.focus(floatArrayOf(0.6f, 0.2f, 0.4f, 0.4f), 480, 270))
        assertNull(CropMath.focus(floatArrayOf(Float.NaN, 0f, 0.5f, 0.5f), 480, 270))
        assertNull(CropMath.focus(floatArrayOf(0f, 0f, Float.POSITIVE_INFINITY, 0.5f), 480, 270))
        assertNull(CropMath.focus(floatArrayOf(0.2f, 0.2f, 0.4f, 0.4f), 0, 270))
        assertNull(CropMath.focus(floatArrayOf(0.2f, 0.2f, 0.4f, 0.4f), 480, 270, tileAspect = 0f))
    }

    @Test
    fun aFocusMustBeARealPartOfThePicture() {
        assertNotNull(Focus.of(0.1f, 0.1f, 0.6f, 0.6f))
        assertNull(Focus.of(-0.1f, 0f, 0.5f, 0.5f))
        assertNull(Focus.of(0f, 0f, 1.2f, 0.5f))
        assertNull(Focus.of(0.1f, 0.1f, 0.12f, 0.9f))
        assertNull(Focus.of(0.5f, 0.1f, 0.3f, 0.9f))
        assertNull(Focus.of(Float.NaN, 0f, 0.5f, 0.5f))
    }
}
