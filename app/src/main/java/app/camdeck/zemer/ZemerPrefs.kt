package app.camdeck.zemer

import app.camdeck.data.Prefs
import app.camdeck.util.EventLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * An approved artist. [id] is the artist's id inside Zemer, or "name:<lower-case name>" for an artist approved by name from a
 * search (Zemer's search answers with songs, not with artist ids); [thumb] is its picture address, kept so the list can show it.
 */
data class ZemerArtist(val id: String, val name: String, val thumb: String = "") {
    /** True for an artist approved by name: it has no Zemer id, its songs are found by searching for the name. */
    val byName: Boolean get() = id.startsWith(NAME_PREFIX)

    companion object {
        const val NAME_PREFIX = "name:"

        fun byName(name: String, thumb: String = ""): ZemerArtist {
            val clean = name.trim()
            return ZemerArtist(NAME_PREFIX + ZemerRules.normalize(clean), clean, thumb)
        }
    }
}

data class ZemerConfig(
    val enabled: Boolean = false,
    val pinSalt: String = "",
    val pinHash: String = "",
    val pinLength: Int = 0,
    val approved: List<ZemerArtist> = emptyList(),
    /** Minutes without a touch after which the PIN-unlocked view locks again. */
    val relockMinutes: Int = 10,
    /** Also pause unapproved artists when playback was started in the Zemer app itself. */
    val guardAll: Boolean = false,
) {
    val hasPin: Boolean get() = pinHash.isNotBlank() && pinSalt.isNotBlank() && pinLength in 4..8
    val approvedNames: Set<String> get() = approved.map { ZemerRules.normalize(it.name) }.filter { it.isNotEmpty() }.toSet()

    /** Is an artist of this name approved (however it was approved)? */
    fun approves(name: String): Boolean = ZemerRules.normalize(name).let { it.isNotEmpty() && it in approvedNames }

    /**
     * [a] added to the list, once. Every entry already there for this artist (same id or same name) is replaced by a single one, so
     * an old list holding the artist twice (once by id, once by name) is cleaned up rather than keeping a copy. An entry with a real
     * Zemer id is kept over one that only has a name; between two of the same kind, the one already in the list stays.
     */
    fun withApproved(a: ZemerArtist): ZemerConfig {
        val key = ZemerRules.normalize(a.name)
        val same = approved.filter { it.id == a.id || ZemerRules.normalize(it.name) == key }
        val keep = same.firstOrNull { !it.byName } ?: if (same.isEmpty() || !a.byName) a else same.first()
        val list = approved.filter { x -> same.none { it === x } } + keep
        return copy(approved = list.sortedBy { ZemerRules.normalize(it.name) })
    }

    fun withoutId(id: String): ZemerConfig = copy(approved = approved.filter { it.id != id })

    /** Removes every entry of this name, whether it was approved with a Zemer id or by name. */
    fun withoutName(name: String): ZemerConfig {
        val key = ZemerRules.normalize(name)
        return copy(approved = approved.filter { ZemerRules.normalize(it.name) != key })
    }

    fun toJson(): JSONObject = JSONObject()
        .put("on", enabled).put("salt", pinSalt).put("hash", pinHash).put("plen", pinLength)
        .put("ok", JSONArray().also { a -> approved.forEach { a.put(JSONObject().put("i", it.id).put("n", it.name).put("t", it.thumb)) } })
        .put("relock", relockMinutes).put("guard", guardAll)

    companion object {
        fun fromJson(o: JSONObject): ZemerConfig {
            val a = o.optJSONArray("ok") ?: JSONArray()
            val list = (0 until a.length()).mapNotNull { i ->
                a.optJSONObject(i)?.let { x ->
                    val id = x.optString("i")
                    val name = x.optString("n")
                    if (id.isBlank() || name.isBlank()) null else ZemerArtist(id, name, x.optString("t"))
                }
            }.distinctBy { it.id }
            return ZemerConfig(
                enabled = o.optBoolean("on"), pinSalt = o.optString("salt"), pinHash = o.optString("hash"),
                pinLength = o.optInt("plen").coerceIn(0, 12), approved = list,
                relockMinutes = o.optInt("relock", 10).coerceIn(1, 60), guardAll = o.optBoolean("guard"),
            )
        }
    }
}

/**
 * Saved in the same private cache file as the other music settings. This is the Zemer PIN and list, separate from the Settings PIN.
 * Only a salted hash of the PIN is stored.
 *
 * A change always takes effect at once. If writing it to storage fails (storage full, a file error), that is logged and the change
 * still applies until the app restarts; before, the error came straight out of the button that made the change and closed the app.
 *
 * A change made before the saved settings could be read (storage not ready yet) is refused and logged. Before, it was applied to the
 * defaults and saved, which wiped the saved PIN and approved list, and so the Zemer lock.
 *
 * A saved copy that can't be read at all is copied aside first ("zemer_cfg_corrupt", kept, never replaced by a later failure) and the
 * event log says so. Before, the defaults were used and the next change saved them over it, so the PIN and approved list were lost
 * with no copy left.
 */
object ZemerPrefs {
    private const val KEY = "zemer_cfg"
    private const val CORRUPT = "zemer_cfg_corrupt"

    private val _config = MutableStateFlow(ZemerConfig())
    val config: StateFlow<ZemerConfig> = _config
    @Volatile private var loaded = false

    fun load() {
        if (loaded || !Prefs.ready) return
        synchronized(this) {
            if (loaded) return
            loaded = true
            val raw = try { Prefs.getCache(KEY) } catch (_: Exception) { null }
            _config.value = if (raw == null) {
                ZemerConfig()
            } else {
                try {
                    ZemerConfig.fromJson(JSONObject(raw))
                } catch (_: Exception) {
                    keepCorrupt(raw)
                    ZemerConfig()
                }
            }
        }
    }

    private fun keepCorrupt(raw: String) {
        try {
            if (Prefs.getCache(CORRUPT) == null) Prefs.putCache(CORRUPT, raw)
            EventLog.log("Zemer", "The saved Zemer settings couldn't be read. The original is kept as $CORRUPT; set the Zemer PIN and approved artists again.")
        } catch (_: Exception) {
        }
    }

    fun current(): ZemerConfig {
        load()
        return _config.value
    }

    /** Applies and saves [f]. False when the saved settings haven't been read yet: then nothing is changed. */
    fun update(f: (ZemerConfig) -> ZemerConfig): Boolean {
        load()
        if (!loaded) {
            EventLog.log("Zemer", "A Zemer setting was changed before the saved settings were read; ignored so the PIN and list aren't replaced")
            return false
        }
        synchronized(this) {
            val next = f(_config.value)
            try {
                Prefs.putCache(KEY, next.toJson().toString())
            } catch (e: Exception) {
                EventLog.log("Zemer", "Couldn't save the Zemer settings: ${e.javaClass.simpleName}")
            }
            _config.value = next
        }
        return true
    }

    /** False when [pin] isn't 4 to 8 digits, or when the settings couldn't be changed yet. */
    fun setPin(pin: String): Boolean {
        if (!PinHash.validPin(pin)) return false
        val salt = PinHash.newSalt()
        val hash = PinHash.hash(pin, salt)
        return update { it.copy(pinSalt = salt, pinHash = hash, pinLength = pin.length) }
    }

    fun clearPin() {
        update { it.copy(pinSalt = "", pinHash = "", pinLength = 0) }
    }

    fun checkPin(pin: String): Boolean {
        val c = current()
        return c.hasPin && PinHash.verify(pin, c.pinSalt, c.pinHash)
    }

    fun approve(a: ZemerArtist) {
        update { it.withApproved(a) }
    }

    fun unapprove(id: String) {
        update { it.withoutId(id) }
    }

    fun unapproveName(name: String) {
        update { it.withoutName(name) }
    }
}
