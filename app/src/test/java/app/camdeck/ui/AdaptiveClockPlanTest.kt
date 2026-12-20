package app.camdeck.ui

import app.camdeck.data.CustomEvent
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class AdaptiveClockPlanTest {
    @Test fun wideClockPreservesSpaceForClockArtAndEvent() {
        val p = AdaptiveClockPlan.choose(682f, 305f, 170f, 150f)!!
        assertEquals(682f, p.clockWidth + p.eventWidth, .01f)
        assertEquals(682f * .32f, p.eventWidth, .01f)
        assertTrue(p.clockWidth - p.artworkWidth >= 305f)
        assertTrue(p.artworkWidth in 76f..170f)
        assertTrue(p.clockWidth > p.eventWidth)
    }

    @Test fun mediumWidthReducesEventToMinimumBeforeGivingUp() {
        val p = AdaptiveClockPlan.choose(550f, 305f, 170f, 150f)!!
        assertTrue(p.eventWidth >= 150f)
        assertTrue(p.eventWidth < 550f * .32f)
        assertTrue(p.artworkWidth >= 76f)
        assertTrue(p.clockWidth - p.artworkWidth >= 305f)
    }

    @Test fun narrowOrLargeFontFallsBackWithoutShrinkingClockText() {
        assertNull(AdaptiveClockPlan.choose(480f, 305f, 150f, 150f))
        assertNull(AdaptiveClockPlan.choose(682f, 460f, 170f, 180f))
        assertNull(AdaptiveClockPlan.choose(682f, 305f, 60f, 150f))
        assertNull(AdaptiveClockPlan.choose(Float.NaN, 305f, 170f, 150f))
    }

    @Test fun shortEventFreesSpaceForLargerArtwork() {
        val short = AdaptiveClockPlan.choose(650f, 320f, 210f, 104f, preferredEvent = 104f)!!
        val long = AdaptiveClockPlan.choose(650f, 320f, 210f, 104f, preferredEvent = 240f)!!
        assertEquals(104f, short.eventWidth, .01f)
        assertEquals(210f, short.artworkWidth, .01f)
        assertEquals(136.5f, long.artworkWidth, .01f)
        assertTrue(short.clockWidth - short.artworkWidth >= 320f)
        assertTrue(long.clockWidth - long.artworkWidth >= 320f)
    }

    @Test fun eventFreeClockCanUseFullHeightArtworkAndReducedSizeStillWorks() {
        val full = AdaptiveClockPlan.choose(650f, 320f, 252f, 0f, preferredEvent = 0f)!!
        assertEquals(0f, full.eventWidth, .01f)
        assertEquals(650f, full.clockWidth, .01f)
        assertEquals(252f, full.artworkWidth, .01f)
        val reduced = AdaptiveClockPlan.choose(530f, 320f, 63f, 104f, minimumArt = 38f, preferredEvent = 104f)!!
        assertEquals(63f, reduced.artworkWidth, .01f)
        assertNull(AdaptiveClockPlan.choose(650f, 320f, 252f, 0f, preferredEvent = Float.NaN))
    }

    @Test fun rowsFitWithCorrectSpaceForHiddenCount() {
        assertEquals(2, CompactClockEvents.visibleCount(listOf(26, 26, 26), 75, 3, 12, 3))
        assertEquals(3, CompactClockEvents.visibleCount(listOf(26, 26, 26), 84, 3, 12, 3))
        assertEquals(1, CompactClockEvents.visibleCount(listOf(26, 26), 45, 3, 12, 2))
        assertEquals(2, CompactClockEvents.visibleCount(listOf(26, 26), 55, 3, 12, 2))
        assertEquals(4, CompactClockEvents.visibleCount(List(4) { 26 }, 200, 3, 12, 9))
        assertEquals(0, CompactClockEvents.visibleCount(emptyList(), 80, 3, 12, 0))
    }

    @Test fun compactEventTimeIncludesDayAndAllDayLabel() {
        val day = LocalDate.of(2026, 12, 20)
        val e = CustomEvent(title = "Wedding", date = day, start = LocalTime.of(18, 30), end = LocalTime.of(20, 0))
        assertTrue(gridClockEventWhen(day, e, false, day).contains("Today · 6:30pm"))
        assertTrue(gridClockEventWhen(day.plusDays(1), e, true, day).contains("Tomorrow · 18:30"))
        assertTrue(gridClockEventWhen(day, e.copy(start = null), false, day).contains("All day"))
        assertTrue(gridClockEventWhen(day, e, false, day, full = true).contains("6:30pm–8:00pm"))
    }
}
