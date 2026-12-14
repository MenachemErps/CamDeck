package app.camdeck.ui

import androidx.compose.ui.graphics.Color

/**
 * The colors of the groups of pages in the Settings list. The list has no group headings: the icon of every row has its group's color, so a group
 * still reads as a block (Display blue, Cameras teal, Calendar & events green, Zmanim & weather amber, Media & AI orange, Always on pink, Device &
 * maintenance slate). The base colors are the one-tap colors of the Colors page without purple (which is left out on purpose), toned down by
 * [SATURATION]. The rows themselves are neutral, like the Pixel's Settings app ([SettingsLook]); only the icons carry the color. The group names
 * are still shown in the line above a page (`Cameras \u2192 UniFi detections`) and under the search results.
 *
 * A group gets the color of its place in [SettingsPage.groups]; [GROUP_COLORS] must have at least as many colors as there are groups (a test says so), and a
 * group beyond the end would simply start the list of colors again.
 */
object SettingsTiles {
    /** 0xAARRGGBB, one per group, in the order of the groups. These are the Colors page's colors; what the list draws is [tamedRgb]. */
    val GROUP_COLORS: List<Long> = listOf(
        0xFF3D7BD9, // blue
        0xFF1FA89A, // teal
        0xFF3FA356, // green
        0xFFE0A526, // amber
        0xFFE5782F, // orange
        0xFFD9548F, // pink
        0xFF6B7C93, // slate
    )

    /** Percent of its own saturation a group color loses in the list (-45: a little over half of it is left). */
    const val SATURATION = -45

    /** The place of [group] among the groups of [SettingsPage.groups]; 0 for a group that isn't one. */
    fun groupNumber(group: String): Int = SettingsPage.groups().indexOfFirst { it.first == group }.coerceAtLeast(0)

    /** The 0xRRGGBB of [group]'s color as the list draws it: the base color with its saturation lowered by [SATURATION]. */
    fun tamedRgb(group: String): Int =
        TintMath.adjust(GROUP_COLORS[groupNumber(group) % GROUP_COLORS.size].toInt() and 0xFFFFFF, 0, SATURATION)

    fun colorOf(group: String): Color = Color(0xFF000000.toInt() or tamedRgb(group))

    fun colorOf(page: SettingsPage): Color = colorOf(page.group)
}
