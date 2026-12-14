package app.camdeck.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream

class NetReadTest {
    private fun stream(s: String) = ByteArrayInputStream(s.toByteArray(Charsets.UTF_8))

    @Test fun smallAnswerIsReadWhole() = assertEquals("hello שלום", NetRead.readCapped(stream("hello שלום"), 100))

    @Test fun answerExactlyAtTheLimitIsFine() = assertEquals("x".repeat(50), NetRead.readCapped(stream("x".repeat(50)), 50))

    @Test fun tooLargeAnswerFails() {
        try {
            NetRead.readCapped(stream("x".repeat(20_000)), 10_000)
            fail("expected TooLarge")
        } catch (_: NetRead.TooLarge) {
        }
    }

    @Test fun cutKeepsTheStart() = assertEquals("x".repeat(10), NetRead.readCapped(stream("x".repeat(20_000)), 10, cut = true))

    /** BUG-4: an address that can't be parsed must not reach the log with its login or token. */
    @Test fun unparsedAddressLosesLoginAndPath() {
        val r = NetRead.redactUnparsed("rtsp://admin:hunter2@192.168.1.5:554/SECRETTOKEN?x=1")
        assertFalse(r.contains("hunter2"))
        assertFalse(r.contains("admin"))
        assertFalse(r.contains("SECRETTOKEN"))
        assertTrue(r.startsWith("rtsp://"))
        assertTrue(r.contains("192.168.1.5:554"))
    }

    @Test fun textWithoutSchemeIsHidden() = assertEquals("(address hidden)", NetRead.redactUnparsed("admin:pw@cam"))
}
