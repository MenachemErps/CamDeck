package app.camdeck.zemer

import app.camdeck.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** An approved artist. [id] is the artist's id inside Zemer; [thumb] is its picture address, kept so the list can show it. */
data class ZemerArtist(val id: String, val name: String, val thumb: String = "")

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
 */
object ZemerPrefs {
    private const val KEY = "zemer_cfg"

    private val _config = MutableStateFlow(ZemerConfig())
    val config: StateFlow<ZemerConfig> = _config
    @Volatile private var loaded = false

    fun load() {
        if (loaded || !Prefs.ready) return
        synchronized(this) {
            if (loaded) return
            loaded = true
            _config.value = try { Prefs.getCache(KEY)?.let { ZemerConfig.fromJson(JSONObject(it)) } ?: ZemerConfig() } catch (_: Exception) { ZemerConfig() }
        }
    }

    fun current(): ZemerConfig {
        load()
        return _config.value
    }

    fun update(f: (ZemerConfig) -> ZemerConfig) {
        load()
        synchronized(this) {
            val next = f(_config.value)
            Prefs.putCache(KEY, next.toJson().toString())
            _config.value = next
        }
    }

    /** False when [pin] isn't 4 to 8 digits. */
    fun setPin(pin: String): Boolean {
        if (!PinHash.validPin(pin)) return false
        val salt = PinHash.newSalt()
        val hash = PinHash.hash(pin, salt)
        update { it.copy(pinSalt = salt, pinHash = hash, pinLength = pin.length) }
        return true
    }

    fun clearPin() = update { it.copy(pinSalt = "", pinHash = "", pinLength = 0) }

    fun checkPin(pin: String): Boolean {
        val c = current()
        return c.hasPin && PinHash.verify(pin, c.pinSalt, c.pinHash)
    }

    fun approve(a: ZemerArtist) = update { c ->
        val key = ZemerRules.normalize(a.name)
        c.copy(approved = (c.approved.filter { it.id != a.id && ZemerRules.normalize(it.name) != key } + a).sortedBy { ZemerRules.normalize(it.name) })
    }

    fun unapprove(id: String) = update { c -> c.copy(approved = c.approved.filter { it.id != id }) }
}
