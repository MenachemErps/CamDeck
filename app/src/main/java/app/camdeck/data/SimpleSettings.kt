package app.camdeck.data

/*
 * Settings that are one control by default and many on request (Dec 16). The Colors page and the Text size page used to open with every part
 * on its own (ten color cards, twenty-four size rows). Now each starts with one control that sets all the parts together, and a switch
 * ("Color each part separately", "Set each area's size separately") brings the old per-part controls back. Nothing a person could set before
 * is gone, and what was already set stays visible: the switch starts on when what is saved differs between the parts
 * ([TintLayout.looksCombined], [SizeLayout.looksCombined]).
 *
 * The one control only writes the same value into every part it covers, so the code that draws the colors and the text sizes is untouched.
 * No Android in here, so it is unit tested (SimpleSettingsTest).
 */

/** The colors page: which parts the one "Main color" covers, and how the saved values are read and written. */
object TintLayout {
    /**
     * The big surfaces: the time block, the Hebrew date block, the month calendar tile and the Zmanim card. The highlights on top of them (events,
     * holiday days, Shabbos, today, the zman boxes) keep their own colors until each part is colored separately. These are the keys of
     * [app.camdeck.ui.TintSlot].
     */
    val MAIN_KEYS: List<String> = listOf("time", "hebrew", "calTile", "zmanTile")

    /** The color all main parts share: 0 when none has one (Automatic), the color when they all have the same, null when they differ. */
    fun commonColor(tints: Map<String, Int>): Int? = MAIN_KEYS.map { tints[it] ?: 0 }.distinct().singleOrNull()

    /** The strength (opacity, 10..100) all main parts share, 100 when none is set, null when they differ. */
    fun commonStrength(strengths: Map<String, Int>): Int? = MAIN_KEYS.map { strengths[it] ?: 100 }.distinct().singleOrNull()

    /** True when nothing is saved that one control couldn't show: only main parts, all alike. */
    fun looksCombined(tints: Map<String, Int>, strengths: Map<String, Int>): Boolean =
        tints.keys.all { it in MAIN_KEYS } && strengths.keys.all { it in MAIN_KEYS } &&
            commonColor(tints) != null && commonStrength(strengths) != null

    /** [tints] with every main part set to [argb] (or back to Automatic when null). Other parts are left as they are. */
    fun withColor(tints: Map<String, Int>, argb: Int?): Map<String, Int> =
        tints.filterKeys { it !in MAIN_KEYS } + (if (argb == null) emptyMap() else MAIN_KEYS.associateWith { argb })

    /** [strengths] with every main part set to [percent] (100 = solid, stored as nothing). Other parts are left as they are. */
    fun withStrength(strengths: Map<String, Int>, percent: Int): Map<String, Int> =
        strengths.filterKeys { it !in MAIN_KEYS } + (if (percent >= 100) emptyMap() else MAIN_KEYS.associateWith { percent.coerceIn(10, 100) })
}

/**
 * The text size page. [AREA_KEYS] are the names of the text areas the one "All text" control covers (the dashboard, Settings and the detail
 * views: the names of [app.camdeck.ui.TextArea]). The finer tuning on top of the dashboard ("tile:..." and "clock:...") is only in the
 * per-area view; the unit test checks this list against the enum so they can't drift apart.
 */
object SizeLayout {
    val AREA_KEYS: List<String> = listOf(
        "DASHBOARD", "SETTINGS", "FACT", "VORT", "EVENT_DETAILS", "PHOTO_VIEWER", "FORECAST", "CALENDAR", "EVENT_EDITOR",
    )

    /** The percent every area shares (100 when none is set), or null when they differ. */
    fun common(sizes: Map<String, Int>): Int? = AREA_KEYS.map { sizes[it] ?: 100 }.distinct().singleOrNull()

    /** True when nothing is saved that one control couldn't show: no tile or clock-line tuning, and the areas all alike. */
    fun looksCombined(sizes: Map<String, Int>): Boolean =
        sizes.keys.none { it.startsWith("tile:") || it.startsWith("clock:") } && common(sizes) != null

    /** [sizes] with every area set to [percent] (100 = the default, stored as nothing). The tile and clock-line tuning is left as it is. */
    fun withAll(sizes: Map<String, Int>, percent: Int): Map<String, Int> =
        sizes.filterKeys { it !in AREA_KEYS } + (if (percent == 100) emptyMap() else AREA_KEYS.associateWith { percent })
}
