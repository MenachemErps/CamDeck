package app.camdeck.lights

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class PresetSafetyTest {
    private val now = LocalDateTime.of(2026, 12, 18, 12, 0)
    private fun ev(h: Int, m: Int, on: Boolean, b: Int? = null) = RuleEvent(now.withHour(h).withMinute(m), "dining", on, b, "r")

    @Test
    fun noPresetJustBeforeOrAfterAScheduledOn() {
        // OFF at 23:00 and ON again at 23:01: the 23:01 preset would race the switch's own ON.
        val acts = RuleSync.presetPlan(listOf(ev(23, 0, false), ev(23, 1, true, 30)), now)
        assertTrue(acts.none { !it.whileOn && it.at == now.withHour(23).withMinute(1) })
    }

    @Test
    fun presetAtSyncTimeIsDroppedWhenAnOnIsDue() {
        val acts = RuleSync.presetPlan(listOf(ev(12, 1, true, 50)), now)
        assertTrue(acts.none { !it.whileOn })
        assertEquals(1, acts.count { it.whileOn })
    }
}
