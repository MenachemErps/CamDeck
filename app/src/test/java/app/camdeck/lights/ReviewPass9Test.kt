package app.camdeck.lights

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

/** Review pass 9: "not on Shabbos" by zmanim, overridden weekly copies, soon rules kept, the lock look-ahead, a moved switch. */
class ReviewPass9Test {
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

    @Test
    fun notOnShabbosGoesByCandleLightingAndTzeis() {
        val r = rule(
            "night", RuleScope.Weekly(setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY), exceptHoly = true),
            RuleTime(TimeBase.CLOCK, 22 * 60), RuleAction("porch", false),
        )
        val c = RuleCompiler.compile(listOf(r), FakeCalendar(), from, to)
        // Friday 10 PM is Shabbos (after candle lighting): no order. Saturday 10 PM is after tzeis: the order runs.
        assertEquals(listOf(sat.atTime(22, 0)), c.events.map { it.at })
    }

    @Test
    fun notOnShabbosStillRunsOnFridayMorning() {
        val r = rule(
            "morning", RuleScope.Weekly(setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY), exceptHoly = true),
            RuleTime(TimeBase.CLOCK, 8 * 60), RuleAction("porch", true),
        )
        val c = RuleCompiler.compile(listOf(r), FakeCalendar(), from, to)
        assertEquals(listOf(fri.atTime(8, 0)), c.events.map { it.at })
    }

    @Test
    fun inHolyCoversYomTovFromTheEveningBefore() {
        val wed = LocalDate.of(2026, 12, 16)
        val cal = FakeCalendar(mapOf(wed to 1))
        assertFalse(RuleCompiler.inHoly(cal, wed.minusDays(1).atTime(16, 0)))
        assertTrue(RuleCompiler.inHoly(cal, wed.minusDays(1).atTime(16, 12)))
        assertTrue(RuleCompiler.inHoly(cal, wed.atTime(12, 0)))
        assertFalse(RuleCompiler.inHoly(cal, wed.atTime(17, 15)))
    }

    @Test
    fun aReplacedRuleIsListedSoItsWeeklyCopyCanComeOff() {
        val every = rule(
            "every", RuleScope.AllShabbos(DayPart.EVE), RuleTime(TimeBase.CLOCK, 23 * 60),
            RuleAction("dining", false), RuleAction("landing", false), backup = true,
        )
        val thisWeek = rule("late", RuleScope.OneHoly(sat, DayPart.EVE), RuleTime(TimeBase.CLOCK, 60), RuleAction("dining", false))
        val c = RuleCompiler.compile(listOf(every, thisWeek), FakeCalendar(), from, to)
        assertEquals(setOf(RuleCompiler.overrideKey("every", "dining")), c.overridden)
        val bk = RuleCompiler.backups(listOf(every, thisWeek), 18).rules
        val live = RuleSync.liveBackups(bk, setOf("dining", "landing"), c.overridden)
        // The dining room's weekly 11 PM off would fire by itself on the switch that Shabbos; the landing's stays.
        assertEquals(listOf("landing"), live.map { it.deviceId })
    }

    @Test
    fun nothingIsListedWhenNoRuleIsReplaced() {
        val every = rule("every", RuleScope.AllShabbos(DayPart.EVE), RuleTime(TimeBase.CANDLES, 0), RuleAction("dining", true))
        assertTrue(RuleCompiler.compile(listOf(every), FakeCalendar(), from, to).overridden.isEmpty())
    }

    private fun stored(sent: JSONObject, id: String): JSONObject {
        val s = JSONObject(sent.toString()).put("id", id)
        s.remove("etime_opt"); s.remove("emin"); s.remove("eact")
        return s
    }

    @Test
    fun aSoonRuleAlreadyOnTheSwitchIsKeptButNotAdded() {
        val e = RuleEvent(fri.atTime(16, 12), "dining", true, null, "r1")
        val k = LegacyRules.once(LegacyPlan.onceName(e), true, e.at)
        val onSwitch = stored(k, "K1")
        val kept = LegacyPlan.diff(emptyList(), listOf(onSwitch), listOf(k))
        assertTrue(kept.deleteIds.isEmpty())
        assertTrue(kept.add.isEmpty())
        // Without it on the switch it isn't added; without the keep list it is deleted, as before.
        assertTrue(LegacyPlan.diff(emptyList(), emptyList(), listOf(k)).add.isEmpty())
        assertEquals(listOf("K1"), LegacyPlan.diff(emptyList(), listOf(onSwitch)).deleteIds)
    }

    @Test
    fun lockLookAheadStopsJustBeforeTheLock() {
        val lockAt = fri.atTime(15, 12)
        val locked = { t: LocalDateTime -> !t.isBefore(lockAt) }
        assertFalse(RuleSync.lockedSoon(lockAt.minusMinutes(RuleSync.LOCK_LOOKAHEAD_MIN + 1), locked))
        assertTrue(RuleSync.lockedSoon(lockAt.minusMinutes(RuleSync.LOCK_LOOKAHEAD_MIN), locked))
        assertTrue(RuleSync.lockedSoon(lockAt.plusMinutes(5), locked))
    }

    @Test
    fun aMovedSwitchIsFoundByItsMacInAnyNotation() {
        val found = mapOf("AA:BB:CC:DD:EE:FF" to "192.168.1.40")
        assertEquals("192.168.1.40", RuleSync.foundIp(found, "AA:BB:CC:DD:EE:FF"))
        assertEquals("192.168.1.40", RuleSync.foundIp(found, "aabbccddeeff"))
        assertEquals("192.168.1.40", RuleSync.foundIp(found, "aa-bb-cc-dd-ee-ff"))
        assertNull(RuleSync.foundIp(found, "8006F2A1B2C3D4E5"))
    }
}
