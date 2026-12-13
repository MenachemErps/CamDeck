package app.camdeck.data

import org.json.JSONObject
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * The key backup file: your keys, locked with a passphrase you choose (PBKDF2-HMAC-SHA256 to make an AES-256 key, AES-GCM
 * to lock). The file says what it is and how it was made, but nothing in it opens without the passphrase, and CamDeck
 * can't recover a forgotten one. Pure (no Android), so it is unit tested.
 */
object KeyVaultCrypto {
    const val TYPE = "camdeck-keys"
    const val VERSION = 1
    const val DEFAULT_ITERATIONS = 200_000
    const val MIN_ITERATIONS = 10_000
    const val MAX_ITERATIONS = 2_000_000
    const val MIN_PASSPHRASE = 8
    private const val AAD = "CamDeck key backup v1"

    sealed class Result {
        class Ok(val payload: String) : Result()

        /** Wrong passphrase, or the file was changed or damaged: they can't be told apart. */
        object WrongPassphrase : Result()

        object NotAVault : Result()
    }

    fun validPassphrase(p: String): Boolean = p.length >= MIN_PASSPHRASE && p.isNotBlank()

    private fun derive(passphrase: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, 256)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun b64(b: ByteArray): String = Base64.getEncoder().encodeToString(b)

    /** The file's text. Slow on purpose (a second or so on a tablet): call it off the main thread. */
    fun seal(payload: String, passphrase: String, iterations: Int = DEFAULT_ITERATIONS): String {
        val random = SecureRandom()
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val iv = ByteArray(12).also { random.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(derive(passphrase, salt, iterations), "AES"), GCMParameterSpec(128, iv))
        c.updateAAD(AAD.toByteArray(Charsets.UTF_8))
        val data = c.doFinal(payload.toByteArray(Charsets.UTF_8))
        return JSONObject()
            .put("app", "CamDeck").put("type", TYPE).put("v", VERSION)
            .put("kdf", "PBKDF2WithHmacSHA256").put("iter", iterations)
            .put("salt", b64(salt)).put("iv", b64(iv)).put("data", b64(data))
            .toString(2)
    }

    /** Never throws. Slow on purpose: call it off the main thread. */
    fun open(text: String, passphrase: String): Result {
        val o = try { JSONObject(text) } catch (_: Exception) { return Result.NotAVault }
        if (o.optString("type") != TYPE || o.optInt("v", 0) != VERSION) return Result.NotAVault
        val iterations = o.optInt("iter", 0)
        if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) return Result.NotAVault
        val parts = try {
            Triple(
                Base64.getDecoder().decode(o.getString("salt")),
                Base64.getDecoder().decode(o.getString("iv")),
                Base64.getDecoder().decode(o.getString("data"))
            )
        } catch (_: Exception) {
            return Result.NotAVault
        }
        val (salt, iv, data) = parts
        if (salt.size < 8 || iv.size != 12 || data.size < 16) return Result.NotAVault
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(derive(passphrase, salt, iterations), "AES"), GCMParameterSpec(128, iv))
            c.updateAAD(AAD.toByteArray(Charsets.UTF_8))
            Result.Ok(String(c.doFinal(data), Charsets.UTF_8))
        } catch (_: GeneralSecurityException) {
            Result.WrongPassphrase
        }
    }
}

/** What goes inside the locked file: one part per kind of key. Pure. */
object KeyVaultPayload {
    fun build(parts: Map<String, JSONObject>, at: Long): String {
        val sources = JSONObject()
        parts.forEach { (id, json) -> sources.put(id, json) }
        return JSONObject().put("v", 1).put("at", at).put("sources", sources).toString()
    }

    /** The parts by id, or null when [text] isn't a payload. */
    fun parse(text: String): Map<String, JSONObject>? {
        return try {
            val o = JSONObject(text)
            if (o.optInt("v", 0) != 1) return null
            val sources = o.optJSONObject("sources") ?: return null
            val out = LinkedHashMap<String, JSONObject>()
            sources.keys().forEach { id -> sources.optJSONObject(id)?.let { out[id] = it } }
            out
        } catch (_: Exception) {
            null
        }
    }
}
