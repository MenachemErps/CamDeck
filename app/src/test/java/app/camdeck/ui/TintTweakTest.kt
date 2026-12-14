package app.camdeck.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class TintTweakTest {
    private fun r(c: Int) = (c shr 16) and 0xFF
    private fun g(c: Int) = (c shr 8) and 0xFF
    private fun b(c: Int) = c and 0xFF

    private fun assertNear(expected: Int, actual: Int, tolerance: Int = 1) {
        assertTrue("expected ${Integer.toHexString(expected)} got ${Integer.toHexString(actual)}",
            abs(r(expected) - r(actual)) <= tolerance && abs(g(expected) - g(actual)) <= tolerance && abs(b(expected) - b(actual)) <= tolerance)
    }

    // ---- the tuning

    @Test
    fun nothingTunedIsTheDefaultAndChangesNothing() {
        val t = TintTweak()
        assertTrue(t.isDefault)
        assertFalse(t.shade)
        assertEquals(0x3D7BD9, TintMath.adjust(0x3D7BD9, 0, 0))
        // The alpha byte is not part of the result.
        assertEquals(0x3D7BD9, TintMath.adjust(0xFF3D7BD9.toInt(), 0, 0))
    }

    @Test
    fun aShadeOrATextColorMakesItNonDefault() {
        assertFalse(TintTweak(brightness = 5).isDefault)
        assertFalse(TintTweak(saturation = -10).isDefault)
        assertFalse(TintTweak(ink = InkMode.DARK).isDefault)
        assertTrue(TintTweak(brightness = 5).shade)
        assertFalse(TintTweak(ink = InkMode.LIGHT).shade)
        // A custom text color value alone, with Automatic, is nothing.
        assertTrue(TintTweak(inkColor = 0x123456).isDefault)
    }

    @Test
    fun valuesAreHeldToTheirRanges() {
        val t = TintTweak(brightness = 999, saturation = -999, inkColor = 0x7FFFFFFF).clamped()
        assertEquals(50, t.brightness)
        assertEquals(-100, t.saturation)
        assertEquals(0xFFFFFF, t.inkColor)
        assertEquals(-50, TintTweak(brightness = -80).clamped().brightness)
        assertEquals(100, TintTweak(saturation = 500).clamped().saturation)
    }

    // ---- the color math

    @Test
    fun brighterMovesLightnessUpAndKeepsTheHue() {
        // Pure red is lightness 50%; plus 20 points is lightness 70%: ff6666.
        assertNear(0xFF6666, TintMath.adjust(0xFF0000, 20, 0))
        // And darker: minus 20 points is lightness 30%: 990000.
        assertNear(0x990000, TintMath.adjust(0xFF0000, -20, 0))
    }

    @Test
    fun fullyDesaturatedIsAGrayOfTheSameLightness() {
        val gray = TintMath.adjust(0x3366CC, 0, -100)
        assertEquals(r(gray), g(gray))
        assertEquals(g(gray), b(gray))
        // 3366cc has lightness 50%, so the gray is the middle one.
        assertTrue(r(gray) in 127..128)
    }

    @Test
    fun moreSaturationDoesNothingToAGrayAndNeverGoesPastFull() {
        val gray = TintMath.adjust(0x808080, 0, 100)
        assertEquals(r(gray), g(gray))
        assertEquals(g(gray), b(gray))
        // An already full color stays as it is.
        assertNear(0xFF0000, TintMath.adjust(0xFF0000, 0, 100))
    }

    @Test
    fun brightnessStopsAtWhiteAndBlack() {
        assertEquals(0xFFFFFF, TintMath.adjust(0xFFFFFF, 50, 0))
        assertEquals(0x000000, TintMath.adjust(0x000000, -50, 0))
        assertEquals(0xFFFFFF, TintMath.adjust(0xF0F0F0, 50, 0))
    }

    @Test
    fun convertingToHslAndBackGivesTheColorBack() {
        for (c in listOf(0x3D7BD9, 0x1FA89A, 0xE0A526, 0xD5453F, 0x6B7C93, 0x102030, 0xFEFEFE, 0x010101, 0xFF00FF, 0x00FF7F)) {
            val hsl = TintMath.rgbToHsl(c)
            assertNear(c, TintMath.hslToRgb(hsl[0], hsl[1], hsl[2]))
        }
    }

    @Test
    fun hueWrapsForTheColorsNearRed() {
        // Pink-red: the hue comes out negative before it is wrapped, and must land near 350, not near -10.
        val h = TintMath.rgbToHsl(0xFF0040)[0]
        assertTrue(h > 340f && h < 360f)
    }

    // ---- a typed color

    @Test
    fun aHexColorIsSixDigitsWithOrWithoutAHash() {
        assertEquals(0x2E86AB, TintMath.parseHex("2E86AB"))
        assertEquals(0x2E86AB, TintMath.parseHex("#2e86ab"))
        assertEquals(0x2E86AB, TintMath.parseHex("  2e86ab "))
        assertNull(TintMath.parseHex("2E86A"))
        assertNull(TintMath.parseHex("2E86ABC"))
        assertNull(TintMath.parseHex("GGGGGG"))
        assertNull(TintMath.parseHex(""))
    }

    // ---- saving

    private val known = setOf("calToday", "calShabbos", "calDays", "time")

    @Test
    fun whatIsSavedComesBackTheSame() {
        val map = mapOf(
            "calShabbos" to TintTweak(brightness = 15, saturation = -30, ink = InkMode.CUSTOM, inkColor = 0x123456),
            "calToday" to TintTweak(ink = InkMode.DARK),
        )
        assertEquals(map, TintTweakCodec.decode(TintTweakCodec.encode(map), known))
    }

    @Test
    fun aPartWithNothingTunedIsNotSaved() {
        val text = TintTweakCodec.encode(mapOf("calShabbos" to TintTweak(), "calToday" to TintTweak(brightness = 5)))
        assertFalse(text.contains("calShabbos"))
        assertEquals(setOf("calToday"), TintTweakCodec.decode(text, known).keys)
    }

    @Test
    fun unreadableTextIsNothingTunedAndNeverThrows() {
        for (junk in listOf(null, "", "   ", "not json", "[1,2]", "{\"v\":9,\"t\":{}}", "{\"v\":1}", "{\"v\":1,\"t\":5}")) {
            assertTrue(junk.toString(), TintTweakCodec.decode(junk, known).isEmpty())
        }
    }

    @Test
    fun onlyKnownPartsAreReadAndValuesAreHeldToTheirRanges() {
        val text = """{"v":1,"t":{
            "calToday":{"b":900,"s":-900,"i":"custom","c":-1},
            "gone":{"b":5},
            "calDays":{"b":5,"i":"banana"},
            "time":{"b":0,"s":0,"i":"auto"}
        }}"""
        val out = TintTweakCodec.decode(text, known)
        assertEquals(setOf("calToday", "calDays"), out.keys)
        assertEquals(50, out.getValue("calToday").brightness)
        assertEquals(-100, out.getValue("calToday").saturation)
        assertEquals(InkMode.CUSTOM, out.getValue("calToday").ink)
        assertEquals(0xFFFFFF, out.getValue("calToday").inkColor)
        // An unknown text color mode is Automatic; the shade is kept.
        assertEquals(InkMode.AUTO, out.getValue("calDays").ink)
        assertEquals(5, out.getValue("calDays").brightness)
    }

    @Test
    fun everyPartTheColorsPageDrawsCanBeSaved() {
        // The saved text is read only for the keys of TintSlot, so a new part is covered the moment it is added there.
        val all = TintSlot.entries.map { it.key }.toSet()
        val map = all.associateWith { TintTweak(brightness = 10) }
        assertEquals(map, TintTweakCodec.decode(TintTweakCodec.encode(map), all))
    }

    @Test
    fun theTextColorModesAreReadFromTheirKeysAndAnythingElseIsAutomatic() {
        for (m in InkMode.entries) assertEquals(m, InkMode.of(m.key))
        assertEquals(InkMode.AUTO, InkMode.of(null))
        assertEquals(InkMode.AUTO, InkMode.of(""))
        assertEquals(InkMode.AUTO, InkMode.of("CUSTOM"))
    }
}
