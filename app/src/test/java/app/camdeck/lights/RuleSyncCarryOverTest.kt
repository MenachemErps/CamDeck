package app.camdeck.lights

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class RuleSyncCarryOverTest {
    private val now = LocalDateTime.of(2026, 12, 13, 18, 0, 30)
    private fun ev(at: LocalDateTime, on: Boolean = true, rule: String = "r1", dev: String = "d1") = RuleEvent(at, dev, on, null, rule)

    @Test fun dueOrderIsKept() {
        val due = ev(now.minusSeconds(20))
        val fresh = ev(now.plusSeconds(40), on = false)
        assertEquals(listOf(due, fresh), RuleSync.carryOver(listOf(due), listOf(fresh), now) { true })
    }

    @Test fun notYetDueOldOrderIsLeftToTheNewPlan() {
        val future = ev(now.plusSeconds(30))
        assertEquals(emptyList<RuleEvent>(), RuleSync.carryOver(listOf(future), emptyList(), now) { true })
    }

    @Test fun deletedRuleIsDropped() {
        val due = ev(now.minusSeconds(5), rule = "gone")
        assertEquals(emptyList<RuleEvent>(), RuleSync.carryOver(listOf(due), emptyList(), now) { it.ruleId != "gone" })
    }

    @Test fun tooOldIsDropped() {
        val old = ev(now.minusMinutes(RuleSync.CARRY_MAX_MIN + 1))
        assertEquals(emptyList<RuleEvent>(), RuleSync.carryOver(listOf(old), emptyList(), now) { true })
    }

    @Test fun sameOrderOnce() {
        val due = ev(now)
        assertEquals(listOf(due), RuleSync.carryOver(listOf(due), listOf(due), now) { true })
    }
}
