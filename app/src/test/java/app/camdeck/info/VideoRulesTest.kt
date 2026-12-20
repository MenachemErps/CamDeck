package app.camdeck.info

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoRulesTest {
    @Test
    fun aDurationIsReadInWholeSecondsRoundedUp() {
        assertEquals(13, VideoRules.parseDuration("0:00:12.345000"))
        assertEquals(12, VideoRules.parseDuration("0:00:12.000000"))
        assertEquals(65, VideoRules.parseDuration("0:01:05"))
        assertEquals(3723, VideoRules.parseDuration("1:02:03"))
        assertEquals(12, VideoRules.parseDuration("00:12"))
        assertEquals(90, VideoRules.parseDuration("01:30"))
        assertEquals(13, VideoRules.parseDuration("12.5"))
    }

    @Test
    fun aMissingOrUnreadableDurationIsZero() {
        assertEquals(0, VideoRules.parseDuration(null))
        assertEquals(0, VideoRules.parseDuration(""))
        assertEquals(0, VideoRules.parseDuration("null"))
        assertEquals(0, VideoRules.parseDuration("junk"))
        assertEquals(0, VideoRules.parseDuration("0:00:00.000000"))
        assertEquals(0, VideoRules.parseDuration("1:2:3:4"))
        assertEquals(0, VideoRules.parseDuration("-5"))
        assertEquals(0, VideoRules.parseDuration("NaN"))
    }

    @Test
    fun aHugeDurationDoesNotOverflow() {
        assertEquals(1_000_000, VideoRules.parseDuration("999999:00:00"))
    }

    @Test
    fun videosUpToFiveMinutesAreAllowedIncludingTheOldOneMinuteBoundary() {
        for (seconds in listOf(0, 59, 60, 61, 90, 180, 299, 300)) {
            assertTrue("Expected $seconds seconds to be allowed", VideoRules.lengthOk(seconds))
        }
        assertFalse(VideoRules.lengthOk(301))
        assertFalse(VideoRules.lengthOk(-1))
        assertTrue(VideoRules.lengthOk(VideoRules.parseDuration("0:04:59.999999")))
        assertTrue(VideoRules.lengthOk(VideoRules.parseDuration("0:05:00.000000")))
        assertFalse(VideoRules.lengthOk(VideoRules.parseDuration("0:05:00.000001")))
    }

    @Test
    fun aPreloadMarkerIncludesBothDurationAndStorageLimits() {
        val marker = VideoRules.preloadMarker("123")
        assertEquals("123|${VideoRules.MAX_SECONDS}|${VideoRules.MAX_BYTES}|${VideoRules.BUDGET_BYTES}|${VideoRules.FREE_RESERVE_BYTES}", marker)
        assertFalse(marker == "123")
        assertFalse(marker == VideoRules.preloadMarker("124"))
    }

    @Test
    fun theSizeRulesUseTheFileLimitAndTheBudget() {
        val mb = 1024L * 1024
        assertEquals(VideoRules.Verdict.OK, VideoRules.verdict(20 * mb, 0))
        assertEquals(VideoRules.Verdict.OK, VideoRules.verdict(600 * mb, 424 * mb))
        assertEquals(VideoRules.Verdict.TOO_BIG, VideoRules.verdict(600 * mb + 1, 0))
        assertEquals(VideoRules.Verdict.NO_ROOM, VideoRules.verdict(600 * mb, 424 * mb + 1))
        assertEquals(VideoRules.Verdict.NO_ROOM, VideoRules.verdict(10 * mb, 1019 * mb))
        assertEquals(VideoRules.Verdict.NO_ROOM, VideoRules.verdict(1, Long.MAX_VALUE))
        // Too big wins over no room when both are true.
        assertEquals(VideoRules.Verdict.TOO_BIG, VideoRules.verdict(601 * mb, 1000 * mb))
    }

    @Test
    fun aSizeThatIsNotAnnouncedPassesUntilBytesArrive() {
        assertEquals(VideoRules.Verdict.OK, VideoRules.verdict(0, 0))
        assertEquals(VideoRules.Verdict.OK, VideoRules.verdict(-1, 149L * 1024 * 1024))
    }

    @Test
    fun writesLeaveFreeDiskSpaceForTheTablet() {
        val reserve = VideoRules.FREE_RESERVE_BYTES
        assertTrue(VideoRules.fitsFreeSpace(600L * 1024 * 1024, reserve + 600L * 1024 * 1024))
        assertFalse(VideoRules.fitsFreeSpace(1, reserve))
        assertTrue(VideoRules.fitsFreeSpace(0, reserve))
        assertFalse(VideoRules.fitsFreeSpace(-1, reserve - 1))
        assertFalse(VideoRules.fitsFreeSpace(0, 0))
    }

    @Test
    fun onlyVideoAnswersAreAccepted() {
        assertTrue(VideoRules.looksLikeVideo("video/mp4"))
        assertTrue(VideoRules.looksLikeVideo("Video/QuickTime"))
        assertTrue(VideoRules.looksLikeVideo("application/octet-stream"))
        assertTrue(VideoRules.looksLikeVideo(null))
        assertTrue(VideoRules.looksLikeVideo(""))
        assertFalse(VideoRules.looksLikeVideo("application/json"))
        assertFalse(VideoRules.looksLikeVideo("text/html; charset=utf-8"))
        assertFalse(VideoRules.looksLikeVideo("image/jpeg"))
    }

    @Test
    fun theTimeTextIsMinutesAndSeconds() {
        assertEquals("0:00", VideoRules.clock(0))
        assertEquals("0:00", VideoRules.clock(-1))
        assertEquals("0:00", VideoRules.clock(999))
        assertEquals("0:07", VideoRules.clock(7_400))
        assertEquals("1:05", VideoRules.clock(65_000))
        assertEquals("1:02:03", VideoRules.clock(3_723_000))
    }
}
