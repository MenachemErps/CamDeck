package app.camdeck.data

import app.camdeck.util.KeystoreCipher
import app.camdeck.util.Opened
import app.camdeck.util.SecretCipher
import app.camdeck.util.SecretCodec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject

/**
 * Locks and unlocks the secret fields inside saved JSON, so the rest of the app keeps working with plain values in memory.
 * Only the stored text is locked: [Prefs] locks on the way out and unlocks on the way in.
 *
 * The same text is not locked twice: a value that was locked or unlocked before keeps its locked text, so a slider moving
 * (which saves the settings on every step) doesn't ask the key store for anything and doesn't change the saved file when no
 * key changed. Pure given a [SecretCipher], so it is unit tested.
 */
class SecretFields(private val cipher: SecretCipher?) {
    private val sealedOf = HashMap<String, String>()
    private val plainOf = HashMap<String, String>()

    @Synchronized
    fun sealValue(plain: String): String {
        if (plain.isEmpty() || SecretCodec.isSealed(plain)) return plain
        sealedOf[plain]?.let { return it }
        val s = SecretCodec.seal(plain, cipher)
        if (SecretCodec.isSealed(s)) remember(plain, s)
        return s
    }

    @Synchronized
    fun openValue(text: String): Opened {
        if (!SecretCodec.isSealed(text)) return Opened.Value(text)
        plainOf[text]?.let { return Opened.Value(it) }
        val r = SecretCodec.open(text, cipher)
        if (r is Opened.Value) remember(r.text, text)
        return r
    }

    private fun remember(plain: String, sealed: String) {
        if (sealedOf.size >= 64) {
            sealedOf.clear()
            plainOf.clear()
        }
        sealedOf[plain] = sealed
        plainOf[sealed] = plain
    }

    // ---- one field of one JSON object (the AI backup keys use this) ----

    /** Locks [key] in [o] (when it has a value). Returns [o]. */
    fun sealIn(o: JSONObject, key: String): JSONObject {
        swap(o, key) { sealValue(it) }
        return o
    }

    /** Unlocks [key] in [o]. False when it was locked and couldn't be unlocked (it is blank now); true otherwise. */
    fun openIn(o: JSONObject, key: String): Boolean {
        var ok = true
        swap(o, key) { t ->
            when (val r = openValue(t)) {
                is Opened.Value -> r.text
                Opened.Unreadable -> {
                    ok = false
                    ""
                }
            }
        }
        return ok
    }

    /** True when [key] holds a value that isn't locked (saved by an older version). */
    fun isPlainIn(o: JSONObject, key: String): Boolean {
        if (o.isNull(key)) return false
        val v = o.optString(key, "")
        return v.isNotEmpty() && !SecretCodec.isSealed(v)
    }

    // ---- the settings document ----

    /** Locks every secret in the settings document [o]. Returns [o]. */
    fun sealSettings(o: JSONObject): JSONObject {
        eachSettingsField(o) { c, k -> sealIn(c, k) }
        return o
    }

    /** Unlocks every secret in [o]. Returns how many couldn't be unlocked (they are blank now). */
    fun openSettings(o: JSONObject): Int {
        var bad = 0
        eachSettingsField(o) { c, k -> if (!openIn(c, k)) bad++ }
        return bad
    }

    /** True when some secret in [o] is saved without being locked. */
    fun hasPlain(o: JSONObject): Boolean {
        var any = false
        eachSettingsField(o) { c, k -> if (isPlainIn(c, k)) any = true }
        return any
    }

    private fun eachSettingsField(o: JSONObject, f: (JSONObject, String) -> Unit) {
        for (k in SETTINGS_KEYS) f(o, k)
        val cams = o.optJSONArray("cameras") ?: return
        for (i in 0 until cams.length()) {
            val c = cams.optJSONObject(i) ?: continue
            for (k in CAMERA_KEYS) f(c, k)
        }
    }

    private fun swap(o: JSONObject, key: String, change: (String) -> String) {
        if (o.isNull(key)) return
        val old = o.optString(key, "")
        val new = change(old)
        if (new != old) o.put(key, new)
    }

    companion object {
        /** The settings document's own secrets. The Settings PIN stays as it is: the app compares it as typed. */
        val SETTINGS_KEYS = listOf("visionKey", "googleWeatherKey", "updateToken")

        /** Inside every camera. */
        val CAMERA_KEYS = listOf("password")
    }
}

/** The one instance the app uses, backed by the Android Keystore. */
object Secrets {
    val fields = SecretFields(KeystoreCipher)
}

/** How many saved secrets couldn't be unlocked at start (usually after a reinstall), so Settings can say so. */
object SecretStatus {
    private val _unreadable = MutableStateFlow(0)
    val unreadable: StateFlow<Int> = _unreadable

    fun add(n: Int) {
        if (n > 0) _unreadable.update { it + n }
    }

    fun clear() {
        _unreadable.value = 0
    }
}
