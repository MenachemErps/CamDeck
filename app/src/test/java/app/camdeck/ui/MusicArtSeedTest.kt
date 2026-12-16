package app.camdeck.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.pow

class MusicArtSeedTest {
    private fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    private fun hueDistance(a: Float, b: Float): Float {
        val d = abs(a - b) % 360f
        return if (d > 180f) 360f - d else d
    }

    @Test
    fun greyCoverHasNoSeed() {
        val px = IntArray(1024) { i -> val v = (i * 7) % 256; argb(v, v, v) }
        assertNull(MusicArtSeed.pick(px))
    }

    @Test
    fun emptyOrTransparentHasNoSeed() {
        assertNull(MusicArtSeed.pick(IntArray(0)))
        assertNull(MusicArtSeed.pick(IntArray(64) { 0x00FF0000 }))
    }

    @Test
    fun redCoverIsRed() {
        val seed = MusicArtSeed.pick(IntArray(1024) { argb(200, 30, 30) })
        assertNotNull(seed)
        assertTrue(hueDistance(seed!!.hue, 0f) < 8f)
    }

    @Test
    fun colourfulPartWinsOverGreyBackground() {
        // Mostly dark grey with a blue area, like a cover with a photo on a plain background.
        val px = IntArray(1024) { i -> if (i % 4 == 0) argb(40, 90, 200) else argb(60, 60, 60) }
        val seed = MusicArtSeed.pick(px)
        assertNotNull(seed)
        assertTrue("hue ${seed!!.hue}", hueDistance(seed.hue, 220f) < 12f)
    }

    @Test
    fun hueWrapsAroundRed() {
        // Reds on both sides of 0 degrees end up red, not cyan (the average of 350 and 10 done wrongly is 180).
        val px = IntArray(1024) { i -> if (i % 2 == 0) argb(210, 20, 50) else argb(210, 50, 20) }
        val seed = MusicArtSeed.pick(px)
        assertNotNull(seed)
        assertTrue("hue ${seed!!.hue}", hueDistance(seed.hue, 0f) < 20f)
    }

    @Test
    fun hslRoundTrip() {
        val out = FloatArray(3)
        for (c in listOf(argb(255, 0, 0), argb(0, 128, 255), argb(30, 200, 90), argb(250, 220, 10))) {
            MusicArtSeed.toHsl(c, out)
            val back = MusicArtSeed.fromHsl(out[0], out[1], out[2])
            for (shift in listOf(16, 8, 0)) {
                assertTrue(abs(((c shr shift) and 0xFF) - ((back shr shift) and 0xFF)) <= 2)
            }
        }
    }

    private fun luminance(argb: Int): Double {
        fun ch(v: Int): Double {
            val c = v / 255.0
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * ch((argb shr 16) and 0xFF) + 0.7152 * ch((argb shr 8) and 0xFF) + 0.0722 * ch(argb and 0xFF)
    }

    private fun contrast(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    @Test
    fun everyHueKeepsReadableContrast() {
        val white = argb(255, 255, 255)
        for (dark in listOf(true, false)) {
            val t = if (dark) MusicArtSeed.DARK else MusicArtSeed.LIGHT
            for (h in 0 until 360 step 3) {
                for (s in listOf(MusicArtSeed.SAT_MIN, MusicArtSeed.SAT_MAX)) {
                    val s2 = s * MusicArtSeed.SECONDARY_SAT
                    fun c(sat: Float, l: Float) = MusicArtSeed.fromHsl(h.toFloat(), sat, l)
                    val onPrimary = if (dark) c(s, t.onPrimary) else white
                    val pairs = listOf(
                        c(s, t.primary) to onPrimary,
                        c(s, t.container) to c(s, t.onContainer),
                        c(s2, t.secondaryContainer) to c(s2, t.onSecondaryContainer),
                    )
                    for ((bg, fg) in pairs) {
                        val r = contrast(bg, fg)
                        assertTrue("dark=$dark hue=$h sat=$s contrast=$r", r >= 4.5)
                    }
                }
            }
        }
        assertEquals(0.78f, MusicArtSeed.DARK.primary, 0f)
    }
}
