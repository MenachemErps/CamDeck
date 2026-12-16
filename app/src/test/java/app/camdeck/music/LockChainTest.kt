package app.camdeck.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

class LockChainTest {
    private fun at(day: Int, h: Int, m: Int = 0) = LocalDateTime.of(2027, 5, day, h, m)
    private fun w(a: LocalDateTime, b: LocalDateTime) = ShabbosGuard.Window(a, b, true)

    /** Shabbos, then a Yom Tov that starts before Shabbos ends: the end shown is the Yom Tov's end. */
    @Test fun overlappingWindowsAreOneLock() {
        val shabbos = w(at(7, 19), at(8, 21))
        val yomTov = w(at(8, 19, 30), at(10, 21))
        val r = LockChain.current(listOf(shabbos, yomTov), at(8, 10))
        assertEquals(at(7, 19), r?.start)
        assertEquals(at(10, 21), r?.end)
    }

    @Test fun aWindowStartingExactlyAtTheEndJoins() {
        val a = w(at(7, 19), at(8, 21))
        val b = w(at(8, 21), at(9, 21))
        assertEquals(at(9, 21), LockChain.current(listOf(a, b), at(8, 12))?.end)
    }

    @Test fun aGapIsNotJoined() {
        val a = w(at(7, 19), at(8, 21))
        val b = w(at(9, 19), at(10, 21))
        assertEquals(at(8, 21), LockChain.current(listOf(a, b), at(8, 12))?.end)
    }

    @Test fun nothingOutsideTheWindows() {
        assertNull(LockChain.current(listOf(w(at(7, 19), at(8, 21))), at(9, 12)))
        assertNull(LockChain.current(listOf(w(at(7, 19), at(8, 21))), at(8, 21)))
    }
}
