package app.camdeck.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ColorWheelMathTest {
    private fun close(a: Float, b: Float, tol: Float = 0.01f) = abs(a - b) <= tol

    @Test
    fun primaryColorsComeOutRight() {
        assertEquals(0xFF0000, ColorWheelMath.toRgb(0f, 1f, 1f))
        assertEquals(0x00FF00, ColorWheelMath.toRgb(120f, 1f, 1f))
        assertEquals(0x0000FF, ColorWheelMath.toRgb(240f, 1f, 1f))
        assertEquals(0xFFFF00, ColorWheelMath.toRgb(60f, 1f, 1f))
    }

    @Test
    fun noSaturationIsAGrayAndNoValueIsBlack() {
        assertEquals(0xFFFFFF, ColorWheelMath.toRgb(200f, 0f, 1f))
        assertEquals(0x000000, ColorWheelMath.toRgb(200f, 1f, 0f))
        assertEquals(0x808080, ColorWheelMath.toRgb(10f, 0f, 0.5f))
    }

    @Test
    fun anyHueIsWrappedIntoTheCircle() {
        assertEquals(ColorWheelMath.toRgb(30f, 1f, 1f), ColorWheelMath.toRgb(390f, 1f, 1f))
        assertEquals(ColorWheelMath.toRgb(330f, 1f, 1f), ColorWheelMath.toRgb(-30f, 1f, 1f))
    }

    @Test
    fun aColorSurvivesTheRoundTripWithinOneStep() {
        val samples = listOf(0x3D7BD9, 0x1FA89A, 0x3FA356, 0xE0A526, 0xE5782F, 0xD5453F, 0xD9548F, 0x6B7C93, 0x8A8F98, 0x000000, 0xFFFFFF, 0x010203, 0xFEFDFC)
        for (c in samples) {
            val h = ColorWheelMath.fromRgb(c)
            val back = ColorWheelMath.toRgb(h.h, h.s, h.v)
            for (shift in listOf(16, 8, 0)) {
                assertTrue("$c -> $back", abs(((c shr shift) and 0xFF) - ((back shr shift) and 0xFF)) <= 1)
            }
        }
    }

    @Test
    fun fromRgbIgnoresTheAlphaBits() {
        assertEquals(ColorWheelMath.fromRgb(0x3D7BD9), ColorWheelMath.fromRgb(0xFF3D7BD9.toInt()))
    }

    @Test
    fun grayHasNoHueOrSaturation() {
        val g = ColorWheelMath.fromRgb(0x808080)
        assertEquals(0f, g.s, 0f)
        assertEquals(0f, g.h, 0f)
    }

    @Test
    fun theDirectionsOnTheWheelAreThe3OClockClockwiseOnes() {
        // Center (100, 100), radius 100.
        val right = ColorWheelMath.pointToHs(150f, 100f, 100f, 100f, 100f, 0f)
        assertTrue(close(right.first, 0f)); assertTrue(close(right.second, 0.5f))
        val down = ColorWheelMath.pointToHs(100f, 200f, 100f, 100f, 100f, 0f)
        assertTrue(close(down.first, 90f)); assertTrue(close(down.second, 1f))
        val left = ColorWheelMath.pointToHs(0f, 100f, 100f, 100f, 100f, 0f)
        assertTrue(close(left.first, 180f))
        val up = ColorWheelMath.pointToHs(100f, 0f, 100f, 100f, 100f, 0f)
        assertTrue(close(up.first, 270f))
    }

    @Test
    fun aFingerPastTheRimStaysOnTheRim() {
        val p = ColorWheelMath.pointToHs(1000f, 100f, 100f, 100f, 100f, 0f)
        assertEquals(1f, p.second, 0f)
        assertTrue(close(p.first, 0f))
    }

    @Test
    fun theCenterKeepsTheHueItHad() {
        val p = ColorWheelMath.pointToHs(100f, 100f, 100f, 100f, 100f, 217f)
        assertEquals(217f, p.first, 0f)
        assertEquals(0f, p.second, 0f)
    }

    @Test
    fun aZeroRadiusIsSafe() {
        val p = ColorWheelMath.pointToHs(5f, 5f, 0f, 0f, 0f, 10f)
        assertEquals(0f, p.second, 0f)
    }

    @Test
    fun theDotPositionIsTheInverseOfThePoint() {
        for (h in listOf(0f, 45f, 90f, 200f, 359f)) {
            for (s in listOf(0.2f, 0.7f, 1f)) {
                val (x, y) = ColorWheelMath.hsToPoint(h, s, 100f, 100f, 100f)
                val (h2, s2) = ColorWheelMath.pointToHs(x, y, 100f, 100f, 100f, 0f)
                assertTrue("$h $s -> $h2 $s2", close(h2, h, 0.1f) && close(s2, s, 0.001f))
            }
        }
    }
}
