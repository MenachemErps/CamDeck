package app.camdeck.lights

import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

/*
 * Light rules in the style of Tapo's Smart Actions, plus Shabbos and Yom Tov. Testing phase: used by [RuleSync] when rules mode is on.
 *
 * A rule is: which switches, what to do to each (on at a level, or off), and when. "When" is a scope (which days) and a time:
 *  - every week on chosen days (optionally not on Shabbos / Yom Tov), or once on a date;
 *  - every Shabbos, or every Yom Tov (any day, the first or the second), on the evening before or on the day itself;
 *  - one particular Shabbos or Yom Tov: these override the every-Shabbos / every-Yom-Tov rules for the switches they name, on that
 *    day only. An action can be "skip" to leave a switch dark (or as it is) that day.
 * The time is a clock time, or sunrise / sunset / tzeis / candle lighting plus or minus minutes.
 *
 * Brightness: a switch rule can only say on or off (measured on the HS220 v3.0), so the level of an ON is set by CamDeck shortly
 * before, while the light is off. If the tablet is off then, the light comes on at its last level; CamDeck puts that back to 100%
 * after every OFF (the executor does this, not this file).
 */

enum class TimeBase { CLOCK, SUNRISE, SUNSET, TZEIS, CANDLES }

/** For Shabbos / Yom Tov rules: the evening before (Friday night, Erev Yom Tov) or the day itself. */
enum class DayPart { EVE, DAY }

/** CLOCK: [minutes] after midnight (0..1439). Otherwise [minutes] after the zman (negative = before). */
data class RuleTime(val base: TimeBase, val minutes: Int) {
    init {
        if (base == TimeBase.CLOCK) require(minutes in 0..1439) { "clock time must be 0..1439" }
        else require(minutes in -720..720) { "offset must be within 12 hours" }
    }
}

/** What one switch does: on (at [brightness], or its current level when null), off, or nothing that day ([skip]). */
data class RuleAction(val deviceId: String, val on: Boolean = true, val brightness: Int? = null, val skip: Boolean = false) {
    init {
        require(deviceId.isNotBlank()) { "no switch" }
        require(brightness == null || brightness in 1..100) { "brightness must be 1..100" }
    }
}

sealed class RuleScope {
    /**
     * Every week on [days]. With [exceptHoly], not while it is Shabbos or Yom Tov: from candle lighting to tzeis (review pass 9).
     * Before, it went by the calendar day, so a Friday-night time still ran and a Saturday-night time (after Shabbos) didn't.
     */
    data class Weekly(val days: Set<DayOfWeek>, val exceptHoly: Boolean = false) : RuleScope()

    data class Once(val date: LocalDate) : RuleScope()

    data class AllShabbos(val part: DayPart) : RuleScope()

    /** [day]: 0 = every day of Yom Tov, 1 = first days only, 2 = second days only. */
    data class AllYomTov(val part: DayPart, val day: Int = 0) : RuleScope() {
        init { require(day in 0..2) }
    }

    /** One Shabbos or Yom Tov: [date] is the holy day itself (Saturday, or the day of Yom Tov). */
    data class OneHoly(val date: LocalDate, val part: DayPart) : RuleScope()
}

data class SmartRule(
    val id: String,
    val name: String,
    val scope: RuleScope,
    val time: RuleTime,
    val actions: List<RuleAction>,
    val enabled: Boolean = true,
    /** Also write a weekly rule into the switch itself, so it runs while the tablet is off (only some rules can). */
    val backup: Boolean = false,
)

/** The days and zmanim the rules need. On the tablet [PlannerCalendar]; in tests a fake. */
interface HolyCalendar {
    /** 1 or 2 for the first or second day of Yom Tov, else 0. */
    fun yomTovDay(date: LocalDate): Int

    /** The zman [base] on [day] (CANDLES = candle lighting on the evening of [day]), or null when it can't be worked out. */
    fun zman(base: TimeBase, day: LocalDate): LocalDateTime?

    fun isShabbos(date: LocalDate): Boolean = date.dayOfWeek == DayOfWeek.SATURDAY
    fun isHoly(date: LocalDate): Boolean = isShabbos(date) || yomTovDay(date) > 0
}

class PlannerCalendar(private val p: LightPlanner) : HolyCalendar {
    override fun yomTovDay(date: LocalDate): Int = p.yomTovDay(date)
    override fun zman(base: TimeBase, day: LocalDate): LocalDateTime? = when (base) {
        TimeBase.CLOCK -> day.atStartOfDay()
        TimeBase.SUNRISE -> p.sunrise(day)
        TimeBase.SUNSET -> p.sunset(day)
        TimeBase.TZEIS -> p.tzeis(day)
        TimeBase.CANDLES -> p.candles(day)
    }
}

/** One switch order at one minute. [brightness] is only for ON (null = leave the level). */
data class RuleEvent(val at: LocalDateTime, val deviceId: String, val on: Boolean, val brightness: Int?, val ruleId: String)

/** Rules giving one switch different orders at the same minute. The first rule listed won. */
data class RuleClash(val deviceId: String, val at: LocalDateTime, val ruleIds: List<String>)

/**
 * [overridden]: the rule / switch pairs ([RuleCompiler.overrideKey]) that a more specific rule (one Shabbos, every Yom Tov, a skip)
 * replaced on at least one day of the window. Their weekly copies in the switch are left off until that day has passed, or the
 * switch would still fire them by itself.
 */
data class RuleCompile(
    val events: List<RuleEvent>,
    val clashes: List<RuleClash>,
    val unresolved: List<String>,
    val overridden: Set<String> = emptySet(),
)

/** A weekly rule a switch can run by itself. [base] is CLOCK (minute of the day) or SUNSET (offset). */
data class BackupRule(val deviceId: String, val on: Boolean, val days: Set<DayOfWeek>, val base: TimeBase, val minutes: Int, val ruleId: String) {
    /** As a legacy (port 9999) switch rule. [name] must start with [LegacyRules.OWNER_PREFIX]. */
    fun toLegacy(name: String, today: LocalDate): JSONObject = when (base) {
        TimeBase.CLOCK -> LegacyRules.weekly(name, on, days, minutes, today)
        TimeBase.SUNSET -> LegacyRules.weeklySunset(name, on, days, minutes, today)
        else -> throw IllegalStateException("a switch can't run a $base rule by itself")
    }
}

data class BackupPlan(val rules: List<BackupRule>, val cannot: List<String>)

object RuleCompiler {
    /** Which rule decides when several name the same switch for the same Shabbos / Yom Tov: the most specific. */
    private fun rank(s: RuleScope): Int = when (s) {
        is RuleScope.OneHoly, is RuleScope.Once -> 3
        is RuleScope.AllYomTov -> 2
        is RuleScope.AllShabbos -> 1
        is RuleScope.Weekly -> 0
    }

    /** The key of one rule on one switch in [RuleCompile.overridden]. */
    fun overrideKey(ruleId: String, deviceId: String): String = "$ruleId|$deviceId"

    /**
     * True when [t] is inside Shabbos or Yom Tov: from candle lighting on the evening before to tzeis at the end. When a zman can't be
     * worked out it plays safe: the whole holy day, and from noon on the day before (pure, unit-tested).
     */
    internal fun inHoly(cal: HolyCalendar, t: LocalDateTime): Boolean {
        val d = t.toLocalDate()
        if (cal.isHoly(d)) {
            val end = cal.zman(TimeBase.TZEIS, d) ?: d.plusDays(1).atStartOfDay()
            if (t.isBefore(end)) return true
        }
        if (cal.isHoly(d.plusDays(1))) {
            val start = cal.zman(TimeBase.CANDLES, d) ?: d.atTime(12, 0)
            if (!t.isBefore(start)) return true
        }
        return false
    }

    /**
     * The moment of [t] for a rule placed on [base]. An evening-before rule with a clock time before noon means after midnight ("1:00" on
     * Friday night is early Shabbos morning), like the existing plan.
     */
    fun timeOn(cal: HolyCalendar, t: RuleTime, base: LocalDate, eve: Boolean): LocalDateTime? {
        val at = if (t.base == TimeBase.CLOCK) {
            val c = base.atStartOfDay().plusMinutes(t.minutes.toLong())
            if (eve && t.minutes < 12 * 60) c.plusDays(1) else c
        } else {
            cal.zman(t.base, base)?.plusMinutes(t.minutes.toLong())
        }
        return at?.withSecond(0)?.withNano(0)
    }

    private class Cand(val e: RuleEvent, val rank: Int, val holy: LocalDate?, val skip: Boolean)

    /**
     * Every switch order after [from] up to and including [to].
     *  - For a Shabbos or Yom Tov, only the most specific rules that name a switch count for it that day: a one-day rule beats every-Yom-Tov,
     *    which beats every-Shabbos (so a day that is both Shabbos and Yom Tov follows the Yom Tov rules for the switches they name).
     *    A "skip" action takes part in that and then gives no order. What was replaced is listed in [RuleCompile.overridden].
     *  - Weekly and once rules are never overridden; when they clash with another rule at the same minute, the clash is reported.
     *    A weekly rule marked "not on Shabbos / Yom Tov" gives no order between candle lighting and tzeis ([inHoly]).
     *  - At a clash the more specific rule wins (then the earlier one in [rules]).
     */
    fun compile(rules: List<SmartRule>, cal: HolyCalendar, from: LocalDateTime, to: LocalDateTime): RuleCompile {
        val cands = ArrayList<Cand>()
        val unresolved = LinkedHashSet<String>()
        val live = rules.filter { it.enabled && it.actions.isNotEmpty() }
        var d = from.toLocalDate().minusDays(1)
        val last = to.toLocalDate().plusDays(2)
        while (!d.isAfter(last)) {
            val yt = cal.yomTovDay(d)
            val shabbos = cal.isShabbos(d)
            for (r in live) {
                val s = r.scope
                // (the day the time is counted from, evening-before?, the holy day it belongs to or null)
                val place: Triple<LocalDate, Boolean, LocalDate?> = when (s) {
                    is RuleScope.Weekly -> if (d.dayOfWeek in s.days) Triple(d, false, null) else continue
                    is RuleScope.Once -> if (d == s.date) Triple(d, false, null) else continue
                    is RuleScope.AllShabbos ->
                        if (shabbos) Triple(if (s.part == DayPart.EVE) d.minusDays(1) else d, s.part == DayPart.EVE, d) else continue
                    is RuleScope.AllYomTov ->
                        if (yt > 0 && (s.day == 0 || s.day == yt)) Triple(if (s.part == DayPart.EVE) d.minusDays(1) else d, s.part == DayPart.EVE, d)
                        else continue
                    is RuleScope.OneHoly ->
                        if (d == s.date) Triple(if (s.part == DayPart.EVE) d.minusDays(1) else d, s.part == DayPart.EVE, d) else continue
                }
                val at = timeOn(cal, r.time, place.first, place.second)
                if (at == null) {
                    unresolved += r.name.ifBlank { "A rule" } + ": its time on " + place.first + " can't be worked out (is the location set?)"
                    continue
                }
                if (s is RuleScope.Weekly && s.exceptHoly && inHoly(cal, at)) continue
                for (a in r.actions) {
                    cands += Cand(RuleEvent(at, a.deviceId, a.on, if (a.on) a.brightness else null, r.id), rank(s), place.third, a.skip)
                }
            }
            d = d.plusDays(1)
        }
        // Overrides: per switch and holy day, only the highest rank that names the switch counts.
        val best = HashMap<String, Int>()
        for (c in cands) {
            val h = c.holy ?: continue
            if (c.rank == 0) continue
            val k = c.e.deviceId + "@" + h
            if (c.rank > (best[k] ?: -1)) best[k] = c.rank
        }
        val overridden = LinkedHashSet<String>()
        val kept = cands.filter { c ->
            val h = c.holy
            val ok = h == null || c.rank == 0 || c.rank == best[c.e.deviceId + "@" + h]
            val inWindow = c.e.at.isAfter(from) && !c.e.at.isAfter(to)
            if (!ok && inWindow) overridden += overrideKey(c.e.ruleId, c.e.deviceId)
            ok && !c.skip && inWindow
        }.sortedByDescending { it.rank }
        // One order per switch per minute.
        val out = LinkedHashMap<String, Cand>()
        val clash = LinkedHashMap<String, MutableList<String>>()
        for (c in kept) {
            val k = c.e.deviceId + "@" + c.e.at
            val prev = out[k]
            if (prev == null) {
                out[k] = c
            } else if (prev.e.on != c.e.on || prev.e.brightness != c.e.brightness) {
                clash.getOrPut(k) { mutableListOf(prev.e.ruleId) }.add(c.e.ruleId)
            }
        }
        val clashes = clash.map { (k, ids) ->
            val first = out.getValue(k).e
            RuleClash(first.deviceId, first.at, ids.distinct())
        }
        return RuleCompile(
            out.values.map { it.e }.sortedWith(compareBy({ it.at }, { it.deviceId })), clashes, unresolved.toList(), overridden,
        )
    }

    /**
     * The weekly rules the switches can run by themselves for the rules marked [SmartRule.backup]. A switch rule knows clock times and
     * sunset (it works out sunset itself); candle lighting before Shabbos becomes sunset minus [candleMinutes]. What it can't do is listed
     * in [BackupPlan.cannot]: tzeis, sunrise (not measured yet), candle lighting on Shabbos itself (that is after tzeis), Yom Tov and
     * one-off dates (not weekly), and "skip". A week in which a more specific rule replaces one of these is handled by [RuleSync]: the
     * copy is taken off the switch until that day has passed ([RuleCompile.overridden]). The level is whatever the switch was last set to.
     *
     * A weekly rule marked "not on Shabbos / Yom Tov" keeps Saturday out of the switch's copy. The switch knows neither Yom Tov nor
     * candle lighting, so that is listed in [BackupPlan.cannot].
     */
    fun backups(rules: List<SmartRule>, candleMinutes: Int): BackupPlan {
        val out = ArrayList<BackupRule>()
        val cannot = ArrayList<String>()
        for (r in rules) {
            if (!r.enabled || !r.backup) continue
            val label = r.name.ifBlank { "A rule" }
            val days: Set<DayOfWeek>
            var eve = false
            when (val s = r.scope) {
                is RuleScope.Weekly -> {
                    days = if (s.exceptHoly) s.days - DayOfWeek.SATURDAY else s.days
                    if (days.isEmpty()) {
                        cannot += "$label: it never runs on Shabbos, so there is no day left for the switch's own copy."
                        continue
                    }
                    if (s.exceptHoly) {
                        cannot += "$label: the copy in the switch leaves out Saturday, but the switch can't tell when it's Yom Tov or when " +
                            "Shabbos starts and ends, so while the tablet is off it still runs on Friday evening and on a weekday Yom Tov, " +
                            "and not on Saturday night."
                    }
                }
                is RuleScope.AllShabbos -> {
                    eve = s.part == DayPart.EVE
                    days = setOf(if (eve) DayOfWeek.FRIDAY else DayOfWeek.SATURDAY)
                }
                is RuleScope.AllYomTov, is RuleScope.OneHoly, is RuleScope.Once -> {
                    cannot += "$label: Yom Tov and single dates don't fall on a fixed weekday, so this only runs while the tablet is on."
                    continue
                }
            }
            val t = r.time
            val base: TimeBase
            var minutes = t.minutes
            var shift = days
            when (t.base) {
                TimeBase.CLOCK -> {
                    base = TimeBase.CLOCK
                    // "1:00" on Friday night is Saturday 1:00.
                    if (eve && t.minutes < 12 * 60) shift = setOf(DayOfWeek.SATURDAY)
                }
                TimeBase.SUNSET -> base = TimeBase.SUNSET
                TimeBase.CANDLES -> {
                    if (r.scope is RuleScope.AllShabbos && !eve) {
                        cannot += "$label: candle lighting on Shabbos itself is after tzeis, which a switch can't work out by itself."
                        continue
                    }
                    base = TimeBase.SUNSET
                    minutes = t.minutes - candleMinutes
                }
                TimeBase.TZEIS -> {
                    cannot += "$label: a switch can't work out tzeis by itself; only sunset and clock times."
                    continue
                }
                TimeBase.SUNRISE -> {
                    cannot += "$label: sunrise rules haven't been tested on the switches yet."
                    continue
                }
            }
            if (base == TimeBase.SUNSET && minutes !in -720..720) {
                cannot += "$label: more than 12 hours from sunset."
                continue
            }
            for (a in r.actions) {
                if (a.skip) continue
                out += BackupRule(a.deviceId, a.on, shift, base, minutes, r.id)
            }
        }
        return BackupPlan(out, cannot)
    }
}
