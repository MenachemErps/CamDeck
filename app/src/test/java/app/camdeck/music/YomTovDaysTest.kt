package app.camdeck.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class YomTovDaysTest {
    @Test fun diasporaDays() {
        for (d in listOf(1, 2, 10, 15, 16, 22, 23)) assertTrue("Tishrei $d", YomTovDays.isYomTov(0, d, false))
        for (d in listOf(15, 16, 21, 22)) assertTrue("Nisan $d", YomTovDays.isYomTov(7, d, false))
        for (d in listOf(6, 7)) assertTrue("Sivan $d", YomTovDays.isYomTov(9, d, false))
        assertFalse(YomTovDays.isYomTov(0, 17, false))
        assertFalse("Chanukah is not Yom Tov", YomTovDays.isYomTov(2, 25, false))
    }

    @Test fun israelHasOneDayExceptRoshHashana() {
        assertTrue(YomTovDays.isYomTov(0, 2, true))
        assertFalse(YomTovDays.isYomTov(0, 16, true))
        assertFalse(YomTovDays.isYomTov(7, 22, true))
        assertFalse(YomTovDays.isYomTov(9, 7, true))
    }

    /** Thursday and Friday Yom Tov run straight into Shabbos: one lock to Saturday night. */
    @Test fun yomTovBeforeShabbosJoinsIt() {
        val thu = LocalDate.of(2027, 4, 22) // a Thursday
        val days = (0L..6L).map { thu.minusDays(1).plusDays(it) }
        val r = YomTovDays.runs(days) { it == thu || it == thu.plusDays(1) }
        assertEquals(listOf(thu to thu.plusDays(2)), r)
    }

    @Test fun separateRuns() {
        val start = LocalDate.of(2027, 1, 4) // Monday
        val days = (0L..9L).map { start.plusDays(it) }
        val yt = setOf(start, start.plusDays(1), start.plusDays(7))
        val r = YomTovDays.runs(days) { it in yt }
        assertEquals(2, r.size)
        assertEquals(start to start.plusDays(1), r[0])
    }
}
