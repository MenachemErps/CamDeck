package app.camdeck.info

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EventTimingTest {
    private val today = LocalDate.of(2026, 12, 18)
    private fun at(h: Int, m: Int, s: Int = 0) = LocalDateTime.of(today, LocalTime.of(h, m, s))
    private fun t(h: Int, m: Int = 0) = LocalTime.of(h, m)

    @Test
    fun anAllDayEventIsOverOnlyOnceItsDayHasPassed() {
        assertTrue(EventTiming.isOver(today.minusDays(1), null, null, at(9, 0)))
        assertFalse(EventTiming.isOver(today, null, null, at(23, 59)))
        assertFalse(EventTiming.isOver(today.plusDays(1), null, null, at(9, 0)))
    }

    @Test
    fun aTimedEventIsOverOnceItsEndHasPassed() {
        assertFalse(EventTiming.isOver(today, t(10), t(11), at(10, 30)))
        assertFalse(EventTiming.isOver(today, t(10), t(11), at(11, 0)))
        assertTrue(EventTiming.isOver(today, t(10), t(11), at(11, 1)))
    }

    @Test
    fun withoutAnEndItLastsOneHour() {
        assertFalse(EventTiming.isOver(today, t(10), null, at(10, 59)))
        assertTrue(EventTiming.isOver(today, t(10), null, at(11, 1)))
    }

    @Test
    fun anEventStartingLateInTheEveningIsNotOverAtOnce() {
        // An hour after 11:30 PM wraps to 12:30 AM, before the start: it used to count as over the moment it began.
        assertFalse(EventTiming.isOver(today, t(23, 30), null, at(23, 31)))
        assertFalse(EventTiming.isOver(today, t(23, 30), null, at(23, 59, 59)))
        assertFalse(EventTiming.isOver(today, t(23), null, at(23, 45)))
        // It is over the next day.
        assertTrue(EventTiming.isOver(today.minusDays(1), t(23, 30), null, at(0, 5)))
    }

    @Test
    fun anEndThatIsNotAfterTheStartCountsAsOneHour() {
        // Crossing midnight (23:00 to 01:00): one hour like the calendar copy, so it ends at the end of the day.
        assertFalse(EventTiming.isOver(today, t(23), t(1), at(23, 30)))
        // End equal to the start.
        assertFalse(EventTiming.isOver(today, t(10), t(10), at(10, 30)))
        assertTrue(EventTiming.isOver(today, t(10), t(10), at(11, 1)))
        // End before the start, earlier in the day.
        assertFalse(EventTiming.isOver(today, t(15), t(9), at(15, 30)))
        assertTrue(EventTiming.isOver(today, t(15), t(9), at(16, 1)))
    }

    @Test
    fun theEndTimeMatchesTheCalendarCopysRule() {
        assertEquals(t(11), EventTiming.endOf(t(10), t(11)))
        assertEquals(t(11), EventTiming.endOf(t(10), null))
        assertEquals(t(11), EventTiming.endOf(t(10), t(10)))
        assertEquals(t(11), EventTiming.endOf(t(10), t(9)))
        assertEquals(LocalTime.MAX, EventTiming.endOf(t(23, 30), null))
        assertEquals(LocalTime.MAX, EventTiming.endOf(t(23), t(1)))
        // The last hour that still has a full hour left.
        assertEquals(t(23, 59), EventTiming.endOf(t(22, 59), null))
    }

    @Test
    fun aDayBeforeIsOverAndADayAfterIsNotWhateverTheTimes() {
        assertTrue(EventTiming.isOver(today.minusDays(1), t(23, 59), t(23, 59), at(0, 1)))
        assertFalse(EventTiming.isOver(today.plusDays(1), t(0, 0), t(0, 1), at(23, 59)))
    }
}
