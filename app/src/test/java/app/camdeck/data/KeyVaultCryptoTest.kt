package app.camdeck.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyVaultCryptoTest {
    // The least the opener accepts, so the tests stay quick. The real default is 200,000.
    private val fast = KeyVaultCrypto.MIN_ITERATIONS

    @Test
    fun theRightPassphraseOpensTheFile() {
        val file = KeyVaultCrypto.seal("{\"k\":\"sk-abc123\"}", "correct horse", fast)
        val r = KeyVaultCrypto.open(file, "correct horse")
        assertTrue(r is KeyVaultCrypto.Result.Ok)
        assertEquals("{\"k\":\"sk-abc123\"}", (r as KeyVaultCrypto.Result.Ok).payload)
    }

    @Test
    fun aWrongPassphraseDoesNot() {
        val file = KeyVaultCrypto.seal("secret", "correct horse", fast)
        assertTrue(KeyVaultCrypto.open(file, "correct horsf") is KeyVaultCrypto.Result.WrongPassphrase)
        assertTrue(KeyVaultCrypto.open(file, "") is KeyVaultCrypto.Result.WrongPassphrase)
    }

    @Test
    fun theFileDoesNotContainTheKeysAndEachFileIsDifferent() {
        val a = KeyVaultCrypto.seal("sk-abc123-visible?", "correct horse", fast)
        val b = KeyVaultCrypto.seal("sk-abc123-visible?", "correct horse", fast)
        assertFalse(a.contains("sk-abc123"))
        assertNotEquals(a, b)
    }

    @Test
    fun aChangedFileIsRefusedEvenWithTheRightPassphrase() {
        val o = JSONObject(KeyVaultCrypto.seal("secret value here", "correct horse", fast))
        val data = java.util.Base64.getDecoder().decode(o.getString("data"))
        data[0] = (data[0].toInt() xor 1).toByte()
        o.put("data", java.util.Base64.getEncoder().encodeToString(data))
        assertTrue(KeyVaultCrypto.open(o.toString(), "correct horse") is KeyVaultCrypto.Result.WrongPassphrase)
    }

    @Test
    fun thingsThatAreNotKeyBackupsAreRecognised() {
        assertTrue(KeyVaultCrypto.open("hello", "correct horse") is KeyVaultCrypto.Result.NotAVault)
        assertTrue(KeyVaultCrypto.open("{\"type\":\"something-else\"}", "correct horse") is KeyVaultCrypto.Result.NotAVault)
        val o = JSONObject(KeyVaultCrypto.seal("x", "correct horse", fast))
        assertTrue(KeyVaultCrypto.open(o.put("iter", 1).toString(), "correct horse") is KeyVaultCrypto.Result.NotAVault)
        assertTrue(KeyVaultCrypto.open(o.put("iter", 2_000_000_000).toString(), "correct horse") is KeyVaultCrypto.Result.NotAVault)
        assertTrue(KeyVaultCrypto.open(o.put("iter", fast).put("salt", "!!!").toString(), "correct horse") is KeyVaultCrypto.Result.NotAVault)
    }

    @Test
    fun passphraseRules() {
        assertTrue(KeyVaultCrypto.validPassphrase("12345678"))
        assertFalse(KeyVaultCrypto.validPassphrase("1234567"))
        assertFalse(KeyVaultCrypto.validPassphrase("        "))
        assertFalse(KeyVaultCrypto.validPassphrase(""))
    }

    @Test
    fun thePayloadKeepsEachPartUnderItsOwnName() {
        val text = KeyVaultPayload.build(
            mapOf("settings" to JSONObject().put("visionKey", "sk-1"), "protect" to JSONObject().put("apiKey", "pk-2")), 1234L
        )
        val back = KeyVaultPayload.parse(text)
        assertNotNull(back)
        assertEquals("sk-1", back!!["settings"]!!.getString("visionKey"))
        assertEquals("pk-2", back["protect"]!!.getString("apiKey"))
        assertEquals(2, back.size)
    }

    @Test
    fun somethingThatIsNotAPayloadIsRefused() {
        assertNull(KeyVaultPayload.parse("nope"))
        assertNull(KeyVaultPayload.parse("{\"v\":2,\"sources\":{}}"))
        assertNull(KeyVaultPayload.parse("{\"v\":1}"))
    }
}
