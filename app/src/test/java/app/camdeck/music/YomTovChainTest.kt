package app.camdeck.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class YomTovChainTest {
    private fun t(d: Int, h: Int) = LocalDateTime.of(2026, 10, d, h, 0)
    private fun t(d: Int, h: Int, m: Int) = LocalDateTime.of(2026, 10, d, h, m)
    private val est = { c: LocalDateTime -> c.toLocalDate().plusDays(1).atTime(20, 0) }

    @Test fun aKnownHavdalahEndsTheSpan() {
        val s = YomTovChain.build(listOf(t(2, 18)), listOf(t(3, 20)), est)
        assertEquals(1, s.size)
        assertEquals(t(2, 18), s[0].start)
        assertEquals(t(3, 20), s[0].end)
        assertFalse(s[0].estimated)
    }

    @Test fun aSecondNightInsideAKnownSpanStartsNoNewSpan() {
        val s = YomTovChain.build(listOf(t(2, 18), t(3, 18)), listOf(t(4, 20)), est)
        assertEquals(1, s.size)
        assertEquals(t(4, 20), s[0].end)
    }

    @Test fun withoutAHavdalahTwoNightsAreOneRunWithNoUnlockedDay() {
        val s = YomTovChain.build(listOf(t(2, 18), t(3, 18)), emptyList(), est)
        assertEquals(1, s.size)
        assertEquals(t(2, 18), s[0].start)
        assertEquals(t(4, 20), s[0].end)
        assertTrue(s[0].estimated)
    }

    @Test fun aSecondNightLitJustAfterTheEstimatedEndStillJoins() {
        // The estimate says day one ends at 20:00; the second-night candles are lit after nightfall, at 20:40.
        val s = YomTovChain.build(listOf(t(2, 18), t(3, 20, 40)), emptyList(), est)
        assertEquals(1, s.size)
        assertEquals(t(4, 20), s[0].end)
    }

    @Test fun aYomTovStartingSundayNightDoesNotLockSundayDaytime() {
        // Shabbos candles Friday the 2nd (estimated end Saturday 20:00), Yom Tov candles Sunday the 4th at 18:00.
        val s = YomTovChain.build(listOf(t(2, 18), t(4, 18)), emptyList(), est)
        assertEquals(2, s.size)
        assertEquals(t(3, 20), s[0].end)
        assertEquals(t(4, 18), s[1].start)
    }

    @Test fun aShabbosAWeekLaterIsASeparateSpan() {
        val s = YomTovChain.build(listOf(t(2, 18), t(9, 18)), emptyList(), est)
        assertEquals(2, s.size)
        assertEquals(t(3, 20), s[0].end)
    }

    @Test fun yomTovRightBeforeShabbosJoinsIntoOneRun() {
        val s = YomTovChain.build(listOf(t(1, 18), t(2, 18), t(3, 18)), emptyList(), est)
        assertEquals(1, s.size)
        assertEquals(t(4, 20), s[0].end)
    }

    @Test fun aKnownHavdalahLaterInARunMakesItExact() {
        val s = YomTovChain.build(listOf(t(2, 18), t(3, 18)), listOf(t(4, 21)), est)
        assertEquals(t(4, 21), s[0].end)
    }

    @Test fun nothingGivesNothing() = assertTrue(YomTovChain.build(emptyList(), emptyList(), est).isEmpty())
}
