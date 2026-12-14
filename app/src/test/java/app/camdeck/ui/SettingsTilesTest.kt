package app.camdeck.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SettingsTilesTest {
    @Test
    fun everyGroupHasItsOwnColor() {
        val groups = SettingsPage.groups().map { it.first }
        // An eighth group would have to share a color, which would make two blocks of the list look like one: add a color to GROUP_COLORS when a group is added.
        assertTrue("groups ${groups.size}, colors ${SettingsTiles.GROUP_COLORS.size}", groups.size <= SettingsTiles.GROUP_COLORS.size)
        assertEquals(SettingsTiles.GROUP_COLORS.size, SettingsTiles.GROUP_COLORS.toSet().size)
        val numbers = groups.map { SettingsTiles.groupNumber(it) }
        assertEquals(groups.size, numbers.toSet().size)
    }

    @Test
    fun aGroupsNumberIsItsPlaceInTheList() {
        val groups = SettingsPage.groups().map { it.first }
        groups.forEachIndexed { i, g -> assertEquals(g, i, SettingsTiles.groupNumber(g)) }
        assertEquals(0, SettingsTiles.groupNumber("No such group"))
    }

    @Test
    fun everyPageOfAGroupHasTheGroupsColor() {
        for (p in SettingsPage.entries) assertEquals(p.key, SettingsTiles.colorOf(p.group), SettingsTiles.colorOf(p))
    }

    @Test
    fun theBaseColorsAreOpaqueAndNoneIsPurple() {
        for (c in SettingsTiles.GROUP_COLORS) {
            assertEquals(0xFFL, (c shr 24) and 0xFFL)
            val r = ((c shr 16) and 0xFFL).toInt()
            val g = ((c shr 8) and 0xFFL).toInt()
            val b = (c and 0xFFL).toInt()
            // Purple: more red and blue than green. (Pink and blue each have one of them clearly ahead.)
            assertTrue(Integer.toHexString(c.toInt()), !(r > g + 30 && b > g + 30 && abs(r - b) < 60))
        }
    }

    @Test
    fun theBaseColorsMatchTheOneTapColorsOfTheColorsPage() {
        // The same hex values as TINT_CHOICES (Blue, Teal, Green, Amber, Orange, Pink, Slate), so the list matches the rest of the app.
        val expected = listOf(0xFF3D7BD9, 0xFF1FA89A, 0xFF3FA356, 0xFFE0A526, 0xFFE5782F, 0xFFD9548F, 0xFF6B7C93)
        assertEquals(expected, SettingsTiles.GROUP_COLORS)
    }

    @Test
    fun theListsColorsAreLessSaturatedThanTheBaseColorsAndJustAsLight() {
        for (g in SettingsPage.groups().map { it.first }) {
            val base = TintMath.rgbToHsl(SettingsTiles.GROUP_COLORS[SettingsTiles.groupNumber(g)].toInt() and 0xFFFFFF)
            val tamed = TintMath.rgbToHsl(SettingsTiles.tamedRgb(g))
            assertTrue(g + ": saturation " + base[1] + " -> " + tamed[1], tamed[1] < base[1])
            // About 55% of the saturation is left (a little more or less from rounding to whole color steps).
            assertTrue(g, abs(tamed[1] - base[1] * 0.55f) < 0.03f)
            assertTrue(g, abs(tamed[2] - base[2]) < 0.02f)
        }
    }

    @Test
    fun theTonedDownColorsAreStillTheSameColorsAndStillTellTheGroupsApart() {
        val tamed = SettingsPage.groups().map { SettingsTiles.tamedRgb(it.first) }
        assertEquals(tamed.size, tamed.toSet().size)
        // Hue stays (for the colors that have enough saturation left for it to be read): blue, teal, green, amber, orange and pink.
        for (g in SettingsPage.groups().map { it.first }.take(6)) {
            val base = TintMath.rgbToHsl(SettingsTiles.GROUP_COLORS[SettingsTiles.groupNumber(g)].toInt() and 0xFFFFFF)
            val t = TintMath.rgbToHsl(SettingsTiles.tamedRgb(g))
            val diff = abs(base[0] - t[0]).let { minOf(it, 360f - it) }
            assertTrue(g + ": hue " + base[0] + " -> " + t[0], diff < 6f)
        }
    }

    @Test
    fun theTileIsALighterTintThanBeforeAndTheOpenPageIsStrongerThanTheRest() {
        assertTrue(SettingsTiles.FILL in 0.05f..0.25f)
        assertTrue(SettingsTiles.FILL_OPEN > SettingsTiles.FILL && SettingsTiles.FILL_OPEN < 0.6f)
        assertTrue(SettingsTiles.BORDER < SettingsTiles.BORDER_OPEN && SettingsTiles.BORDER_OPEN <= 1f)
        // It was 22% and 60% with 45% and a solid border.
        assertTrue(SettingsTiles.FILL < 0.22f)
        assertTrue(SettingsTiles.FILL_OPEN < 0.60f)
    }
}
