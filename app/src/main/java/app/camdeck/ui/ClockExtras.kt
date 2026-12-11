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
 * Pure Kotlin (ClockExtrasTest); Hebcal's data comes in as [HolidayItem]s.
 */
internal object ClockExtras {
    const val NBSP = "\u00A0"
    const val UNBREAKABLE_MAX = 24
    private val SPACES = Regex("\\s+")

    private const val RANK_MAJOR = 0
    private const val RANK_CHANUKAH = 1
    private const val RANK_ROSH_CHODESH = 2
    private const val RANK_OTHER = 3
    private const val RANK_PARSHA = 4

    /** Hebcal's Chanukah candle entries ("Chanukah: 3 Candles", "Chanukah: 8th Day"). */
    fun isChanukah(item: HolidayItem): Boolean = item.title.startsWith("Chanukah", ignoreCase = true)

    /** The items of the line for [day], most important first, each kept on one line. [hebrew]: Hebcal's Hebrew names. */
    fun build(items: List<HolidayItem>, day: LocalDate, chanukah: String?, hebrew: Boolean): List<String> {
        val ranked = ArrayList<Pair<Int, String>>()
        for (it in items) {
            if (it.date != day || isChanukah(it)) continue
            val rank = when {
                it.category == "roshchodesh" -> RANK_ROSH_CHODESH
                it.category != "holiday" -> continue
                it.major -> RANK_MAJOR
                else -> RANK_OTHER
            }
            ranked += rank to name(it, hebrew)
        }
        if (!chanukah.isNullOrBlank()) ranked += RANK_CHANUKAH to chanukah
        items.firstOrNull { it.category == "parashat" && !it.date.isBefore(day) && it.date.isBefore(day.plusDays(7)) }?.let {
            ranked += RANK_PARSHA to if (hebrew && it.hebrew.isNotBlank()) it.hebrew else "Parshas " + it.title.removePrefix("Parashat ")
        }
        return ranked.sortedBy { it.first }.map { keepTogether(it.second) }.filter { it.isNotEmpty() }.distinct()
    }

    private fun name(it: HolidayItem, hebrew: Boolean): String = if (hebrew && it.hebrew.isNotBlank()) it.hebrew else it.title

    /** [s] with its inner spaces made no-break spaces (unless it is very long), so a line never wraps inside it. */
    fun keepTogether(s: String): String {
        val t = s.trim().replace(SPACES, " ")
        return if (t.length > UNBREAKABLE_MAX) t else t.replace(" ", NBSP)
    }
}
