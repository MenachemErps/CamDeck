package app.camdeck.lights

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek

class BackupRulesTest {
    private fun rule(days: Set<DayOfWeek>, exceptHoly: Boolean) = SmartRule(
        "r1", "Porch", RuleScope.Weekly(days, exceptHoly), RuleTime(TimeBase.CLOCK, 20 * 60),
        listOf(RuleAction("porch", on = true)), backup = true,
    )

    @Test
    fun weeklyNotOnShabbosLeavesSaturdayOutOfTheSwitchCopy() {
        val p = RuleCompiler.backups(listOf(rule(DayOfWeek.entries.toSet(), true)), 18)
        assertEquals(1, p.rules.size)
        assertFalse(DayOfWeek.SATURDAY in p.rules[0].days)
        assertEquals(6, p.rules[0].days.size)
        assertEquals(1, p.cannot.size)
    }

    @Test
    fun saturdayOnlyNotOnShabbosHasNoSwitchCopy() {
        val p = RuleCompiler.backups(listOf(rule(setOf(DayOfWeek.SATURDAY), true)), 18)
        assertTrue(p.rules.isEmpty())
        assertEquals(1, p.cannot.size)
    }

    @Test
    fun plainWeeklyKeepsEveryDay() {
        val p = RuleCompiler.backups(listOf(rule(DayOfWeek.entries.toSet(), false)), 18)
        assertEquals(DayOfWeek.entries.toSet(), p.rules.single().days)
        assertTrue(p.cannot.isEmpty())
    }
}
