package app.camdeck.music

import app.camdeck.data.AppSettings
import app.camdeck.data.ExtraPrefs
import app.camdeck.data.Extras
import app.camdeck.data.Prefs
import app.camdeck.info.HebcalMonth
import app.camdeck.util.SunCalc
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/**
 * When music must not play: Shabbos and Yom Tov.
 *
 * 1. Hebcal's candle-lighting and havdalah times for the weather location (the same data as the
 *    calendar). These include Yom Tov and back-to-back Yom Tov / Shabbos: a lock runs from a candle
 *    lighting (minus a margin) to the next havdalah (plus a margin), skipping the second-night
 *    candle lightings inside it. When a havdalah is missing from the data, the candle lightings that
 *    follow within about a day are chained into the same run (see [YomTovChain]), so no day of a
 *    two-day Yom Tov is left unlocked.
 * 2. Safety net, always added: this week's and next week's Shabbos, worked out on the tablet
 *    (sunset minus the candle-lighting minutes, to tzeis), so it works with no internet. With no
 *    location at all, Friday noon to Saturday 11:59 PM is locked.
 *
 * When in doubt it locks: a wrong lock costs a song; a missed one is exactly what this prevents.
 *
 * The windows only change with the date, the settings or newly loaded Hebcal data, so they are
 * worked out once and reused (the player asks twice a second while music plays).
 *
 * The saved windows and what they were worked out from are kept together in one object. Before, they were two separate fields:
 * when two threads worked them out at the same moment (for example just as new Hebcal data arrived), one thread's windows could
 * end up stored under the other's inputs, and the older windows (possibly without a Yom Tov) were then reused until midnight.
 */
object ShabbosGuard {
    data class Window(val start: LocalDateTime, val end: LocalDateTime, val estimated: Boolean)

    private class CacheKey(
        val day: LocalDate,
        val lat: Double?,
        val lon: Double?,
        val candleMinutes: Int,
        val extras: Extras,
        val data: Any?,
    ) {
        fun same(o: CacheKey?): Boolean = o != null && o.day == day && o.lat == lat && o.lon == lon &&
            o.candleMinutes == candleMinutes && o.extras == extras && o.data === data
    }

    /** Windows together with the inputs they were worked out from; replaced as a whole, never field by field. */
    private class Cached(val key: CacheKey, val windows: List<Window>)

    @Volatile private var cached: Cached? = null

    fun windows(
        now: LocalDateTime = LocalDateTime.now(),
        s: AppSettings = Prefs.current,
        x: Extras = ExtraPrefs.current,
    ): List<Window> {
        val data = HebcalMonth.data.value
        val key = CacheKey(now.toLocalDate(), s.weatherLat, s.weatherLon, s.candleMinutes, x, data)
        val c = cached
        if (c != null && key.same(c.key)) return c.windows
        val w = compute(now, s, x, data)
        cached = Cached(key, w)
        return w
    }

    private fun compute(now: LocalDateTime, s: AppSettings, x: Extras, data: Map<String, List<app.camdeck.info.HolidayItem>>): List<Window> {
        val before = x.musicBlockBeforeMin.coerceIn(0, 120).toLong()
        val after = x.musicBlockAfterMin.coerceIn(0, 120).toLong()
        val out = mutableListOf<Window>()

        val ym = YearMonth.from(now)
        val items = listOf(ym.minusMonths(1), ym, ym.plusMonths(1)).flatMap { data[it.toString()].orEmpty() }
        val candles = items.filter { it.category == "candles" }.mapNotNull { it.time }
        val ends = items.filter { it.category == "havdalah" }.mapNotNull { it.time }
        for (span in YomTovChain.build(candles, ends) { estimatedEnd(it, s) }) {
            out += Window(span.start.minusMinutes(before), span.end.plusMinutes(after), span.estimated)
        }

        var fri = now.toLocalDate()
        while (fri.dayOfWeek != DayOfWeek.FRIDAY) fri = fri.minusDays(1)
        out += plainShabbos(fri, s, before, after)
        out += plainShabbos(fri.plusDays(7), s, before, after)
        return out.sortedBy { it.start }
    }

    private fun estimatedEnd(c: LocalDateTime, s: AppSettings): LocalDateTime {
        val next = c.toLocalDate().plusDays(1)
        val lat = s.weatherLat
        val lon = s.weatherLon
        if (lat != null && lon != null) SunCalc.tzeis(next, lat, lon)?.let { return it }
        return next.atTime(23, 59)
    }

    private fun plainShabbos(fri: LocalDate, s: AppSettings, before: Long, after: Long): Window {
        val lat = s.weatherLat
        val lon = s.weatherLon
        if (lat != null && lon != null) {
            val sunset = SunCalc.sunset(fri, lat, lon)
            val tzeis = SunCalc.tzeis(fri.plusDays(1), lat, lon)
            if (sunset != null && tzeis != null) {
                return Window(sunset.minusMinutes(s.candleMinutes.toLong() + before), tzeis.plusMinutes(after), true)
            }
        }
        return Window(fri.atTime(12, 0), fri.plusDays(1).atTime(23, 59), true)
    }

    /** The lock in effect now, or null. Null also when the lock is turned off in Settings. */
    fun blockedNow(now: LocalDateTime = LocalDateTime.now()): Window? {
        if (!ExtraPrefs.current.musicShabbosBlock) return null
        return windows(now).filter { !now.isBefore(it.start) && now.isBefore(it.end) }.maxByOrNull { it.end }
    }

    fun nextWindow(now: LocalDateTime = LocalDateTime.now()): Window? =
        windows(now).filter { it.start.isAfter(now) }.minByOrNull { it.start }
}
