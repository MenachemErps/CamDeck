package app.camdeck.ui

/**
 * The look of the page list in Settings, in the style of the Pixel's Settings app: the pages of a group are rows in one rounded block, with a big
 * round corner at the top of the first row and the bottom of the last, small corners between rows, a thin gap between them and a bigger one between
 * groups. Each row has an icon, the page's name and a one-line description ([SettingsSubtitles]). Pure (no Compose), so it is unit tested.
 */
object SettingsLook {
    /** The corner at the outer ends of a block of rows. */
    const val OUTER_DP = 24

    /** The corner between two rows of a block. */
    const val INNER_DP = 6

    /** The gap between two rows of a block, and between two blocks. */
    const val ROW_GAP_DP = 2
    const val GROUP_GAP_DP = 14

    /** The top corners of row [index] of [count]: big for the first row, small otherwise. */
    fun topCorner(index: Int, count: Int): Int = if (index <= 0) OUTER_DP else INNER_DP

    /** The bottom corners of row [index] of [count]: big for the last row, small otherwise. A block of one row is round at both ends. */
    fun bottomCorner(index: Int, count: Int): Int = if (index >= count - 1) OUTER_DP else INNER_DP
}

/** The one-line description under the name of a page in the list. Every page has one (the `when` has to cover them all). */
object SettingsSubtitles {
    fun of(page: SettingsPage): String = when (page) {
        SettingsPage.LAYOUT -> "Grid, brightness, orientation"
        SettingsPage.CLOCK -> "Time, Hebrew date, parsha"
        SettingsPage.COLORS -> "Colors, transparency, text"
        SettingsPage.WIDGETS -> "Android widgets on the display"
        SettingsPage.CAMERAS -> "Streams, login, frozen picture"
        SettingsPage.DETECTIONS -> "Strip, how many, how long"
        SettingsPage.UNIFI -> "Console, API key, status"
        SettingsPage.MOTION -> "Zones, sensitivity, animals"
        SettingsPage.PIP -> "A small second camera"
        SettingsPage.MONTH -> "Calendar tile and agenda"
        SettingsPage.EVENTS -> "Your events and reminders"
        SettingsPage.INVITES -> "Scan an invitation"
        SettingsPage.TABLET_CAL -> "Calendars, backup, sync"
        SettingsPage.ZMANIM -> "Times, candle lighting, source"
        SettingsPage.WEATHER -> "Source, units, your town"
        SettingsPage.LOCATION -> "Your town"
        SettingsPage.MUSIC -> "Shares, Zemer, Shabbos lock"
        SettingsPage.PHOTOS -> "Photo source, Photo check"
        SettingsPage.AI -> "AI keys for scanning"
        SettingsPage.STAY -> "Auto return, boot, permissions"
        SettingsPage.PINS -> "Settings PIN, lights PIN"
        SettingsPage.OWNER -> "Kiosk mode (advanced)"
        SettingsPage.UPDATES -> "Check for and install updates"
        SettingsPage.BACKUP -> "Backup, restore, API keys"
        SettingsPage.DIAGNOSTICS -> "Log and more logging"
        SettingsPage.PAUSED -> "Features on hold"
        SettingsPage.ABOUT -> "Version and credits"
    }
}
