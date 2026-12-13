package app.camdeck.lights

import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleSyncPresetLockTest {
    private val t0 = LocalDateTime.of(2026, 12, 18, 12, 0)

    private fun act(min: Long, dev: String = "d1", whileOn: Boolean = false) = RuleSync.Act(t0.plusMinutes(min), dev, 50, whileOn)

    // Locked from minute 60 up to (not including) minute 180.
    private val window = { t: LocalDateTime -> !t.isBefore(t0.plusMinutes(60)) && t.isBefore(t0.plusMinutes(180)) }

    @Test
    fun changesInsideTheWindowAreDroppedAndTheEdgesAreRespected() {
        val kept = RuleSync.outsideLock(listOf(act(0), act(59), act(60), act(120), act(179), act(180), act(300)), window)
        assertEquals(listOf(0L, 59L, 180L, 300L).map { t0.plusMinutes(it) }, kept.map { it.at })
    }

    @Test
    fun theOrderOfWhatIsKeptIsUnchanged() {
        val acts = listOf(act(10, "a"), act(20, "b"), act(30, "a"))
        assertEquals(acts, RuleSync.outsideLock(acts) { false })
    }

    @Test
    fun nothingIsDroppedWhenThereIsNoWindowAndEverythingWhenItNeverEnds() {
        val acts = listOf(act(1), act(2), act(3))
        assertEquals(3, RuleSync.outsideLock(acts) { false }.size)
        assertTrue(RuleSync.outsideLock(acts) { true }.isEmpty())
        assertTrue(RuleSync.outsideLock(emptyList()) { true }.isEmpty())
    }

    @Test
    fun aLevelSetWhileTheLightIsOnIsDroppedInTheWindowToo() {
        val kept = RuleSync.outsideLock(listOf(act(90, whileOn = true), act(200, whileOn = true)), window)
        assertEquals(listOf(t0.plusMinutes(200)), kept.map { it.at })
    }

    @Test
    fun aRealPlanLosesOnlyTheChangesThatFallInTheWindow() {
        // Evening ON at minute 30 with a level, OFF at minute 100 (inside the window), next ON at minute 400.
        val events = listOf(
            RuleEvent(t0.plusMinutes(30), "d1", true, 40, "r1"),
            RuleEvent(t0.plusMinutes(100), "d1", false, null, "r1"),
            RuleEvent(t0.plusMinutes(400), "d1", true, 70, "r1"),
        )
        val plan = RuleSync.presetPlan(events, t0)
        val kept = RuleSync.outsideLock(plan, window)
        // The preset made one minute after the OFF (minute 101) is inside the window, so it is not made.
        assertTrue(plan.any { it.at == t0.plusMinutes(101) })
        assertTrue(kept.none { it.at == t0.plusMinutes(101) })
        // The ones outside it stay: the one made right now, and the level set when the first ON has fired.
        assertTrue(kept.any { it.at == t0 })
        assertTrue(kept.any { it.at == t0.plusMinutes(30).plusSeconds(20) })
    }
}
