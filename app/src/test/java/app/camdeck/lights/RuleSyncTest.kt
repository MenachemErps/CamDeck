package app.camdeck.lights

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class RuleSyncTest {
    private val now = LocalDateTime.of(2026, 12, 18, 12, 0)
    private fun ev(h: Int, m: Int, on: Boolean, b: Int? = null, d: String = "dining") =
        RuleEvent(now.withHour(h).withMinute(m), d, on, b, "r")

    @Test
    fun levelIsSetNowAndAfterEveryOffForTheNextOn() {
        val acts = RuleSync.presetPlan(listOf(ev(16, 12, true, 60), ev(23, 0, false), ev(23, 30, true, 20), ev(23, 50, false)), now)
        val pre = acts.filter { !it.whileOn }
        assertEquals(listOf(now, now.withHour(23).withMinute(1), now.withHour(23).withMinute(51)), pre.map { it.at })
        assertEquals(listOf(60, 20, 100), pre.map { it.level })
    }

    @Test
    fun anOnWithALevelAlsoFixesALitLight() {
        val acts = RuleSync.presetPlan(listOf(ev(16, 12, true, 60)), now)
        val lit = acts.single { it.whileOn }
        assertEquals(now.withHour(16).withMinute(12).plusSeconds(20), lit.at)
        assertEquals(60, lit.level)
    }

    @Test
    fun anOnWithoutALevelFallsBackTo100AndSwitchesAreSeparate() {
        val acts = RuleSync.presetPlan(listOf(ev(16, 0, true), ev(17, 0, true, 40, d = "landing")), now)
        assertEquals(100, acts.single { it.deviceId == "dining" }.level)
        assertEquals(listOf(40, 40), acts.filter { it.deviceId == "landing" }.map { it.level })
    }
}
