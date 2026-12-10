package app.camdeck.zemer

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * The rules for who may play what from Zemer. No Android in here, so every rule can be tested.
 *
 * An artist is approved when the name is on the approved list. A track's credit ("A, B") is approved when every artist in it is
 * approved, or when the whole text is itself an approved name. Anything unknown is not approved: a missing or empty artist never
 * plays on the strength of the approved list.
 */
object ZemerRules {
    private val MARKS = Regex("[\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]")
    private val SPACES = Regex("\\s+")

    /** The form names are compared in: no direction marks, one space between words, lower case. */
    fun normalize(name: String): String = name.replace(MARKS, "").replace(SPACES, " ").trim().lowercase(Locale.ROOT)

    /** "A, B" becomes ["a", "b"]. Zemer joins the artists of a track with a comma and a space. */
    fun credits(credit: String): List<String> {
        val whole = normalize(credit)
        if (whole.isEmpty()) return emptyList()
        return whole.split(", ").map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** [approved] holds names already passed through [normalize]. */
    fun isApproved(credit: String, approved: Set<String>): Boolean {
        val whole = normalize(credit)
        if (whole.isEmpty() || approved.isEmpty()) return false
        if (whole in approved) return true
        val parts = credits(credit)
        return parts.isNotEmpty() && parts.all { it in approved }
    }

    /**
     * May this track play? Always, when [guard] is off (nothing started through CamDeck, and the "guard everything" option is off).
     * Otherwise when the Zemer PIN is in ([unlocked]), when the PIN holder started this playback ([authorized]), or when the
     * artist is approved.
     */
    fun mayPlay(credit: String, approved: Set<String>, unlocked: Boolean, authorized: Boolean, guard: Boolean): Boolean =
        !guard || unlocked || authorized || isApproved(credit, approved)
}

/** The Zemer PIN is never kept: only a salted PBKDF2 hash of it is. */
object PinHash {
    private const val ITERATIONS = 20_000

    fun validPin(pin: String): Boolean = pin.length in 4..8 && pin.all { it in '0'..'9' }

    fun newSalt(): String {
        val b = ByteArray(16)
        SecureRandom().nextBytes(b)
        return Base64.getEncoder().encodeToString(b)
    }

    fun hash(pin: String, saltB64: String): String {
        val spec = PBEKeySpec(pin.toCharArray(), Base64.getDecoder().decode(saltB64), ITERATIONS, 256)
        try {
            return Base64.getEncoder().encodeToString(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded)
        } finally {
            spec.clearPassword()
        }
    }

    fun verify(pin: String, saltB64: String, expectedHash: String): Boolean {
        if (saltB64.isBlank() || expectedHash.isBlank()) return false
        return try {
            MessageDigest.isEqual(hash(pin, saltB64).toByteArray(Charsets.UTF_8), expectedHash.toByteArray(Charsets.UTF_8))
        } catch (_: Exception) {
            false
        }
    }
}

/**
 * Wrong-PIN counting. Five wrong tries in a row lock the keypad for 30 seconds, the next five for 60, then 120, 240 and at most
 * five minutes. It lives for as long as the app runs, not as long as a dialog, so closing and reopening the screen doesn't reset it.
 */
class PinLockout {
    private var wrong = 0
    private var strikes = 0
    private var until = 0L

    fun remainingMs(now: Long): Long = (until - now).coerceAtLeast(0L)

    /** Records a wrong PIN. Returns how long the keypad now stays locked (0 when it doesn't). */
    fun fail(now: Long): Long {
        if (remainingMs(now) > 0) return remainingMs(now)
        wrong++
        if (wrong >= 5) {
            wrong = 0
            strikes++
            until = now + minOf(30_000L shl (strikes - 1).coerceAtMost(4), 300_000L)
        }
        return remainingMs(now)
    }

    fun ok() {
        wrong = 0
        strikes = 0
        until = 0L
    }
}
