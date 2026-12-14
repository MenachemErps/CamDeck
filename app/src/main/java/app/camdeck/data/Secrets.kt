package app.camdeck.data

import app.camdeck.util.EventLog
import app.camdeck.util.KeystoreCipher
import app.camdeck.util.Opened
import app.camdeck.util.SecretCipher
import app.camdeck.util.SecretCodec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/**
 * Locks and unlocks the secret fields inside saved JSON, so the rest of the app keeps working with plain values in memory.
 * Only the stored text is locked: [Prefs] locks on the way out and unlocks on the way in.
 *
 * The same text is not locked twice: a value that was locked or unlocked before keeps its locked text, so a slider moving
 * (which saves the settings on every step) doesn't ask the key store for anything and doesn't change the saved file when no
 * key changed.
 *
 * A locked value that can't be unlocked (the key store isn't ready yet at start-up, or its key is gone after a reinstall) is
 * never thrown away: it comes back blank in memory, but its locked text is *held* under a path and written back unchanged
 * whenever the field is saved while still blank. So a hiccup at start-up can't destroy a key; the next start unlocks it. Typing
 * a new key replaces the held one; [discardHeld] (the "Forget them" button) drops them for good. A held camera password whose
 * camera no longer exists (deleted, or replaced by a restored backup) is dropped on the next save ([pruneHeld]), so the warning
 * about unreadable keys doesn't stay on for a key that is gone. That only happens for a document that has a `cameras` list at all:
 * one without it says nothing about which cameras exist, so nothing is dropped.
 *
 * A key that can't be *locked* (review SC-1): before, the key store failing gave the plain key back and it was saved as plain text.
 * Now locking is tried twice, and when it still fails nothing readable is saved: the field is written blank (or with the locked text
 * already held for it, so nothing older is lost), the key stays in memory so everything keeps working until the app restarts, and
 * every later save tries to lock it again. [sealFailures] counts these so Settings can say so. Without a cipher at all (unit tests
 * that don't lock) values pass through as before.
 *
 * Pure given a [SecretCipher], so it is unit tested.
 */
class SecretFields(private val cipher: SecretCipher?) {
    private val sealedOf = HashMap<String, String>()
    private val plainOf = HashMap<String, String>()
    private val held = LinkedHashMap<String, String>()
    private val _heldCount = MutableStateFlow(0)
    private val _sealFailures = MutableStateFlow(0)

    /** How many saved secrets are being kept locked because they couldn't be unlocked. */
    val heldCount: StateFlow<Int> = _heldCount

    /** How many times a key couldn't be locked and was therefore not saved (it is only in memory until the app restarts). */
    val sealFailures: StateFlow<Int> = _sealFailures

    /**
     * The locked text for [plain]. "" when the key store couldn't lock it (twice): never the plain text itself. With no cipher
     * (tests) the text passes through unchanged.
     */
    @Synchronized
    fun sealValue(plain: String): String {
        if (plain.isEmpty() || SecretCodec.isSealed(plain)) return plain
        sealedOf[plain]?.let { return it }
        if (cipher == null) return plain
        var s = SecretCodec.seal(plain, cipher)
        if (!SecretCodec.isSealed(s)) s = SecretCodec.seal(plain, cipher)
        if (!SecretCodec.isSealed(s)) {
            _sealFailures.value = _sealFailures.value + 1
            try { EventLog.log("Secrets", "A key couldn't be locked by the tablet's key store, so it wasn't saved") } catch (_: Throwable) {}
            return ""
        }
        remember(plain, s)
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

    // ---- locked text that couldn't be unlocked ----

    @Synchronized
    fun hold(path: String, locked: String) {
        held[path] = locked
        _heldCount.value = held.size
    }

    @Synchronized
    fun heldText(path: String): String? = held[path]

    @Synchronized
    fun release(path: String) {
        if (held.remove(path) != null) _heldCount.value = held.size
    }

    @Synchronized
    fun heldPaths(prefix: String): List<String> = held.keys.filter { it.startsWith(prefix) }

    /** Drops the held text under [prefix] whose path is not in [keep] (its field no longer exists). */
    @Synchronized
    fun pruneHeld(prefix: String, keep: Set<String>) {
        if (held.keys.removeAll { it.startsWith(prefix) && it !in keep }) _heldCount.value = held.size
    }

    @Synchronized
    fun discardHeld() {
        held.clear()
        _heldCount.value = 0
    }

    // ---- one field of one JSON object ----

    /**
     * Locks [key] in [o] (when it has a value). A blank field that has locked text held under [path] gets that text back, so
     * saving never loses it. A value that couldn't be locked is not saved: the field gets the held text, if any, else blank, and the
     * held text is kept. Returns [o].
     */
    fun sealIn(o: JSONObject, key: String, path: String = key): JSONObject {
        val plain = if (o.isNull(key)) "" else o.optString(key, "")
        if (plain.isEmpty()) {
            heldText(path)?.let { o.put(key, it) }
            return o
        }
        val sealed = sealValue(plain)
        if (sealed.isEmpty()) {
            o.put(key, heldText(path) ?: "")
            return o
        }
        release(path)
        if (sealed != plain) o.put(key, sealed)
        return o
    }

    /**
     * Unlocks [key] in [o]. False when it was locked and couldn't be unlocked: it is blank now and its locked text is held under
     * [path]. True otherwise.
     */
    fun openIn(o: JSONObject, key: String, path: String = key): Boolean {
        if (o.isNull(key)) return true
        val text = o.optString(key, "")
        return when (val r = openValue(text)) {
            is Opened.Value -> {
                if (text != r.text) o.put(key, r.text)
                release(path)
                true
            }
            Opened.Unreadable -> {
                o.put(key, "")
                hold(path, text)
                false
            }
        }
    }

    /** True when [key] holds a value that isn't locked (saved by an older version). */
    fun isPlainIn(o: JSONObject, key: String): Boolean {
        if (o.isNull(key)) return false
        val v = o.optString(key, "")
        return v.isNotEmpty() && !SecretCodec.isSealed(v)
    }

    // ---- the settings document ----

    /**
     * Locks every secret in the settings document [o]. Returns [o]. [o] must be the whole document (with all its cameras): a held
     * camera password that has no camera in it any more is dropped, but only when the document has a `cameras` list at all.
     */
    fun sealSettings(o: JSONObject): JSONObject {
        val seen = HashSet<String>()
        eachSettingsField(o) { c, k, p ->
            seen += p
            sealIn(c, k, p)
        }
        if (o.has("cameras")) pruneHeld(CAMERA_PREFIX, seen)
        return o
    }

    /** Unlocks every secret in [o]. Returns how many couldn't be unlocked (they are blank now and held). */
    fun openSettings(o: JSONObject): Int {
        var bad = 0
        eachSettingsField(o) { c, k, p -> if (!openIn(c, k, p)) bad++ }
        return bad
    }

    /** True when some secret in [o] is saved without being locked. */
    fun hasPlain(o: JSONObject): Boolean {
        var any = false
        eachSettingsField(o) { c, k, _ -> if (isPlainIn(c, k)) any = true }
        return any
    }

    private fun eachSettingsField(o: JSONObject, f: (JSONObject, String, String) -> Unit) {
        for (k in SETTINGS_KEYS) f(o, k, k)
        val cams = o.optJSONArray("cameras") ?: return
        for (i in 0 until cams.length()) {
            val c = cams.optJSONObject(i) ?: continue
            val id = c.optString("id", "").ifBlank { "#$i" }
            for (k in CAMERA_KEYS) f(c, k, CAMERA_PREFIX + id + ":" + k)
        }
    }

    companion object {
        /** The settings document's own secrets. The Settings PIN stays as it is: the app compares it as typed. */
        val SETTINGS_KEYS = listOf("visionKey", "googleWeatherKey", "updateToken")

        /** Inside every camera. */
        val CAMERA_KEYS = listOf("password")

        /** Held camera passwords are kept under "camera:<camera id>:<field>". */
        const val CAMERA_PREFIX = "camera:"
    }
}

/** The one instance the app uses, backed by the Android Keystore. */
object Secrets {
    val fields = SecretFields(KeystoreCipher)
}

/** How many saved secrets couldn't be unlocked at start (usually after a reinstall), and how many couldn't be locked, so Settings can say so. */
object SecretStatus {
    val unreadable: StateFlow<Int> get() = Secrets.fields.heldCount
    val notSaved: StateFlow<Int> get() = Secrets.fields.sealFailures
}
