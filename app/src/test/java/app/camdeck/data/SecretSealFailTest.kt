package app.camdeck.data

import app.camdeck.util.SecretCipher
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Review SC-1: a key the key store can't lock is never written as plain text. */
class SecretSealFailTest {
    private class Broken : SecretCipher {
        var calls = 0
        override fun encrypt(plain: ByteArray): ByteArray { calls++; throw IllegalStateException("keystore down") }
        override fun decrypt(blob: ByteArray): ByteArray = throw IllegalStateException("keystore down")
    }

    /** Locks on the second try: the one retry is enough. */
    private class Flaky : SecretCipher {
        var calls = 0
        override fun encrypt(plain: ByteArray): ByteArray { calls++; if (calls == 1) throw IllegalStateException("hiccup"); return plain.reversedArray() }
        override fun decrypt(blob: ByteArray): ByteArray = blob.reversedArray()
    }

    @Test fun failedLockIsNotSavedAsPlainText() {
        val c = Broken()
        val f = SecretFields(c)
        assertEquals("", f.sealValue("my-secret"))
        assertEquals(2, c.calls)
        assertEquals(1, f.sealFailures.value)
        val o = JSONObject().put("visionKey", "my-secret")
        f.sealSettings(o)
        assertFalse(o.toString().contains("my-secret"))
    }

    @Test fun failedLockKeepsTheHeldTextInsteadOfBlanking() {
        val f = SecretFields(Broken())
        f.hold("visionKey", "enc1:OLD")
        val o = JSONObject().put("visionKey", "new-secret")
        f.sealIn(o, "visionKey")
        assertEquals("enc1:OLD", o.getString("visionKey"))
        assertEquals("enc1:OLD", f.heldText("visionKey"))
    }

    @Test fun oneRetryIsEnough() {
        val f = SecretFields(Flaky())
        val s = f.sealValue("abc")
        assertTrue(s.startsWith("enc1:"))
        assertEquals(0, f.sealFailures.value)
    }

    @Test fun noCipherPassesThroughAsBefore() = assertEquals("abc", SecretFields(null).sealValue("abc"))
}
