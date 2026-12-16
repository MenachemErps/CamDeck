package app.camdeck.data

import app.camdeck.ui.TextArea
import app.camdeck.ui.TintSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SimpleSettingsTest {
    private val blue = 0xFF3D7BD9.toInt()

    // ---- the lists must match the code they describe

    @Test
    fun theSizeAreasAreExactlyTheTextAreas() {
        assertEquals(TextArea.entries.map { it.name }.sorted(), SizeLayout.AREA_KEYS.sorted())
    }

    @Test
    fun theMainColorPartsAreRealSlots() {
        val keys = TintSlot.entries.map { it.key }
        assertTrue(TintLayout.MAIN_KEYS.all { it in keys })
    }

    // ---- colors

    @Test
    fun nothingSavedIsCombinedAndAutomatic() {
        assertTrue(TintLayout.looksCombined(emptyMap(), emptyMap()))
        assertEquals(0, TintLayout.commonColor(emptyMap()))
        assertEquals(100, TintLayout.commonStrength(emptyMap()))
    }

    @Test
    fun oneColorOnAllMainPartsIsCombined() {
        val t = TintLayout.withColor(emptyMap(), blue)
        assertEquals(blue, TintLayout.commonColor(t))
        assertTrue(TintLayout.looksCombined(t, emptyMap()))
    }

    @Test
    fun aColorOnOnlySomePartsIsNotCombinedSoItStaysVisible() {
        val t = mapOf("time" to blue)
        assertNull(TintLayout.commonColor(t))
        assertFalse(TintLayout.looksCombined(t, emptyMap()))
    }

    @Test
    fun twoDifferentColorsAreNotCombined() {
        val t = TintLayout.MAIN_KEYS.associateWith { blue }.toMutableMap().also { it["time"] = 0xFFD5453F.toInt() }
        assertFalse(TintLayout.looksCombined(t, emptyMap()))
    }

    @Test
    fun aColorOnAHighlightPartIsNotCombined() {
        val t = mapOf("zmanChips" to blue)
        assertFalse(TintLayout.looksCombined(t, emptyMap()))
    }

    @Test
    fun settingTheMainColorLeavesTheOtherPartsAlone() {
        val before = mapOf("zmanChips" to 0xFF1FA89A.toInt(), "time" to 0xFFD5453F.toInt())
        val after = TintLayout.withColor(before, blue)
        assertEquals(0xFF1FA89A.toInt(), after["zmanChips"])
        assertEquals(blue, after["time"])
        assertEquals(blue, after["zmanTile"])
    }

    @Test
    fun automaticClearsTheMainPartsOnly() {
        val before = TintLayout.withColor(mapOf("zmanChips" to blue), blue)
        val after = TintLayout.withColor(before, null)
        assertEquals(mapOf("zmanChips" to blue), after)
    }

    @Test
    fun solidStrengthIsStoredAsNothing() {
        val s = TintLayout.withStrength(emptyMap(), 60)
        assertEquals(60, TintLayout.commonStrength(s))
        assertEquals(emptyMap<String, Int>(), TintLayout.withStrength(s, 100))
    }

    @Test
    fun strengthIsKeptInItsRange() {
        assertEquals(10, TintLayout.withStrength(emptyMap(), 3)["time"])
    }

    // ---- text sizes

    @Test
    fun noSizesSavedIsCombinedAtDefault() {
        assertTrue(SizeLayout.looksCombined(emptyMap()))
        assertEquals(100, SizeLayout.common(emptyMap()))
    }

    @Test
    fun allTextSetsEveryAreaAndKeepsTheFineTuning() {
        val before = mapOf("tile:clock" to 110, "clock:TIME" to 120, "DASHBOARD" to 90)
        val after = SizeLayout.withAll(before, 110)
        assertEquals(110, SizeLayout.common(after))
        assertEquals(110, after["tile:clock"])
        assertEquals(120, after["clock:TIME"])
    }

    @Test
    fun defaultRemovesTheAreaKeys() {
        val after = SizeLayout.withAll(SizeLayout.withAll(emptyMap(), 120), 100)
        assertEquals(emptyMap<String, Int>(), after)
    }

    @Test
    fun differentAreasAreMixedAndNotCombined() {
        val s = mapOf("DASHBOARD" to 110)
        assertNull(SizeLayout.common(s))
        assertFalse(SizeLayout.looksCombined(s))
    }

    @Test
    fun tileOrClockTuningIsNotCombinedSoItStaysVisible() {
        assertFalse(SizeLayout.looksCombined(mapOf("tile:weather" to 110)))
        assertFalse(SizeLayout.looksCombined(mapOf("clock:DATE" to 90)))
    }
}
