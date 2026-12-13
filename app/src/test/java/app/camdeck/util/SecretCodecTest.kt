package app.camdeck.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SecretCodecTest {
    private fun text(o: Opened): String = (o as Opened.Value).text

    @Test
    fun aLockedSecretUnlocksToTheSameText() {
        val c = FakeCipher()
        val sealed = SecretCodec.seal("sk-abc123", c)
        assertTrue(sealed.startsWith("enc1:"))
        assertFalse(sealed.contains("sk-abc123"))
        assertEquals("sk-abc123", text(SecretCodec.open(sealed, c)))
    }

    @Test
    fun unicodeSurvives() {
        val c = FakeCipher()
        assertEquals("\u05E9\u05DC\u05D5\u05DD-key", text(SecretCodec.open(SecretCodec.seal("\u05E9\u05DC\u05D5\u05DD-key", c), c)))
    }

    @Test
    fun plainTextFromAnOlderVersionIsReadAsIs() {
        assertEquals("sk-old", text(SecretCodec.open("sk-old", FakeCipher())))
        assertEquals("", text(SecretCodec.open("", FakeCipher())))
    }

    @Test
    fun emptyAndAlreadyLockedTextIsLeftAlone() {
        val c = FakeCipher()
        assertEquals("", SecretCodec.seal("", c))
        val sealed = SecretCodec.seal("abc12345", c)
        assertSame(sealed, SecretCodec.seal(sealed, c))
        assertEquals(1, c.encryptCalls)
    }

    @Test
    fun aKeyStoreThatFailsToLockNeverLosesTheKey() {
        assertEquals("sk-abc123", SecretCodec.seal("sk-abc123", FakeCipher(failEncrypt = true)))
        assertEquals("sk-abc123", SecretCodec.seal("sk-abc123", null))
    }

    @Test
    fun aKeyThatCantBeUnlockedIsUnreadableNotAnException() {
        val sealed = SecretCodec.seal("sk-abc123", FakeCipher())
        assertTrue(SecretCodec.open(sealed, FakeCipher(failDecrypt = true)) is Opened.Unreadable)
        assertTrue(SecretCodec.open(sealed, null) is Opened.Unreadable)
    }

    @Test
    fun damagedLockedTextIsUnreadable() {
        assertTrue(SecretCodec.open("enc1:!!!not base64!!!", FakeCipher()) is Opened.Unreadable)
        assertTrue(SecretCodec.open("enc1:", FakeCipher()) is Opened.Unreadable)
    }
}
