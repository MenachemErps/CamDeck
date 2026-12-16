package app.camdeck.music

import app.camdeck.music.ZemerNasRun.Result.COPIED
import app.camdeck.music.ZemerNasRun.Result.FAILED
import app.camdeck.music.ZemerNasRun.Result.SKIPPED
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The decisions of one copy run ([ZemerNasRun]). */
class ZemerNasRunTest {
    @Test
    fun nothingCopiedStopsAfterThreeFailures() {
        val s = ZemerNasRun.Streak()
        assertFalse(s.record(FAILED, 0))
        assertFalse(s.record(FAILED, 0))
        assertTrue(s.record(FAILED, 0))
    }

    @Test
    fun afterProgressStopsAfterFiveFailures() {
        val s = ZemerNasRun.Streak()
        assertFalse(s.record(COPIED, 1))
        repeat(4) { assertFalse(s.record(FAILED, 1)) }
        assertTrue(s.record(FAILED, 1))
        assertEquals(5, s.inRow)
    }

    /** Dec 16: songs that couldn't be made into an MP3 stopped the whole Recopy run. */
    @Test
    fun songsWithoutAnMp3NeverStopTheRun() {
        val s = ZemerNasRun.Streak()
        repeat(10) { assertFalse(s.record(SKIPPED, 0)) }
        assertEquals(0, s.inRow)
    }

    @Test
    fun aSkippedSongDoesNotEndARunOfFailures() {
        val s = ZemerNasRun.Streak()
        assertFalse(s.record(FAILED, 0))
        assertFalse(s.record(FAILED, 0))
        assertFalse(s.record(SKIPPED, 0))
        assertTrue(s.record(FAILED, 0))
    }

    @Test
    fun aCopiedSongEndsARunOfFailures() {
        val s = ZemerNasRun.Streak()
        assertFalse(s.record(FAILED, 0))
        assertFalse(s.record(FAILED, 0))
        assertFalse(s.record(COPIED, 1))
        assertEquals(0, s.inRow)
        repeat(4) { assertFalse(s.record(FAILED, 1)) }
    }

    @Test
    fun reconnectOnlyForRealFailures() {
        assertTrue(ZemerNasRun.mayReconnect(skipped = false, stopping = false, used = 0, max = 3))
        assertFalse(ZemerNasRun.mayReconnect(skipped = true, stopping = false, used = 0, max = 3))
        assertFalse(ZemerNasRun.mayReconnect(skipped = false, stopping = true, used = 0, max = 3))
        assertFalse(ZemerNasRun.mayReconnect(skipped = false, stopping = false, used = 3, max = 3))
    }

    @Test
    fun noTimeLeftUntilThreeSongs() {
        assertNull(ZemerNasRun.etaMs(60_000, 2, 10))
        assertNull(ZemerNasRun.etaMs(60_000, 0, 10))
    }

    @Test
    fun timeLeftIsTheAverageTimesWhatIsLeft() {
        assertEquals(700_000L, ZemerNasRun.etaMs(300_000, 3, 10))
    }

    @Test
    fun noTimeLeftWhenNothingIsLeftOrNoTimePassed() {
        assertNull(ZemerNasRun.etaMs(300_000, 10, 10))
        assertNull(ZemerNasRun.etaMs(0, 5, 10))
    }

    @Test
    fun timeLeftText() {
        assertEquals("about 1 min left", ZemerNasRun.etaText(1))
        assertEquals("about 1 min left", ZemerNasRun.etaText(0))
        assertEquals("about 12 min left", ZemerNasRun.etaText(700_000))
        assertEquals("about 59 min left", ZemerNasRun.etaText(59 * 60_000L))
        assertEquals("about 1 h left", ZemerNasRun.etaText(3_600_000))
        assertEquals("about 1 h 30 min left", ZemerNasRun.etaText(5_400_000))
        assertEquals("about 17 h 5 min left", ZemerNasRun.etaText((17 * 60 + 5) * 60_000L))
    }
}
