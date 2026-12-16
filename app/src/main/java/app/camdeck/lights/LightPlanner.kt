package app.camdeck.lights

import app.camdeck.info.HebrewDate
import app.camdeck.info.inIsrael
import app.camdeck.util.SunCalc
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One thing a switch should do at one moment. */
data class PlannedEvent(
    val at: LocalDateTime,
    val deviceId: String,
    val on: Boolean,
    val brightness: Int,
    val stepName: String,
    val occasion: Occasion,
)

/** Two steps that give the same switch different orders at the same minute. */
data class PlanConflict(val deviceId: String, val text: String)

data class PlanResult(
    val events: List<PlannedEvent>,
    val conflicts: List<PlanConflict>,
    /** Steps whose time can't be worked out (for example "sunrise" on the night before). */
    val invalid: List<String>,
)

/**
 * Works out, on the tablet with no internet, when each step of the plan happens:
 *  - which days are Shabbos and Yom Tov (Yom Tov from Android's built-in Hebrew calendar; outside
 *    Israel the second days too, inside Israel one day, like the rest of CamDeck);
 *  - the zmanim for those days (sunset / sunrise / tzeis 8.5 degrees from [SunCalc] for the
 *    weather location, good to about a minute; candle lighting = sunset minus the minutes set in
 *    Settings -> Zmanim, or tzeis on the second night of Yom Tov and after Shabbos).
 *
 * [motzeiMin] is the user's own "Shabbos ends, minutes after shkiah" (Settings -> Zmanim, 0 = the source's time). The write lock
 * ([locked]) never ends before it (review pass 9: before, with 72 minutes the switches could be written to a few minutes before
 * the user's Shabbos was over). It only ever makes the lock longer.
 */
class LightPlanner(
    private val lat: Double?,
    private val lon: Double?,
    private val candleMinutes: Int,
    private val motzeiMin: Int = LightPlanner.savedMotzei(),
) {
    private val israel = lat != null && lon != null && inIsrael(lat, lon)

    val hasLocation: Boolean get() = lat != null && lon != null

    companion object {
        /** Nothing is written to the switches from this long before candle lighting. */
        const val WRITE_LOCK_MIN = 60L

        /** The lock ends this long after tzeis (or after the user's own "Shabbos ends" time, when that is later). */
        const val WRITE_UNLOCK_AFTER_MIN = 20L

        /** The saved "Shabbos ends" minutes, or 0 when they can't be read (for example in unit tests). Never throws. */
        fun savedMotzei(): Int = try {
            app.camdeck.data.ExtraPrefs.current.zMotzeiMin.coerceIn(0, 90)
        } catch (_: Throwable) {
            0
        }

        /** Combinations the screen doesn't offer, because they don't mean what they say. */
        fun allowed(occ: Occasion, part: Part, anchor: Anchor): Boolean = when {
            part == Part.EVE && anchor == Anchor.SUNRISE -> false
            occ == Occasion.SHABBOS && part == Part.DAY && anchor == Anchor.CANDLES -> false
            else -> true
        }
    }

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
     * tzeis (from an existing flame). Before Shabbos it's always before sunset, even when Friday
     * is Yom Tov.
     */
    fun candles(day: LocalDate): LocalDateTime? {
        val next = day.plusDays(1)
        val afterTzeis = isHoly(day) && (day.dayOfWeek == DayOfWeek.SATURDAY || next.dayOfWeek != DayOfWeek.SATURDAY)
        return if (afterTzeis) tzeis(day) else sunset(day)?.minusMinutes(candleMinutes.toLong())
    }

    /**
     * When [step] happens for the holy day [holy], or null when it can't be worked out. Night-before
     * steps with a set time before noon are taken as after midnight (so "1:00" on Friday night means
     * early Shabbos morning).
     */
    fun timeOf(step: LightStep, holy: LocalDate): LocalDateTime? {
        if (step.part == Part.EVE && step.anchor == Anchor.SUNRISE) return null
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

    /** Everything planned after [from] up to and including [to] (first one wins at a clash). */
    fun events(cfg: LightConfig, from: LocalDateTime, to: LocalDateTime): List<PlannedEvent> = plan(cfg, from, to).events

    /**
     * Everything planned after [from] up to and including [to], one entry per switch per minute,
     * plus clashes (two steps giving one switch different orders at the same minute) and steps
     * whose time can't be worked out.
     */
    fun plan(cfg: LightConfig, from: LocalDateTime, to: LocalDateTime): PlanResult {
        val names = cfg.devices.associate { it.id to it.name }
        val out = LinkedHashMap<String, PlannedEvent>()
        val conflicts = ArrayList<PlanConflict>()
        val invalid = LinkedHashSet<String>()
        val f = DateTimeFormatter.ofPattern("EEE MMM d h:mm a", Locale.US)
        var d = from.toLocalDate().minusDays(1)
        val last = to.toLocalDate().plusDays(2)
        while (!d.isAfter(last)) {
            val occ = occasion(d)
            if (occ != null) {
                for (step in stepsFor(occ, cfg.steps)) {
                    if (step.part == Part.EVE && step.anchor == Anchor.SUNRISE) {
                        invalid += (step.name.ifBlank { "A step" }) + ": \"sunrise\" on the night before doesn't exist; pick another time."
                        continue
                    }
                    val t = timeOf(step, d) ?: continue
                    if (!t.isAfter(from) || t.isAfter(to)) continue
                    for (a in step.actions) {
                        if (a.deviceId !in names) continue
                        val e = PlannedEvent(t, a.deviceId, a.on, if (a.on) a.brightness.coerceIn(1, 100) else 0, step.name, occ)
                        val key = "${a.deviceId}@$t"
                        val prev = out[key]
                        if (prev == null) {
                            out[key] = e
                        } else if (prev.on != e.on || prev.brightness != e.brightness) {
                            conflicts += PlanConflict(
                                a.deviceId,
                                "${names[a.deviceId]}: two steps at ${t.format(f)} say different things " +
                                    "(\"${prev.stepName.ifBlank { "unnamed" }}\" and \"${step.name.ifBlank { "unnamed" }}\")."
                            )
                        }
                    }
                }
            }
            d = d.plusDays(1)
        }
        return PlanResult(out.values.sortedBy { it.at }, conflicts, invalid.toList())
    }

    /**
     * When the write lock of the holy day [day] ends: tzeis, or the user's own "Shabbos ends" time (sunset plus [motzeiMin]) when
     * that is later, plus [WRITE_UNLOCK_AFTER_MIN]. Without a location 11:59 PM: before (review pass 9) it was 9:00 PM, which in a
     * New York summer is before Shabbos is over.
     */
    private fun holyEnd(day: LocalDate): LocalDateTime {
        val tz = tzeis(day) ?: return day.atTime(23, 59)
        val own = if (motzeiMin > 0) sunset(day)?.plusMinutes(motzeiMin.toLong()) else null
        val end = if (own != null && own.isAfter(tz)) own else tz
        return end.plusMinutes(WRITE_UNLOCK_AFTER_MIN)
    }

    /**
     * True from [WRITE_LOCK_MIN] minutes before candle lighting until the end of Shabbos / Yom Tov ([holyEnd]). CamDeck writes
     * nothing to the switches then. Without a location it plays safe: from Friday / Erev Yom Tov noon to Shabbos / Yom Tov 11:59 PM.
     */
    fun locked(now: LocalDateTime): Boolean {
        val today = now.toLocalDate()
        if (isHoly(today)) {
            if (now.isBefore(holyEnd(today))) return true
        }
        if (isHoly(today.plusDays(1))) {
            val start = candles(today)?.minusMinutes(WRITE_LOCK_MIN) ?: today.atTime(12, 0)
            if (!now.isBefore(start)) return true
        }
        return false
    }

    /**
     * No automatic app updates from Thursday noon (the day before Erev Shabbos / Erev Yom Tov) until
     * Shabbos / Yom Tov is over, so a new version can't restart the tablet right before or during it.
     */
    fun updateFrozen(now: LocalDateTime): Boolean {
        val today = now.toLocalDate()
        if (isHoly(today)) {
            if (isHoly(today.plusDays(1))) return true
            return now.isBefore(holyEnd(today))
        }
        if (isHoly(today.plusDays(1))) return true
        return isHoly(today.plusDays(2)) && now.hour >= 12
    }
}
