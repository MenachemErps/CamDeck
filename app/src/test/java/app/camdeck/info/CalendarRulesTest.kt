package app.camdeck.info

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarRulesTest {
    private val ny = ZoneId.of("America/New_York")
    private val dec13 = LocalDate.of(2026, 12, 13)

    private fun utc(y: Int, m: Int, d: Int, h: Int = 0, min: Int = 0): Long =
        LocalDateTime.of(y, m, d, h, min).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun local(y: Int, m: Int, d: Int, h: Int, min: Int = 0): Long =
        LocalDateTime.of(y, m, d, h, min).atZone(ny).toInstant().toEpochMilli()

    // ---- what is still coming up

    @Test
    fun yesterdaysAllDayEventIsGoneOnceTodayHasBegun() {
        // 1 AM in New York on Dec 13 is 06:00 UTC. The 12-hour look-back still reaches yesterday's all-day event.
        val now = utc(2026, 12, 13, 6, 0)
        assertFalse(CalendarRules.stillUpcoming(utc(2026, 12, 12), utc(2026, 12, 13), true, now, dec13))
    }

    @Test
    fun todaysTomorrowsAndLongerAllDayEventsStay() {
        val now = utc(2026, 12, 13, 6, 0)
        assertTrue(CalendarRules.stillUpcoming(utc(2026, 12, 13), utc(2026, 12, 14), true, now, dec13))
        assertTrue(CalendarRules.stillUpcoming(utc(2026, 12, 14), utc(2026, 12, 15), true, now, dec13))
        // Dec 12 to Dec 14: still on its last day.
        assertTrue(CalendarRules.stillUpcoming(utc(2026, 12, 12), utc(2026, 12, 15), true, now, dec13))
    }

    @Test
    fun anAllDayEventOnItsLastDayIsGoneTheDayAfter() {
        val dec14 = LocalDate.of(2026, 12, 14)
        assertFalse(CalendarRules.stillUpcoming(utc(2026, 12, 12), utc(2026, 12, 14), true, utc(2026, 12, 14, 6, 0), dec14))
        assertTrue(CalendarRules.stillUpcoming(utc(2026, 12, 12), utc(2026, 12, 15), true, utc(2026, 12, 14, 6, 0), dec14))
    }

    @Test
    fun aTimedEventStaysUntilItsEndHasPassed() {
        val now = utc(2026, 12, 13, 6, 0)
        assertTrue(CalendarRules.stillUpcoming(utc(2026, 12, 13, 5, 0), utc(2026, 12, 13, 7, 0), false, now, dec13))
        assertFalse(CalendarRules.stillUpcoming(utc(2026, 12, 13, 5, 0), utc(2026, 12, 13, 5, 30), false, now, dec13))
        // Not started yet, and a zero-length one (a reminder) that is still ahead.
        assertTrue(CalendarRules.stillUpcoming(utc(2026, 12, 13, 8, 0), utc(2026, 12, 13, 9, 0), false, now, dec13))
        assertTrue(CalendarRules.stillUpcoming(utc(2026, 12, 13, 8, 0), utc(2026, 12, 13, 8, 0), false, now, dec13))
    }

    // ---- which dates an event covers

    @Test
    fun anAllDayEventIsReadInUtcNotInTheTabletsZone() {
        // Midnight UTC is the evening before in New York; the event is still on Dec 5.
        val (a, b) = CalendarRules.span(utc(2026, 12, 5), utc(2026, 12, 6), true, ny)
        assertEquals(LocalDate.of(2026, 12, 5), a)
        assertEquals(LocalDate.of(2026, 12, 5), b)
    }

    @Test
    fun aTimedEventIsReadInTheTabletsZone() {
        val (a, b) = CalendarRules.span(local(2026, 12, 31, 23), local(2027, 1, 1, 1), false, ny)
        assertEquals(LocalDate.of(2026, 12, 31), a)
        assertEquals(LocalDate.of(2027, 1, 1), b)
    }

    @Test
    fun anEventEndingAtMidnightDoesNotCoverTheNextDay() {
        val (_, b) = CalendarRules.span(local(2026, 12, 5, 22), local(2026, 12, 6, 0), false, ny)
        assertEquals(LocalDate.of(2026, 12, 5), b)
        val (_, c) = CalendarRules.span(utc(2026, 12, 5), utc(2026, 12, 6), true, ny)
        assertEquals(LocalDate.of(2026, 12, 5), c)
    }

    @Test
    fun aDamagedEventWhoseEndIsBeforeItsStartCoversItsStartDate() {
        val (a, b) = CalendarRules.span(utc(2026, 12, 5, 10), utc(2026, 12, 5, 9), false, ZoneOffset.UTC)
        assertEquals(LocalDate.of(2026, 12, 5), a)
        assertEquals(LocalDate.of(2026, 12, 5), b)
    }

    @Test
    fun aLongEventThatBeganBeforeTheMonthCoversTheDaysOfTheMonthUpToItsEnd() {
        val days = CalendarRules.daysIn(utc(2026, 10, 1), utc(2026, 12, 20), true, ny, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31))
        assertEquals(19, days.size)
        assertEquals(LocalDate.of(2026, 12, 1), days.first())
        assertEquals(LocalDate.of(2026, 12, 19), days.last())
    }

    @Test
    fun aMultiDayEventCoversEachOfItsDays() {
        val days = CalendarRules.daysIn(utc(2026, 12, 10), utc(2026, 12, 13), true, ny, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31))
        assertEquals(listOf(10, 11, 12).map { LocalDate.of(2026, 12, it) }, days)
    }

    @Test
    fun anEventAcrossTheTurnOfTheYearIsSplitBetweenTheMonths() {
        val begin = local(2026, 12, 31, 23)
        val end = local(2027, 1, 1, 1)
        assertEquals(listOf(LocalDate.of(2026, 12, 31)), CalendarRules.daysIn(begin, end, false, ny, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)))
        assertEquals(listOf(LocalDate.of(2027, 1, 1)), CalendarRules.daysIn(begin, end, false, ny, LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 31)))
        assertEquals(2, CalendarRules.daysIn(begin, end, false, ny, LocalDate.of(2026, 12, 30), LocalDate.of(2027, 1, 2)).size)
    }

    @Test
    fun anEventOutsideTheRangeCoversNoneOfIt() {
        // The January 1 all-day event shows up in a query for December (the query window is wider than the month); it has no December date.
        assertTrue(CalendarRules.daysIn(utc(2027, 1, 1), utc(2027, 1, 2), true, ny, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)).isEmpty())
        assertTrue(CalendarRules.daysIn(utc(2026, 11, 20), utc(2026, 11, 21), true, ny, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)).isEmpty())
    }
}
