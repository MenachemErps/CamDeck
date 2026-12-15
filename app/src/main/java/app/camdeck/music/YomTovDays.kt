package app.camdeck.music

import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Which days are Yom Tov, worked out on the tablet from the Hebrew date alone (review SG-2). Pure, so it is unit tested.
 *
 * Used as an offline safety net for the music lock: Hebcal's candle-lighting and havdalah times stay the main source, but when they
 * haven't been downloaded (no internet, Hebcal blocked by a filter) a midweek Yom Tov used to have no lock at all. Months use ICU's
 * numbering (Tishrei 0, Nisan 7, Sivan 9). Yom Kippur is included: music is off then too.
 */
object YomTovDays {
    private const val TISHREI = 0
    private const val NISAN = 7
    private const val SIVAN = 9

    fun isYomTov(month: Int, day: Int, israel: Boolean): Boolean = when (month) {
        // Rosh Hashana is two days everywhere.
        TISHREI -> day == 1 || day == 2 || day == 10 || day == 15 || day == 22 || (!israel && (day == 16 || day == 23))
        NISAN -> day == 15 || day == 21 || (!israel && (day == 16 || day == 22))
        SIVAN -> day == 6 || (!israel && day == 7)
        else -> false
    }

    /**
     * Runs of consecutive locked days among [days] (sorted, consecutive civil dates) where [yomTov] says the daytime of a date is Yom
     * Tov. A Shabbos right before or after a run joins it, so Yom Tov next to Shabbos is one lock. Each run is (first day, last day).
     */
    fun runs(days: List<LocalDate>, yomTov: (LocalDate) -> Boolean): List<Pair<LocalDate, LocalDate>> {
        val out = ArrayList<Pair<LocalDate, LocalDate>>()
        var start: LocalDate? = null
        var last: LocalDate? = null
        for (d in days) {
            if (yomTov(d)) {
                if (start == null) start = d
                last = d
            } else if (start != null && last != null) {
                out += widen(start, last)
                start = null
                last = null
            }
        }
        if (start != null && last != null) out += widen(start, last)
        return out
    }

    private fun widen(first: LocalDate, last: LocalDate): Pair<LocalDate, LocalDate> {
        val a = if (first.minusDays(1).dayOfWeek == DayOfWeek.SATURDAY) first.minusDays(1) else first
        val b = if (last.plusDays(1).dayOfWeek == DayOfWeek.SATURDAY) last.plusDays(1) else last
        return a to b
    }
}
