package app.camdeck.lights

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

class LegacyPlanClashTest {
    private val fri = LocalDateTime.of(2026, 12, 11, 15, 52) // a Friday
    private val today = LocalDate.of(2026, 12, 11)

    private fun foreign(on: Boolean, days: Set<DayOfWeek>, minute: Int, id: String): JSONObject =
        LegacyRules.weekly("Kasa app", on, days, minute, today).put("id", id)

    @Test fun sameWeekdayAndMinuteClash() {
        val once = LegacyRules.once("camdeck:o:x:1", true, fri)
        assertTrue(LegacyPlan.clash(once, LegacyRules.weekly("w", false, setOf(DayOfWeek.FRIDAY), 15 * 60 + 52, today)))
        assertFalse(LegacyPlan.clash(once, LegacyRules.weekly("w", true, setOf(DayOfWeek.FRIDAY), 15 * 60 + 53, today)))
        assertFalse(LegacyPlan.clash(once, LegacyRules.weekly("w", true, setOf(DayOfWeek.THURSDAY), 15 * 60 + 52, today)))
    }

    @Test fun sunsetRulesAreNeverCompared() {
        val once = LegacyRules.once("camdeck:o:x:1", true, fri)
        assertFalse(LegacyPlan.clash(once, LegacyRules.weeklySunset("s", true, setOf(DayOfWeek.FRIDAY), 0, today)))
    }

    @Test fun ruleBlockedByAnotherAppIsNotSent() {
        val want = listOf(LegacyRules.once("camdeck:o:x:1", true, fri))
        val have = listOf(foreign(true, setOf(DayOfWeek.FRIDAY), 15 * 60 + 52, "A1"))
        val d = LegacyPlan.diff(want, have)
        assertTrue(d.add.isEmpty())
        assertEquals(1, d.blocked.size)
        assertEquals("A1", d.blocked[0].other.optString("id"))
        assertTrue(d.deleteIds.isEmpty())
    }

    @Test fun oldCamDeckRuleInTheSameSlotIsDeletedFirst() {
        val want = listOf(LegacyRules.once("camdeck:o:new:1", true, fri))
        val old = LegacyRules.once("camdeck:o:old:0", false, fri).put("id", "C1").put("enable", 0)
        val d = LegacyPlan.diff(want, listOf(old))
        assertEquals(1, d.add.size)
        assertEquals(listOf("C1"), d.deleteIds)
        assertEquals(listOf("C1"), d.deleteFirst)
    }

    @Test fun whenTextReadsLikeTheClock() {
        assertEquals("Fri 3:52 PM", LegacyPlan.whenText(LegacyRules.once("n", true, fri)))
        assertEquals("Sun 12:05 AM", LegacyPlan.whenText(LegacyRules.weekly("n", true, setOf(DayOfWeek.SUNDAY), 5, today)))
    }
}
