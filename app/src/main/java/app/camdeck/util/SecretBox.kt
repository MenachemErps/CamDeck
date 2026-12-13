package app.camdeck.util

import java.util.Base64

/** Locks and unlocks bytes. The real one uses the Android Keystore; tests use a fake. */
interface SecretCipher {
    /** Returns everything needed to unlock again (the random start value and the locked bytes). */
    fun encrypt(plain: ByteArray): ByteArray

    fun decrypt(blob: ByteArray): ByteArray
}

/** What a saved secret turned out to be. */
sealed class Opened {
    /** The secret: it was saved as plain text (an older version) or it was unlocked. */
    class Value(val text: String) : Opened()

    /** It is locked and can't be unlocked here (the key store's key is gone, e.g. after a reinstall or on another tablet). */
    object Unreadable : Opened()
}

/**
 * The text form of a locked secret: "enc1:" followed by the locked bytes in Base64. Pure (no Android), so it is unit tested.
 *
 * Nothing here throws. Locking that fails gives the text back unchanged, so a key is never lost because the key store
 * had a problem; unlocking that fails gives [Opened.Unreadable].
 */
object SecretCodec {
    const val PREFIX = "enc1:"

    fun isSealed(text: String): Boolean = text.startsWith(PREFIX)

    fun seal(text: String, cipher: SecretCipher?): String {
        if (text.isEmpty() || isSealed(text) || cipher == null) return text
        return try {
            PREFIX + Base64.getEncoder().encodeToString(cipher.encrypt(text.toByteArray(Charsets.UTF_8)))
        } catch (_: Exception) {
            text
        }
    }

    fun open(text: String, cipher: SecretCipher?): Opened {
        if (!isSealed(text)) return Opened.Value(text)
        if (cipher == null) return Opened.Unreadable
        return try {
            val blob = Base64.getDecoder().decode(text.substring(PREFIX.length))
            Opened.Value(String(cipher.decrypt(blob), Charsets.UTF_8))
        } catch (_: Exception) {
            Opened.Unreadable
        }
    }
}
