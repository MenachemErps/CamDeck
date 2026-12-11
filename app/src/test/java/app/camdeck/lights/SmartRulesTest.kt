package app.camdeck.lights

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

class SmartRulesTest {

    /** Fixed zmanim every day; Yom Tov only on the dates in [yomTov]. */
    private class FakeCalendar(private val yomTov: Map<LocalDate, Int> = emptyMap()) : HolyCalendar {
        override fun yomTovDay(date: LocalDate): Int = yomTov[date] ?: 0
        override fun zman(base: TimeBase, day: LocalDate): LocalDateTime? = when (base) {
            TimeBase.CLOCK -> day.atStartOfDay()
            TimeBase.SUNRISE -> day.atTime(7, 0)
            TimeBase.SUNSET -> day.atTime(16, 30)
            TimeBase.TZEIS -> day.atTime(17, 15)
            TimeBase.CANDLES -> day.atTime(16, 12)
        }
    }

    // Fri Dec 18 2026 / Sat Dec 19 2026.
    private val fri = LocalDate.of(2026, 12, 18)
    private val sat = LocalDate.of(2026, 12, 19)
    private val from = LocalDateTime.of(2026, 12, 14, 0, 0)
    private val to = LocalDateTime.of(2026, 12, 21, 0, 0)

    private fun rule(id: String, scope: RuleScope, time: RuleTime, vararg actions: RuleAction, backup: Boolean = false) =
        SmartRule(id, id, scope, time, actions.toList(), backup = backup)

    private val candlesOn = rule(
        "shabbos-on", RuleScope.AllShabbos(DayPart.EVE), RuleTime(TimeBase.CANDLES, 0),
        RuleAction("dining", true, 60), RuleAction("landing", true, 30),
    )
    private val nightOff = rule("shabbos-off", RuleScope.AllShabbos(DayPart.EVE), RuleTime(TimeBase.CLOCK, 23 * 60), RuleAction("dining", false))

    @Test
    fun everyShabbosRuleLandsOnFridayAtCandleLighting() {
        val c = RuleCompiler.compile(listOf(candlesOn, nightOff), FakeCalendar(), from, to)
        val dining = c.events.filter { it.deviceId == "dining" }
        assertEquals(listOf(fri.atTime(16, 12), fri.atTime(23, 0)), dining.map { it.at })
        assertEquals(60, dining[0].brightness)
        assertEquals(null, dining[1].brightness)
        assertTrue(c.clashes.isEmpty())
    }

    @Test
    fun eveningClockTimeBeforeNoonIsAfterMidnight() {
        val r = rule("late", RuleScope.AllShabbos(DayPart.EVE), RuleTime(TimeBase.CLOCK, 60), RuleAction("landing", false))
        val c = RuleCompiler.compile(listOf(r), FakeCalendar(), from, to)
        assertEquals(listOf(sat.atTime(1, 0)), c.events.map { it.at })
    }

    @Test
    fun oneShabbosOverridesEveryShabbosOnlyForTheSwitchesItNames() {
        val thisWeek = rule("this-week", RuleScope.OneHoly(sat, DayPart.EVE), RuleTime(TimeBase.CANDLES, -10), RuleAction("dining", true, 100))
        val c = RuleCompiler.compile(listOf(candlesOn, nightOff, thisWeek), FakeCalendar(), from, to)
        val dining = c.events.filter { it.deviceId == "dining" }
        // The one-day rule replaces BOTH every-Shabbos rules for the dining room that Shabbos (the 23:00 off too).
        assertEquals(listOf(fri.atTime(16, 2)), dining.map { it.at })
        assertEquals(100, dining[0].brightness)
        // The landing light still follows the every-Shabbos rule.
        assertEquals(listOf(fri.atTime(16, 12)), c.events.filter { it.deviceId == "landing" }.map { it.at })
    }

    @Test
    fun skipLeavesASwitchOutForThatDay() {
        val skip = rule("skip", RuleScope.OneHoly(sat, DayPart.EVE), RuleTime(TimeBase.CANDLES, 0), RuleAction("landing", skip = true))
        val c = RuleCompiler.compile(listOf(candlesOn, skip), FakeCalendar(), from, to)
        assertTrue(c.events.none { it.deviceId == "landing" })
        assertEquals(1, c.events.count { it.deviceId == "dining" })
    }

    @Test
    fun aDayThatIsShabbosAndYomTovFollowsTheYomTovRules() {
        val yt = rule("yt-on", RuleScope.AllYomTov(DayPart.EVE), RuleTime(TimeBase.SUNSET, -20), RuleAction("dining", true, 80))
        val c = RuleCompiler.compile(listOf(candlesOn, yt), FakeCalendar(mapOf(sat to 1)), from, to)
        val dining = c.events.filter { it.deviceId == "dining" }
        assertEquals(listOf(fri.atTime(16, 10)), dining.map { it.at })
        assertEquals(80, dining[0].brightness)
        assertEquals("the landing light has no Yom Tov rule, so Shabbos's applies", 1, c.events.count { it.deviceId == "landing" })
    }

    @Test
    fun secondDayOnlyRuleSkipsTheFirstDay() {
        val tue = LocalDate.of(2026, 12, 15)
        val wed = LocalDate.of(2026, 12, 16)
        val r = rule("yt2", RuleScope.AllYomTov(DayPart.DAY, day = 2), RuleTime(TimeBase.CLOCK, 12 * 60), RuleAction("dining", false))
        val c = RuleCompiler.compile(listOf(r), FakeCalendar(mapOf(tue to 1, wed to 2)), from, to)
        assertEquals(listOf(wed.atTime(12, 0)), c.events.map { it.at })
    }

    @Test
    fun weeklyRuleCanStayOffShabbos() {
        val every = rule("daily", RuleScope.Weekly(DayOfWeek.values().toSet(), exceptHoly = true), RuleTime(TimeBase.CLOCK, 7 * 60), RuleAction("landing", true))
        val c = RuleCompiler.compile(listOf(every), FakeCalendar(), from, to)
        assertTrue(c.events.none { it.at.toLocalDate() == sat })
        assertEquals(6, c.events.size)
    }

    @Test
    fun clashesAreReportedAndTheMoreSpecificRuleWins() {
        val weekday = rule("weekly-off", RuleScope.Weekly(setOf(DayOfWeek.FRIDAY)), RuleTime(TimeBase.CLOCK, 16 * 60 + 12), RuleAction("dining", false))
        val c = RuleCompiler.compile(listOf(weekday, candlesOn), FakeCalendar(), from, to)
        val at = fri.atTime(16, 12)
        val e = c.events.single { it.deviceId == "dining" && it.at == at }
        assertTrue(e.on)
        assertEquals(1, c.clashes.size)
        assertEquals(setOf("shabbos-on", "weekly-off"), c.clashes[0].ruleIds.toSet())
    }

    @Test
    fun disabledRulesAndEventsOutsideTheWindowAreLeftOut() {
        val off = candlesOn.copy(enabled = false)
        assertTrue(RuleCompiler.compile(listOf(off), FakeCalendar(), from, to).events.isEmpty())
        val c = RuleCompiler.compile(listOf(candlesOn), FakeCalendar(), from, fri.atTime(16, 0))
        assertTrue(c.events.isEmpty())
    }

    @Test
    fun unknownZmanIsReportedNotGuessed() {
        val noLocation = object : HolyCalendar {
            override fun yomTovDay(date: LocalDate) = 0
            override fun zman(base: TimeBase, day: LocalDate): LocalDateTime? = if (base == TimeBase.CLOCK) day.atStartOfDay() else null
        }
        val c = RuleCompiler.compile(listOf(candlesOn), noLocation, from, to)
        assertTrue(c.events.isEmpty())
        assertTrue(c.unresolved.isNotEmpty())
    }

    // ------------------------------------------------------------ backups

    @Test
    fun candleLightingBackupBecomesSunsetMinusTheCandleMinutes() {
        val p = RuleCompiler.backups(listOf(candlesOn.copy(backup = true)), candleMinutes = 18)
        assertEquals(2, p.rules.size)
        val b = p.rules.first { it.deviceId == "dining" }
        assertEquals(TimeBase.SUNSET, b.base)
        assertEquals(-18, b.minutes)
        assertEquals(setOf(DayOfWeek.FRIDAY), b.days)
        val json = b.toLegacy("camdeck:B:1", fri)
        assertEquals(2, json.getInt("stime_opt"))
        assertEquals(-18, json.getInt("soffset"))
        assertEquals("[0,0,0,0,0,1,0]", json.getJSONArray("wday").toString())
    }

    @Test
    fun lateFridayNightBackupIsOnSaturday() {
        val r = rule("late", RuleScope.AllShabbos(DayPart.EVE), RuleTime(TimeBase.CLOCK, 90), RuleAction("landing", false), backup = true)
        val b = RuleCompiler.backups(listOf(r), 18).rules.single()
        assertEquals(setOf(DayOfWeek.SATURDAY), b.days)
        assertEquals(90, b.minutes)
    }

    @Test
    fun whatASwitchCantDoAloneIsListedNotGuessed() {
        val tzeis = rule("motzei", RuleScope.AllShabbos(DayPart.DAY), RuleTime(TimeBase.TZEIS, 0), RuleAction("dining", true), backup = true)
        val yt = rule("yt", RuleScope.AllYomTov(DayPart.EVE), RuleTime(TimeBase.SUNSET, 0), RuleAction("dining", true), backup = true)
        val notMarked = rule("plain", RuleScope.AllShabbos(DayPart.EVE), RuleTime(TimeBase.SUNSET, 0), RuleAction("dining", true))
        val p = RuleCompiler.backups(listOf(tzeis, yt, notMarked), 18)
        assertTrue(p.rules.isEmpty())
        assertEquals(2, p.cannot.size)
    }
}
