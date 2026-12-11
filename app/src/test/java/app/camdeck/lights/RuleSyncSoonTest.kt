package app.camdeck.lights

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class RuleSyncSoonTest {
    private val now = LocalDateTime.of(2026, 12, 11, 15, 51, 30)
    private fun ev(at: LocalDateTime) = RuleEvent(at, "d", true, 100, "r")

    @Test fun ordersDueWithin90sAreDoneDirectly() {
        val soon = ev(now.plusSeconds(30))      // 3:52:00
        val edge = ev(now.plusSeconds(90))      // 3:53:00
        val later = ev(now.plusMinutes(10))
        val (direct, written) = RuleSync.splitSoon(listOf(soon, edge, later), now) { false }
        assertEquals(listOf(soon, edge), direct)
        assertEquals(listOf(later), written)
    }

    @Test fun inTheShabbosWindowEverythingIsWrittenToTheSwitch() {
        val soon = ev(now.plusSeconds(30))
        val (direct, written) = RuleSync.splitSoon(listOf(soon), now) { true }
        assertTrue(direct.isEmpty())
        assertEquals(listOf(soon), written)
    }

    @Test fun clockMessages() {
        assertNull(RuleSync.clockProblem(2))
        assertTrue(RuleSync.clockProblem(60)!!.contains("an hour off"))
        assertTrue(RuleSync.clockProblem(12)!!.contains("12 min off"))
    }
}
