package app.camdeck.ui

import app.camdeck.info.HolidayItem
import java.time.LocalDate

/**
 * The line under the Hebrew date on the clock: the day's holidays, Rosh Chodesh, the day of Chanukah and this week's parsha.
 *
 * How it is put together, so it reads well in every case:
 *  - [day] is the civil date whose daytime the Hebrew date shown belongs to. After shkiah the clock already shows the next
 *    Hebrew date ("ליל ..."), so the caller passes tomorrow then, and the line moves with the date above it (before, the date
 *    rolled to Rosh Chodesh at night while the line still showed nothing, or still showed yesterday).
 *  - Order of importance, so the most important item comes first when the line is cut: Yom Tov and major holidays, the day of
 *    Chanukah, Rosh Chodesh, other holidays and minor days (fasts, Chag HaBanot, modern days), then the parsha.
 *  - Chanukah is written as the day it is ("ו׳ דחנוכה", "זאת חנוכה" on the eighth day; "Chanukah day 6"), computed from the
 *    Hebrew date by the caller ([chanukah]). Hebcal's own Chanukah entries are about the candles of the evening ("חנוכה: ז׳ נרות"
 *    during the sixth day), which looked wrong next to the date, so they are left out.
 *  - The parsha is the one read on the coming Shabbos (within 7 days of [day], so it changes on Motzaei Shabbos).
 *  - Each item is kept on one line ([keepTogether]): the spaces inside it become no-break spaces, so the line can only wrap
 *    between items. Before, "חנוכה: ז׳ | נרות" was split over two lines. A very long name (over [UNBREAKABLE_MAX] characters)
 *    keeps its spaces, so it can still wrap rather than be cut on a narrow clock.
 *  - The same text never shows twice.
 *
 * [buildItems] gives the same entries with what each one is, for the chips on the clock ([ClockExtraChips]).
 *
 * Pure Kotlin (ClockExtrasTest); Hebcal's data comes in as [HolidayItem]s.
 */
internal object ClockExtras {
    const val NBSP = "\u00A0"
    const val UNBREAKABLE_MAX = 24
    private val SPACES = Regex("\\s+")

    /** What an entry is, most important first ([rank] is the sort order). The chips on the clock are drawn from it. */
    enum class Kind(val rank: Int) { MAJOR(0), CHANUKAH(1), ROSH_CHODESH(2), OTHER(3), PARSHA(4) }

    /** One entry of the line: [text] exactly as [build] returns it, and what it is. [chanukahDay] (1-8) is set only on the Chanukah entry. */
    data class Item(val text: String, val kind: Kind, val chanukahDay: Int? = null)

    /** Hebcal's Chanukah candle entries ("Chanukah: 3 Candles", "Chanukah: 8th Day"). */
    fun isChanukah(item: HolidayItem): Boolean = item.title.startsWith("Chanukah", ignoreCase = true)

    /** The items of the line for [day], most important first, each kept on one line. [hebrew]: Hebcal's Hebrew names. */
    fun build(items: List<HolidayItem>, day: LocalDate, chanukah: String?, hebrew: Boolean): List<String> =
        buildItems(items, day, chanukah, null, hebrew).map { it.text }

    /** Same line as [build], but each entry also says what it is; [chanukahDay] (1-8) goes with the [chanukah] label. */
    fun buildItems(items: List<HolidayItem>, day: LocalDate, chanukah: String?, chanukahDay: Int?, hebrew: Boolean): List<Item> {
        val ranked = ArrayList<Item>()
        for (it in items) {
            if (it.date != day || isChanukah(it)) continue
            val kind = when {
                it.category == "roshchodesh" -> Kind.ROSH_CHODESH
                it.category != "holiday" -> continue
                it.major -> Kind.MAJOR
                else -> Kind.OTHER
            }
            ranked += Item(name(it, hebrew), kind)
        }
        if (!chanukah.isNullOrBlank()) ranked += Item(chanukah, Kind.CHANUKAH, chanukahDay)
        items.firstOrNull { it.category == "parashat" && !it.date.isBefore(day) && it.date.isBefore(day.plusDays(7)) }?.let {
            ranked += Item(if (hebrew && it.hebrew.isNotBlank()) it.hebrew else "Parshas " + it.title.removePrefix("Parashat "), Kind.PARSHA)
        }
        return ranked.sortedBy { it.kind.rank }.map { it.copy(text = keepTogether(it.text)) }.filter { it.text.isNotEmpty() }.distinctBy { it.text }
    }

    private fun name(it: HolidayItem, hebrew: Boolean): String = if (hebrew && it.hebrew.isNotBlank()) it.hebrew else it.title

    /** [s] with its inner spaces made no-break spaces (unless it is very long), so a line never wraps inside it. */
    fun keepTogether(s: String): String {
        val t = s.trim().replace(SPACES, " ")
        return if (t.length > UNBREAKABLE_MAX) t else t.replace(" ", NBSP)
    }
}
