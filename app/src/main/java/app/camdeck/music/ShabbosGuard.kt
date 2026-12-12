package app.camdeck.music

import android.os.SystemClock
import app.camdeck.data.AppSettings
import app.camdeck.data.ExtraPrefs
import app.camdeck.data.Extras
import app.camdeck.data.Prefs
import app.camdeck.info.HebcalMonth
import app.camdeck.util.EventLog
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
 * [blockedNow], [windowNow] and [nextWindow] never throw. Every caller (CamDeck's own player, the Zemer remote, backup restore,
 * the Shabbos home layout) relies on that, so the fail-safe lives here once instead of in each caller. If the full calculation
 * fails, only the safety net of step 2 is used (worked out the same way, with the same margins); if even that fails, Friday noon
 * to Saturday 11:59 PM. If the setting itself can't be read, the lock counts as on.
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
        val before: Int,
        val after: Int,
        val data: Any?,
    ) {
        fun same(o: CacheKey?): Boolean = o != null && o.day == day && o.lat == lat && o.lon == lon &&
            o.candleMinutes == candleMinutes && o.before == before && o.after == after && o.data === data
    }

    /** Windows together with the inputs they were worked out from; replaced as a whole, never field by field. */
    private class Cached(val key: CacheKey, val windows: List<Window>)

    @Volatile private var cached: Cached? = null

    /** When a failure was last logged (elapsed ms), so a failure asked about twice a second doesn't flood the log. */
    @Volatile private var failLoggedAt = 0L
    private const val FAIL_LOG_EVERY_MS = 10 * 60_000L

    fun windows(
        now: LocalDateTime = LocalDateTime.now(),
        s: AppSettings = Prefs.current,
        x: Extras = ExtraPrefs.current,
    ): List<Window> {
        val data = HebcalMonth.data.value
        // Keyed on the two margins only, not the whole Extras: before, any unrelated setting change (a home-screen edit, a photo
        // setting) made the next check work everything out again.
        val key = CacheKey(now.toLocalDate(), s.weatherLat, s.weatherLon, s.candleMinutes, x.musicBlockBeforeMin, x.musicBlockAfterMin, data)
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

        val fri = lastFriday(now)
        out += plainShabbos(fri, s, before, after)
        out += plainShabbos(fri.plusDays(7), s, before, after)
        return out.sortedBy { it.start }
    }

    private fun lastFriday(now: LocalDateTime): LocalDate {
        var fri = now.toLocalDate()
        while (fri.dayOfWeek != DayOfWeek.FRIDAY) fri = fri.minusDays(1)
        return fri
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
        return noonToNight(fri)
    }

    /** The widest plain Shabbos: Friday noon to Saturday 11:59 PM. Needs nothing but the date. */
    private fun noonToNight(fri: LocalDate): Window = Window(fri.atTime(12, 0), fri.plusDays(1).atTime(23, 59), true)

    private fun logFailure(what: String, e: Exception) {
        val t = SystemClock.elapsedRealtime()
        if (failLoggedAt != 0L && t - failLoggedAt < FAIL_LOG_EVERY_MS) return
        failLoggedAt = t
        try {
            EventLog.log("Music", "Shabbos lock: " + what + " failed (" + e.javaClass.simpleName + "); using the plain Shabbos times")
        } catch (_: Exception) {
        }
    }

    /**
     * Only the safety net: this week's and next week's Shabbos from sunset, with the configured margins. Used when the full
     * calculation fails. Yom Tov can't be known here (it comes from the Hebcal data), the same as with no internet.
     */
    private fun fallbackWindows(now: LocalDateTime): List<Window> {
        val fri = lastFriday(now)
        val s = try { Prefs.current } catch (_: Exception) { null }
        val x = try { ExtraPrefs.current } catch (_: Exception) { null }
        val before = (x?.musicBlockBeforeMin ?: 0).coerceIn(0, 120).toLong()
        val after = (x?.musicBlockAfterMin ?: 0).coerceIn(0, 120).toLong()
        return listOf(fri, fri.plusDays(7)).map { f ->
            try {
                if (s != null) plainShabbos(f, s, before, after) else noonToNight(f)
            } catch (e: Exception) {
                logFailure("working out sunset", e)
                noonToNight(f)
            }
        }
    }

    /** [windows], or the safety net when that fails. Never throws. */
    private fun safeWindows(now: LocalDateTime): List<Window> = try {
        windows(now)
    } catch (e: Exception) {
        logFailure("the full calculation", e)
        fallbackWindows(now)
    }

    /** Whether the lock is switched on in Settings. If the setting can't be read, it counts as on. */
    private fun lockOn(): Boolean = try {
        ExtraPrefs.current.musicShabbosBlock
    } catch (e: Exception) {
        logFailure("reading the setting", e)
        true
    }

    /**
     * The Shabbos / Yom Tov window [now] is in (with the music lock's margins), whether or not the music lock is switched on.
     * Used by the Shabbos home layout. Never throws.
     */
    fun windowNow(now: LocalDateTime = LocalDateTime.now()): Window? =
        safeWindows(now).filter { !now.isBefore(it.start) && now.isBefore(it.end) }.maxByOrNull { it.end }

    /** The lock in effect now, or null. Null also when the lock is turned off in Settings. Never throws. */
    fun blockedNow(now: LocalDateTime = LocalDateTime.now()): Window? {
        if (!lockOn()) return null
        return windowNow(now)
    }

    /** The next lock to start after [now], or null. Never throws. */
    fun nextWindow(now: LocalDateTime = LocalDateTime.now()): Window? =
        safeWindows(now).filter { it.start.isAfter(now) }.minByOrNull { it.start }
}
