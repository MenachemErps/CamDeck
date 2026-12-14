package app.camdeck.music

import app.camdeck.music.ZemerNasSchedule.Outcome
import org.junit.Assert.assertEquals
import org.junit.Test

class ZemerNasScheduleTest {
    private val h = 3_600_000L

    @Test fun everythingCopiedStaysSixHourly() {
        val o = Outcome(left = 0)
        assertEquals(0, ZemerNasSchedule.nextStreak(o, 3))
        assertEquals(6 * h, ZemerNasSchedule.nextDelay(o, 0))
    }

    @Test fun progressWithSongsLeftRetriesInAnHour() {
        val o = Outcome(left = 5, copied = 20)
        val s = ZemerNasSchedule.nextStreak(o, 2)
        assertEquals(0, s)
        assertEquals(1 * h, ZemerNasSchedule.nextDelay(o, s))
    }

    @Test fun shabbosChecksHourlyWithoutGrowingTheBackoff() {
        val o = Outcome(left = 5, waiting = true)
        assertEquals(2, ZemerNasSchedule.nextStreak(o, 2))
        assertEquals(1 * h, ZemerNasSchedule.nextDelay(o, 2))
    }

    /** A NAS that is off: 2 h, 4 h, then never more often than 6 h. */
    @Test fun noProgressBacksOffToSixHours() {
        val o = Outcome(left = 5)
        var s = 0
        val delays = (1..5).map { s = ZemerNasSchedule.nextStreak(o, s); ZemerNasSchedule.nextDelay(o, s) }
        assertEquals(listOf(2 * h, 4 * h, 6 * h, 6 * h, 6 * h), delays)
    }
}
