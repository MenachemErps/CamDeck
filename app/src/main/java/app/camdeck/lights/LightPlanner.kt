package app.camdeck.lights

import app.camdeck.info.HebrewDate
import app.camdeck.info.inIsrael
import app.camdeck.util.SunCalc
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

/** One thing a switch should do at one moment. */
data class PlannedEvent(
    val at: LocalDateTime,
    val deviceId: String,
    val on: Boolean,
    val brightness: Int,
    val stepName: String,
    val occasion: Occasion,
)

/**
 * Works out, on the tablet with no internet, when each step of the plan happens:
 *  - which days are Shabbos and Yom Tov (Yom Tov from Android's built-in Hebrew calendar; outside
 *    Israel the second days too, inside Israel one day, like the rest of CamDeck);
 *  - the zmanim for those days (sunset / sunrise / tzeis 8.5° from [SunCalc] for the weather
 *    location, good to about a minute; candle lighting = sunset minus the minutes set in
 *    Settings → Zmanim, or tzeis on the second night of Yom Tov and after Shabbos).
 */
class LightPlanner(private val lat: Double?, private val lon: Double?, private val candleMinutes: Int) {
    private val israel = lat != null && lon != null && inIsrael(lat, lon)

    val hasLocation: Boolean get() = lat != null && lon != null

    /** 1 or 2 when [date] is the first or second day of Yom Tov, else 0. Yom Kippur counts as a first day. */
    fun yomTovDay(date: LocalDate): Int {
        val p = HebrewDate.partsOf(date)
        val second = if (israel) 0 else 2
        return when (p.month) {
            0 -> when (p.day) { // Tishrei
                1 -> 1
                2 -> 2 // Rosh Hashanah is two days everywhere
                10, 15, 22 -> 1
                16, 23 -> second
                else -> 0
            }
            7 -> when (p.day) { // Nisan
                15, 21 -> 1
                16, 22 -> second
                else -> 0
            }
            9 -> when (p.day) { // Sivan
                6 -> 1
                7 -> second
                else -> 0
            }
            else -> 0
        }
    }

    fun isHoly(date: LocalDate): Boolean = date.dayOfWeek == DayOfWeek.SATURDAY || yomTovDay(date) > 0

    fun occasion(date: LocalDate): Occasion? = when (yomTovDay(date)) {
        1 -> Occasion.YT1
        2 -> Occasion.YT2
        else -> if (date.dayOfWeek == DayOfWeek.SATURDAY) Occasion.SHABBOS else null
    }

    /** The steps a day of this kind uses: its own, or (when it has none) Yom Tov day 1's, then Shabbos's. */
    fun stepsFor(occ: Occasion, all: List<LightStep>): List<LightStep> {
        val own = all.filter { it.occasion == occ }
        if (own.isNotEmpty() || occ == Occasion.SHABBOS) return own
        if (occ == Occasion.YT2) {
            val first = all.filter { it.occasion == Occasion.YT1 }
            if (first.isNotEmpty()) return first
        }
        return all.filter { it.occasion == Occasion.SHABBOS }
    }

    /** Which plan [occ] borrows when it has no steps of its own, or null. */
    fun borrowsFrom(occ: Occasion, all: List<LightStep>): Occasion? {
        if (occ == Occasion.SHABBOS || all.any { it.occasion == occ }) return null
        if (occ == Occasion.YT2 && all.any { it.occasion == Occasion.YT1 }) return Occasion.YT1
        return Occasion.SHABBOS
    }

    fun sunset(d: LocalDate): LocalDateTime? = if (lat != null && lon != null) SunCalc.sunset(d, lat, lon) else null
    fun sunrise(d: LocalDate): LocalDateTime? = if (lat != null && lon != null) SunCalc.sunrise(d, lat, lon) else null
    fun tzeis(d: LocalDate): LocalDateTime? = if (lat != null && lon != null) SunCalc.tzeis(d, lat, lon) else null

    /**
     * Candle lighting on the evening of [day]: sunset minus the candle minutes, except when [day]
     * is itself Shabbos, or Yom Tov running into a second day of Yom Tov: then lighting is after
     * tzeis (from an existing flame).
     */
    fun candles(day: LocalDate): LocalDateTime? {
        val next = day.plusDays(1)
        // Before Shabbos it's always before sunset, even when Friday is Yom Tov.
        val afterTzeis = isHoly(day) && (day.dayOfWeek == DayOfWeek.SATURDAY || next.dayOfWeek != DayOfWeek.SATURDAY)
        return if (afterTzeis) tzeis(day) else sunset(day)?.minusMinutes(candleMinutes.toLong())
    }

    /**
     * When [step] happens for the holy day [holy]. Night-before steps with a set time before noon
     * are taken as after midnight (so "1:00" on Friday night means early Shabbos morning).
     */
    fun timeOf(step: LightStep, holy: LocalDate): LocalDateTime? {
        val base = if (step.part == Part.EVE) holy.minusDays(1) else holy
        val off = step.minutes.toLong()
        val t = when (step.anchor) {
            Anchor.CLOCK -> {
                val c = base.atStartOfDay().plusMinutes(off)
                if (step.part == Part.EVE && step.minutes < 12 * 60) c.plusDays(1) else c
            }
            Anchor.CANDLES -> candles(base)?.plusMinutes(off)
            Anchor.SUNSET -> sunset(base)?.plusMinutes(off)
            Anchor.TZEIS -> tzeis(base)?.plusMinutes(off)
            Anchor.SUNRISE -> sunrise(base)?.plusMinutes(off)
        }
        return t?.withSecond(0)?.withNano(0)
    }

    /** Everything planned after [from] up to and including [to], one entry per switch per minute. */
    fun events(cfg: LightConfig, from: LocalDateTime, to: LocalDateTime): List<PlannedEvent> {
        val ids = cfg.devices.map { it.id }.toSet()
        val out = LinkedHashMap<String, PlannedEvent>()
        var d = from.toLocalDate().minusDays(1)
        val last = to.toLocalDate().plusDays(2)
        while (!d.isAfter(last)) {
            val occ = occasion(d)
            if (occ != null) {
                for (step in stepsFor(occ, cfg.steps)) {
                    val t = timeOf(step, d) ?: continue
                    if (!t.isAfter(from) || t.isAfter(to)) continue
                    for (a in step.actions) {
                        if (a.deviceId !in ids) continue
                        out["${a.deviceId}@$t"] = PlannedEvent(t, a.deviceId, a.on, if (a.on) a.brightness.coerceIn(1, 100) else 0, step.name, occ)
                    }
                }
            }
            d = d.plusDays(1)
        }
        return out.values.sortedBy { it.at }
    }

    /**
     * True from half an hour before candle lighting until 20 minutes after tzeis at the end of
     * Shabbos / Yom Tov. CamDeck writes nothing to the switches then. Without a location it plays
     * safe: from Friday / Erev Yom Tov noon to Shabbos / Yom Tov night.
     */
    fun locked(now: LocalDateTime): Boolean {
        val today = now.toLocalDate()
        if (isHoly(today)) {
            val end = tzeis(today)?.plusMinutes(20) ?: today.atTime(21, 0)
            if (now.isBefore(end)) return true
        }
        if (isHoly(today.plusDays(1))) {
            val start = candles(today)?.minusMinutes(30) ?: today.atTime(12, 0)
            if (!now.isBefore(start)) return true
        }
        return false
    }
}
