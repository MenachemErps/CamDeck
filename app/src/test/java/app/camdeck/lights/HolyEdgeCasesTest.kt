package app.camdeck.lights

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

/** Step 7: the holiday and clock edge cases (Yom Tov next to Shabbos, two-day Yom Tov, daylight saving). */
class HolyEdgeCasesTest {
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

    private fun rule(id: String, scope: RuleScope, time: RuleTime, vararg actions: RuleAction) =
        SmartRule(id, id, scope, time, actions.toList())

    @Test
    fun threeDayYomTovGivesEachEveningItsOwnOrder() {
        // Thu Dec 24 2026 Yom Tov 1, Fri Dec 25 Yom Tov 2, Sat Dec 26 Shabbos.
        val cal = FakeCalendar(mapOf(LocalDate.of(2026, 12, 24) to 1, LocalDate.of(2026, 12, 25) to 2))
        val yt = rule("yt", RuleScope.AllYomTov(DayPart.EVE), RuleTime(TimeBase.CANDLES, 0), RuleAction("dining", true, 40))
        val sh = rule("sh", RuleScope.AllShabbos(DayPart.EVE), RuleTime(TimeBase.CANDLES, 0), RuleAction("dining", true, 60))
        val c = RuleCompiler.compile(listOf(yt, sh), cal, LocalDateTime.of(2026, 12, 21, 0, 0), LocalDateTime.of(2026, 12, 28, 0, 0))
        val d = c.events.filter { it.deviceId == "dining" }
        assertEquals(
            listOf(LocalDateTime.of(2026, 12, 23, 16, 12), LocalDateTime.of(2026, 12, 24, 16, 12), LocalDateTime.of(2026, 12, 25, 16, 12)),
            d.map { it.at },
        )
        assertEquals(listOf(40, 40, 60), d.map { it.brightness })
        assertTrue(c.clashes.isEmpty())
    }

    @Test
    fun yomTovRightAfterShabbosStartsAfterTzeis() {
        // Sat Dec 19 2026 Shabbos, Sun Dec 20 Yom Tov 1.
        val cal = FakeCalendar(mapOf(LocalDate.of(2026, 12, 20) to 1))
        val shDay = rule("sh-day", RuleScope.AllShabbos(DayPart.DAY), RuleTime(TimeBase.CLOCK, 13 * 60), RuleAction("dining", false))
        val ytEve = rule("yt-eve", RuleScope.AllYomTov(DayPart.EVE), RuleTime(TimeBase.TZEIS, 10), RuleAction("dining", true, 50))
        val c = RuleCompiler.compile(listOf(shDay, ytEve), cal, LocalDateTime.of(2026, 12, 14, 0, 0), LocalDateTime.of(2026, 12, 21, 0, 0))
        assertEquals(
            listOf(LocalDateTime.of(2026, 12, 19, 13, 0), LocalDateTime.of(2026, 12, 19, 17, 25)),
            c.events.map { it.at },
        )
        assertEquals(50, c.events[1].brightness)
    }

    @Test
    fun daylightSavingKeepsTheWallClockTime() {
        // US clocks jump from 2:00 to 3:00 on Sun Mar 14 2027; switches run on local wall time, so 2:30 stays 2:30.
        val r = rule("sun", RuleScope.Weekly(setOf(DayOfWeek.SUNDAY)), RuleTime(TimeBase.CLOCK, 150), RuleAction("porch", false))
        val c = RuleCompiler.compile(listOf(r), FakeCalendar(), LocalDateTime.of(2027, 3, 13, 0, 0), LocalDateTime.of(2027, 3, 15, 0, 0))
        val at = c.events.single().at
        assertEquals(LocalDateTime.of(2027, 3, 14, 2, 30), at)
        assertEquals(150, LegacyRules.once("camdeck:t", false, at).getInt("smin"))
    }
}
