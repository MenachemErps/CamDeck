package app.camdeck.info

import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Which "Shabbos/Yom Tov ends" time to show, and whether that Shabbos / Yom Tov is in progress. Pure, for tests.
 *
 * Rules (owner, Dec 12):
 *  - Outside Shabbos / Yom Tov only the coming Shabbos's end is shown, never a midweek Yom Tov's end.
 *  - From candle lighting until it ends, the end of the Shabbos / Yom Tov in progress is shown (a Yom Tov end only then)
 *    and the views highlight it, the same way the next weekday zman is highlighted.
 *  - After Shabbos ends, that Saturday's time stays for the rest of the day (dimmed by the views), as before.
 *  - [offsetMin] > 0 replaces the source's time with shkiah of that day plus that many minutes (the user's custom,
 *    Settings → Zmanim). When shkiah for that day isn't on the tablet, the source's time is kept.
 */
object ShabbosEnds {

    /** [yomTov] is true when [time] ends a Yom Tov that is not on Shabbos (the label then says Yom Tov). */
    data class Pick(val time: LocalDateTime, val inProgress: Boolean, val yomTov: Boolean)

    /** Longest run of Shabbos / Yom Tov days (Yom Tov joined to Shabbos is three days). */
    private const val MAX_HOURS = 80L

    fun adjust(end: LocalDateTime, offsetMin: Int, shkiah: (LocalDate) -> LocalDateTime?): LocalDateTime {
        if (offsetMin <= 0) return end
        return shkiah(end.toLocalDate())?.plusMinutes(offsetMin.toLong()) ?: end
    }

    fun pick(
        ends: List<LocalDateTime>,
        candles: List<LocalDateTime>,
        now: LocalDateTime,
        offsetMin: Int = 0,
        shkiah: (LocalDate) -> LocalDateTime? = { null },
    ): Pick? {
        val today = now.toLocalDate()
        val all = ends.map { adjust(it, offsetMin, shkiah) }.distinct().sorted()
        val nextEnd = all.firstOrNull { it.isAfter(now) }
        val lastCandle = candles.filter { !it.isAfter(now) }.maxOrNull()
        val lastEnd = all.lastOrNull { !it.isAfter(now) }
        if (nextEnd != null && lastCandle != null) {
            // Candles lit on the same date as an end belong to a Yom Tov that starts right after it (motzei Shabbos into Yom Tov).
            val started = lastEnd == null || lastCandle.isAfter(lastEnd) || lastCandle.toLocalDate() == lastEnd.toLocalDate()
            if (started && Duration.between(lastCandle, nextEnd).toHours() < MAX_HOURS) {
                return Pick(nextEnd, true, nextEnd.dayOfWeek != DayOfWeek.SATURDAY)
            }
        }
        val shabbos = all.filter { it.dayOfWeek == DayOfWeek.SATURDAY }
        val t = shabbos.firstOrNull { it.toLocalDate() == today } ?: shabbos.firstOrNull { it.isAfter(now) } ?: return null
        return Pick(t, false, false)
    }
}
