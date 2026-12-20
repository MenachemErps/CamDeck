package app.camdeck.ui

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class ParshaSketchTrialTest {
    private fun day(d: Int) = LocalDate.of(2026, 12, d)
    @Test fun artIsLimitedToTheDisplayedParshaWeek() {
        assertFalse(ParshaSketchTrial.visible(day(19), false, false, true))
        assertTrue(ParshaSketchTrial.visible(day(20), false, false, true))
        assertTrue(ParshaSketchTrial.visible(day(26), false, false, true))
        assertFalse(ParshaSketchTrial.visible(day(26), true, false, true))
        assertFalse(ParshaSketchTrial.visible(day(27), false, false, true))
    }
    @Test fun eventAndHiddenParshaTakePrecedence() {
        assertFalse(ParshaSketchTrial.visible(day(23), false, true, true))
        assertFalse(ParshaSketchTrial.visible(day(23), false, false, false))
    }
}
