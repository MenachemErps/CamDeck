package app.camdeck.info

import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HebrewWeekTest {
    private val day = LocalDate.of(2019, 11, 5)

    // Seven consecutive evening-to-evening windows, as the photo code builds them:
    // window 0 is Nov 2 18:00 to Nov 3 18:00, window 3 is Nov 5 18:00 to Nov 6 18:00, window 6 is Nov 8 18:00 to Nov 9 18:00.
    private val start = LocalDateTime.of(2019, 11, 2, 18, 0)
    private val windows = (0 until 7).map { start.plusDays(it.toLong()) to start.plusDays(it + 1L) }

    @Test
    fun theWeekIsSevenDaysWithTheDateInTheMiddle() {
        val d = HebrewWeek.days(day)
        assertEquals(7, d.size)
        assertEquals(day.minusDays(3), d.first())
        assertEquals(day, d[HebrewWeek.HALF])
        assertEquals(day.plusDays(3), d.last())
    }

    @Test
    fun aTakenTextIsReadWithOrWithoutAnOffset() {
        val expected = LocalDateTime.of(2019, 11, 5, 20, 15, 0)
        assertEquals(expected, HebrewWeek.parseTaken("2019-11-05T20:15:00.000Z"))
        assertEquals(expected, HebrewWeek.parseTaken("2019-11-05T20:15:00+02:00"))
        assertEquals(expected, HebrewWeek.parseTaken("2019-11-05T20:15:00"))
    }

    @Test
    fun anUnreadableTakenTextGivesNull() {
        assertNull(HebrewWeek.parseTaken(""))
        assertNull(HebrewWeek.parseTaken("junk"))
        assertNull(HebrewWeek.parseTaken("2019-11-05"))
        assertNull(HebrewWeek.parseTaken("not-a-date-at-all-xx"))
    }

    @Test
    fun aPictureLandsInTheWindowThatHoldsIt() {
        assertEquals(0, HebrewWeek.bucket(LocalDateTime.of(2019, 11, 2, 18, 0), windows))
        assertEquals(0, HebrewWeek.bucket(LocalDateTime.of(2019, 11, 3, 17, 59), windows))
        // The end of one window is the start of the next.
        assertEquals(1, HebrewWeek.bucket(LocalDateTime.of(2019, 11, 3, 18, 0), windows))
        assertEquals(3, HebrewWeek.bucket(LocalDateTime.of(2019, 11, 5, 20, 0), windows))
        assertEquals(6, HebrewWeek.bucket(LocalDateTime.of(2019, 11, 9, 17, 59), windows))
    }

    @Test
    fun aTimeJustOutsideTheWeekGoesToTheNearestEnd() {
        assertEquals(0, HebrewWeek.bucket(LocalDateTime.of(2019, 11, 1, 0, 0), windows))
        assertEquals(6, HebrewWeek.bucket(LocalDateTime.of(2019, 12, 1, 0, 0), windows))
        assertEquals(0, HebrewWeek.bucket(LocalDateTime.of(2019, 11, 5, 12, 0), emptyList()))
    }

    @Test
    fun theWeekIsOnlyNeededWhenTheDayGivesFewPictures() {
        assertFalse(HebrewWeek.needsWeek(HebSpan.DAY, 0, 8))
        assertTrue(HebrewWeek.needsWeek(HebSpan.WEEK, 100, 8))
        assertTrue(HebrewWeek.needsWeek(HebSpan.FALLBACK, 0, 8))
        assertTrue(HebrewWeek.needsWeek(HebSpan.FALLBACK, 7, 8))
        assertFalse(HebrewWeek.needsWeek(HebSpan.FALLBACK, 8, 8))
        assertFalse(HebrewWeek.needsWeek(HebSpan.FALLBACK, 20, 8))
    }

    @Test
    fun theNumberIsHeldToItsRange() {
        // 0 counts as 1, so an empty day still falls back; 99 counts as 30.
        assertTrue(HebrewWeek.needsWeek(HebSpan.FALLBACK, 0, 0))
        assertFalse(HebrewWeek.needsWeek(HebSpan.FALLBACK, 1, 0))
        assertTrue(HebrewWeek.needsWeek(HebSpan.FALLBACK, 29, 99))
        assertFalse(HebrewWeek.needsWeek(HebSpan.FALLBACK, 30, 99))
    }

    @Test
    fun aSavedSpanIsReadBackAndAnythingElseIsTheDefault() {
        assertEquals(HebSpan.DAY, HebSpan.of("day"))
        assertEquals(HebSpan.WEEK, HebSpan.of("week"))
        assertEquals(HebSpan.FALLBACK, HebSpan.of("fallback"))
        assertEquals(HebSpan.FALLBACK, HebSpan.of(null))
        assertEquals(HebSpan.FALLBACK, HebSpan.of("nonsense"))
    }

    private val week = listOf(
        listOf("a1", "a2"), emptyList(), emptyList(), listOf("d1", "d2", "d3"), emptyList(), emptyList(), listOf("g1", "g2"),
    )

    @Test
    fun everythingIsTakenWhenThereIsRoom() {
        val all = HebrewWeek.pick(week, HebrewWeek.HALF, 20, centerFirst = true).map { it.second }
        assertEquals(listOf("a1", "a2", "d1", "d2", "d3", "g1", "g2"), all)
        assertEquals(all, HebrewWeek.pick(week, HebrewWeek.HALF, 7, centerFirst = false).map { it.second })
    }

    @Test
    fun nothingIsTakenWhenThereIsNoRoom() {
        assertTrue(HebrewWeek.pick(week, HebrewWeek.HALF, 0, centerFirst = true).isEmpty())
        assertTrue(HebrewWeek.pick(week, HebrewWeek.HALF, -2, centerFirst = false).isEmpty())
    }

    @Test
    fun theDatesOwnDayComesFirstWhenFallingBack() {
        val three = HebrewWeek.pick(week, HebrewWeek.HALF, 3, centerFirst = true)
        assertEquals(listOf("d1", "d2", "d3"), three.map { it.second })
        assertTrue(three.all { it.first == HebrewWeek.HALF })
        // One more place goes to another day, and the day index travels with the picture.
        val four = HebrewWeek.pick(week, HebrewWeek.HALF, 4, centerFirst = true)
        assertEquals(listOf("a1", "d1", "d2", "d3"), four.map { it.second })
        assertEquals(listOf(0, 3, 3, 3), four.map { it.first })
    }

    @Test
    fun alwaysTheWeekSpreadsAcrossTheWholeWeek() {
        val three = HebrewWeek.pick(week, HebrewWeek.HALF, 3, centerFirst = false)
        assertEquals(listOf("a1", "d1", "d3"), three.map { it.second })
    }

    @Test
    fun aDayWithTooManyIsSpreadEvenlyNotCutOff() {
        val busy = List(7) { i -> if (i == HebrewWeek.HALF) (1..10).map { "p$it" } else emptyList() }
        val got = HebrewWeek.pick(busy, HebrewWeek.HALF, 4, centerFirst = true).map { it.second }
        assertEquals(listOf("p1", "p3", "p6", "p8"), got)
    }
}
