package app.camdeck.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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
    fun theColorsAreFullyOpaqueAndNoneIsPurple() {
        for (c in SettingsTiles.GROUP_COLORS) {
            assertEquals(0xFFL, (c shr 24) and 0xFFL)
            val r = ((c shr 16) and 0xFFL).toInt()
            val g = ((c shr 8) and 0xFFL).toInt()
            val b = (c and 0xFFL).toInt()
            // Purple: more red and blue than green. (Pink and blue each have one of them clearly ahead.)
            assertTrue(Integer.toHexString(c.toInt()), !(r > g + 30 && b > g + 30 && kotlin.math.abs(r - b) < 60))
        }
    }

    @Test
    fun theColorsMatchTheNineOneTapColorsOfTheColorsPage() {
        // The same hex values as TINT_CHOICES (Blue, Teal, Green, Amber, Orange, Pink, Slate), so the list matches the rest of the app.
        val expected = listOf(0xFF3D7BD9, 0xFF1FA89A, 0xFF3FA356, 0xFFE0A526, 0xFFE5782F, 0xFFD9548F, 0xFF6B7C93)
        assertEquals(expected, SettingsTiles.GROUP_COLORS)
    }
}
