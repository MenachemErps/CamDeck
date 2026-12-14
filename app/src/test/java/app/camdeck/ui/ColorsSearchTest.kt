package app.camdeck.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorsSearchTest {
    private val all = SettingsIndex.all

    @Test
    fun transparencyIsFoundOnTheColorsPageAndTheOldNameStillFindsIt() {
        val r = SettingsSearch.search("transparency", all)
        assertEquals(SettingsPage.COLORS, r.first().page)
        assertEquals("Transparency", r.first().label)
        // The slider used to be called Strength.
        assertTrue(SettingsSearch.search("strength", all).any { it.page == SettingsPage.COLORS && it.label == "Transparency" })
        assertTrue(SettingsSearch.search("opacity", all).any { it.label == "Transparency" })
    }

    @Test
    fun brightnessSaturationAndTextColorAreFoundOnTheColorsPage() {
        assertTrue(SettingsSearch.search("brightness", all).any { it.page == SettingsPage.COLORS && it.label == "Brightness" })
        assertTrue(SettingsSearch.search("saturation", all).any { it.page == SettingsPage.COLORS && it.label == "Saturation" })
        val text = SettingsSearch.search("text color", all)
        assertEquals(SettingsPage.COLORS, text.first().page)
        assertEquals("Text color", text.first().label)
    }

    @Test
    fun theCalendarTilesAreFoundByTheirNames() {
        assertTrue(SettingsSearch.search("shabbos days", all).any { it.page == SettingsPage.COLORS && it.label == "Shabbos days" })
        assertTrue(SettingsSearch.search("saturday", all).any { it.page == SettingsPage.COLORS && it.label == "Shabbos days" })
        assertTrue(SettingsSearch.search("holiday days", all).any { it.page == SettingsPage.COLORS })
    }
}
