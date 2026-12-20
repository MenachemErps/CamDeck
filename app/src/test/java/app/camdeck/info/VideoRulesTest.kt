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
    fun longVideosKeepTheirLengthAndNothingRefusesThem() {
        // There is no length limit any more: a long video's length is read and shown like a short one's.
        assertEquals(301, VideoRules.parseDuration("0:05:00.000001"))
        assertEquals(7_200, VideoRules.parseDuration("2:00:00"))
        assertEquals("2:00:00", VideoRules.clock(7_200_000))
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

    @Test
    fun aWrongKeyOrMissingVideoCanBeTriedAgainLater() {
        for (code in listOf(401, 403, 404, 302, 500, 503)) {
            val p = VideoRules.problem(code, false, "")
            assertFalse("HTTP $code must not be remembered", p.remember)
            assertTrue(p.note.isNotBlank())
        }
        assertTrue(VideoRules.problem(403, false, "").note.contains("asset.view"))
        assertTrue(VideoRules.problem(404, false, "").note.contains("no playable copy"))
        assertTrue(VideoRules.problem(500, false, "").note.contains("500"))
    }

    @Test
    fun aLostConnectionIsNotRememberedButAnUndecodableVideoIs() {
        val lost = VideoRules.problem(null, true, "ERROR_CODE_IO_NETWORK_CONNECTION_FAILED")
        assertFalse(lost.remember)
        assertTrue(lost.note.contains("Tap play to try again"))
        val format = VideoRules.problem(null, false, "ERROR_CODE_DECODING_FORMAT_UNSUPPORTED")
        assertTrue(format.remember)
        assertTrue(format.note.contains("ERROR_CODE_DECODING_FORMAT_UNSUPPORTED"))
        // An answer from Immich wins over a network flag.
        assertEquals(VideoRules.problem(404, false, "").note, VideoRules.problem(404, true, "x").note)
    }
}
