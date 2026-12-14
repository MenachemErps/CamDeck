package app.camdeck.ui

import androidx.compose.ui.graphics.Color

/**
 * The colors of the page tiles in the Settings list. The list has no group headings any more: every page is a colored tile and every group has its own
 * color, so a group still reads as a block of one color (Display blue, Cameras teal, Calendar & events green, Zmanim & weather amber, Media & AI orange,
 * Always on pink, Device & maintenance slate). The colors are the nine one-tap colors of the Colors page without purple (which is left out on purpose), so
 * the list matches the rest of the app. The group names are still shown in the line above a page (`Cameras \u2192 UniFi detections`) and in the search
 * results.
 *
 * A group gets the color of its place in [SettingsPage.groups]; [GROUP_COLORS] must have at least as many colors as there are groups (a test says so), and a
 * group beyond the end would simply start the list of colors again.
 */
object SettingsTiles {
    /** 0xAARRGGBB, one per group, in the order of the groups. */
    val GROUP_COLORS: List<Long> = listOf(
        0xFF3D7BD9, // blue
        0xFF1FA89A, // teal
        0xFF3FA356, // green
        0xFFE0A526, // amber
        0xFFE5782F, // orange
        0xFFD9548F, // pink
        0xFF6B7C93, // slate
    )

    /** The place of [group] among the groups of [SettingsPage.groups]; 0 for a group that isn't one. */
    fun groupNumber(group: String): Int = SettingsPage.groups().indexOfFirst { it.first == group }.coerceAtLeast(0)

    fun colorOf(group: String): Color = Color(GROUP_COLORS[groupNumber(group) % GROUP_COLORS.size])

    fun colorOf(page: SettingsPage): Color = colorOf(page.group)
}
