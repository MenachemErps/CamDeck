package app.camdeck.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogRedactorTest {
    @Test fun cameraLoginInAnAddressIsHidden() {
        val r = LogRedactor.redact("Connecting rtsp://admin:hunter2@192.168.1.5:554/stream")
        assertFalse(r.contains("hunter2"))
        assertFalse(r.contains("admin"))
        assertTrue(r.contains("rtsp://***:***@192.168.1.5:554/stream"))
    }

    @Test fun aPasswordWithAnAtSignIsHiddenToo() {
        val r = LogRedactor.redact("rtsp://u:p@ss@cam/stream")
        assertFalse(r.contains("p@ss"))
        assertTrue(r.contains("@cam/stream"))
    }

    @Test fun namedSecretsKeepTheirNameAndLoseTheValue() {
        assertEquals("password=***&user=x", LogRedactor.redact("password=secret&user=x"))
        assertEquals("x-api-key: ***", LogRedactor.redact("x-api-key: abc123"))
        assertEquals("token: \"***\"", LogRedactor.redact("token: \"abc123\""))
    }

    @Test fun aBearerTokenIsHidden() {
        val r = LogRedactor.redact("Authorization: Bearer abcdefghijkl")
        assertFalse(r.contains("abcdefghijkl"))
        assertTrue(r.startsWith("Authorization:"))
    }

    @Test fun aKeyInTheQueryIsHidden() =
        assertEquals("https://<scrubbed-url-domain>/v1?key=***&x=1", LogRedactor.redact("https://<scrubbed-url-domain>/v1?key=ABCDEF&x=1"))

    @Test fun recognisableKeysAreHiddenAnywhere() {
        assertFalse(LogRedactor.redact("failed with sk-abcdefghijklmnopqrstuvwxyz123456").contains("abcdefghijkl"))
        assertFalse(LogRedactor.redact("key AIzaSyA1234567890abcdefghijklmnop").contains("A1234567890"))
    }

    @Test fun ordinaryLinesAreUntouched() {
        val lines = listOf(
            "Connected to the Zemer app",
            "Zemer's queue: 12 of 14 songs have an album, 0 have a track number",
            "Camera front: rtsp://192.168.1.5/stream",
            "Paused a song by an artist that isn't approved",
            "Backup completed (CamDeck-backup-2026-12-10.json)",
        )
        for (l in lines) assertEquals(l, LogRedactor.redact(l))
    }

    @Test fun emptyStaysEmpty() = assertEquals("", LogRedactor.redact(""))
}
