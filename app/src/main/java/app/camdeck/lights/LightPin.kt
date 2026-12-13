package app.camdeck.lights

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * The lighting PIN is never kept: only a salted PBKDF2 hash of it is. Pure (no Android), so it is unit tested.
 * Its own copy on purpose: the lights code doesn't depend on the music (Zemer) or settings code.
 */
object LightPinHash {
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

    /** False for anything that doesn't match, including missing or damaged saved values. Never throws. */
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
 * five minutes. It lives for as long as the app runs, not as long as a dialog, so closing and reopening the keypad doesn't reset it.
 */
class LightPinLockout {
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

/** What the screens need to know about the lighting PIN. The PIN itself is never in here. */
data class LightPinState(val hasPin: Boolean = false, val length: Int = 0)

/**
 * The PIN that opens "Set Shabbos lighting". It is its own PIN: not the Settings PIN and not the Zemer music PIN.
 *
 * Saved in the lighting file (`camdeck_lights`, the same one [LightStore] uses), which is kept out of Android backups, so the
 * hash never leaves the tablet. It survives app updates like the rest of the lighting settings. [LightStore] doesn't touch these
 * three keys and this object doesn't touch any of its keys.
 *
 * Until a lighting PIN is set, the tile keeps asking for the Settings PIN, so nothing stops working after an update.
 *
 * Never throws: a storage error makes [hasPin] false or [setPin] return false, and [check] returns false.
 */
object LightPin {
    private const val FILE = "camdeck_lights"
    private const val SALT = "pin_salt"
    private const val HASH = "pin_hash"
    private const val LEN = "pin_len"

    @Volatile private var sp: SharedPreferences? = null
    private val _state = MutableStateFlow(LightPinState())
    val state: StateFlow<LightPinState> = _state

    /** Wrong tries are counted here, not in the keypad, so closing and reopening it doesn't give a fresh set. */
    val lockout = LightPinLockout()

    @Synchronized
    fun init(context: Context) {
        if (sp != null) return
        sp = try {
            context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        } catch (_: Exception) {
            null
        }
        publish()
    }

    private fun publish() {
        _state.value = LightPinState(hasPin(), length())
    }

    fun hasPin(): Boolean {
        val p = sp ?: return false
        return try {
            p.getInt(LEN, 0) in 4..8 && !p.getString(SALT, null).isNullOrBlank() && !p.getString(HASH, null).isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }

    /** How many digits the PIN has (the keypad needs it), or 0 when there isn't one. */
    fun length(): Int = if (hasPin()) (try { sp?.getInt(LEN, 0) } catch (_: Exception) { 0 } ?: 0) else 0

    /** False when [pin] isn't 4 to 8 digits or couldn't be saved; then nothing changes. */
    @Synchronized
    fun setPin(pin: String): Boolean {
        if (!LightPinHash.validPin(pin)) return false
        val p = sp ?: return false
        return try {
            val salt = LightPinHash.newSalt()
            val hash = LightPinHash.hash(pin, salt)
            val saved = p.edit().putString(SALT, salt).putString(HASH, hash).putInt(LEN, pin.length).commit()
            if (saved) lockout.ok()
            publish()
            saved
        } catch (_: Exception) {
            false
        }
    }

    /** Removes the lighting PIN: the tile asks for the Settings PIN again. */
    @Synchronized
    fun clear() {
        try {
            sp?.edit()?.remove(SALT)?.remove(HASH)?.remove(LEN)?.commit()
        } catch (_: Exception) {
        }
        lockout.ok()
        publish()
    }

    fun check(pin: String): Boolean {
        val p = sp ?: return false
        if (!hasPin()) return false
        return try {
            LightPinHash.verify(pin, p.getString(SALT, null).orEmpty(), p.getString(HASH, null).orEmpty())
        } catch (_: Exception) {
            false
        }
    }
}
