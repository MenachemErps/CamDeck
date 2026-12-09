package app.camdeck.lights

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** One Kasa switch CamDeck manages. [id] is its MAC address, which doesn't change when its IP does. */
data class LightDevice(val id: String, val ip: String, val name: String, val model: String)

/** Which plan a holy day uses. A day that is both Shabbos and Yom Tov uses the Yom Tov plan. */
enum class Occasion(val label: String) {
    SHABBOS("Shabbos"),
    YT1("Yom Tov · 1st day"),
    YT2("Yom Tov · 2nd day"),
}

/** [EVE] = the night before (Friday night / Erev Yom Tov night). [DAY] = the day itself. */
enum class Part { EVE, DAY }

/** What a step's time is measured from. [CLOCK] = a plain time; the others = minutes before / after a zman. */
enum class Anchor(val label: String) {
    CLOCK("Set time"),
    CANDLES("Candle lighting"),
    SUNSET("Shkiah"),
    TZEIS("Tzeis"),
    SUNRISE("Sunrise"),
}

/** What one switch does at a step: off, or on at [brightness] percent. */
data class LightAction(val deviceId: String, val on: Boolean, val brightness: Int = 100)

/**
 * One moment in the plan. [minutes] is the minute of the day for [Anchor.CLOCK], otherwise the
 * offset in minutes from the zman (negative = before).
 */
data class LightStep(
    val id: String,
    val name: String,
    val occasion: Occasion,
    val part: Part,
    val anchor: Anchor,
    val minutes: Int,
    val actions: List<LightAction>,
)

data class LightConfig(
    val enabled: Boolean = false,
    val email: String = "",
    val devices: List<LightDevice> = emptyList(),
    val steps: List<LightStep> = emptyList(),
)

/**
 * Everything the Shabbos-lighting feature keeps on the tablet, in its own file so it can't disturb
 * the rest of the settings. The Kasa password is encrypted with a key that only this app on this
 * tablet can use (Android Keystore). [owned] remembers which schedule rules on each switch CamDeck
 * wrote, so it never touches the ones made in the Kasa app.
 */
object LightStore {
    private const val FILE = "camdeck_lights"
    private var sp: SharedPreferences? = null
    private val _config = MutableStateFlow(LightConfig())
    val config: StateFlow<LightConfig> = _config

    @Synchronized
    fun init(context: Context) {
        if (sp != null) return
        val p = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        sp = p
        _config.value = try {
            parse(JSONObject(p.getString("config", null) ?: "{}"))
        } catch (_: Exception) {
            LightConfig()
        }
    }

    @Synchronized
    fun update(f: (LightConfig) -> LightConfig) {
        val n = f(_config.value)
        _config.value = n
        sp?.edit()?.putString("config", toJson(n).toString())?.apply()
    }

    fun password(): String = sp?.getString("pw", null)?.let { SecretBox.open(it) } ?: ""
    fun hasPassword(): Boolean = password().isNotEmpty()
    fun setPassword(p: String) {
        sp?.edit()?.putString("pw", SecretBox.seal(p))?.apply()
    }

    fun owned(deviceId: String): Set<String> = sp?.getStringSet("owned_$deviceId", null)?.toSet() ?: emptySet()
    fun setOwned(deviceId: String, ids: Set<String>) {
        sp?.edit()?.putStringSet("owned_$deviceId", HashSet(ids))?.commit()
    }

    fun testIds(deviceId: String): Set<String> = sp?.getStringSet("test_$deviceId", null)?.toSet() ?: emptySet()
    fun setTestIds(deviceId: String, ids: Set<String>) {
        sp?.edit()?.putStringSet("test_$deviceId", HashSet(ids))?.commit()
    }

    fun saveLast(text: String, ok: Boolean, at: Long) {
        sp?.edit()?.putString("last_text", text)?.putBoolean("last_ok", ok)?.putLong("last_at", at)?.apply()
    }
    fun lastText(): String = sp?.getString("last_text", null) ?: ""
    fun lastOk(): Boolean = sp?.getBoolean("last_ok", false) ?: false
    fun lastAt(): Long = sp?.getLong("last_at", 0L) ?: 0L

    // ------------------------------------------------------------------ JSON

    private fun toJson(c: LightConfig): JSONObject {
        val devices = JSONArray()
        c.devices.forEach { d ->
            devices.put(JSONObject().put("id", d.id).put("ip", d.ip).put("name", d.name).put("model", d.model))
        }
        val steps = JSONArray()
        c.steps.forEach { s ->
            val actions = JSONArray()
            s.actions.forEach { a -> actions.put(JSONObject().put("d", a.deviceId).put("on", a.on).put("b", a.brightness)) }
            steps.put(
                JSONObject().put("id", s.id).put("name", s.name).put("occ", s.occasion.name).put("part", s.part.name)
                    .put("anchor", s.anchor.name).put("min", s.minutes).put("actions", actions)
            )
        }
        return JSONObject().put("enabled", c.enabled).put("email", c.email).put("devices", devices).put("steps", steps)
    }

    private fun parse(o: JSONObject): LightConfig {
        val devices = ArrayList<LightDevice>()
        o.optJSONArray("devices")?.let { a ->
            for (i in 0 until a.length()) {
                val d = a.optJSONObject(i) ?: continue
                devices += LightDevice(d.optString("id"), d.optString("ip"), d.optString("name"), d.optString("model"))
            }
        }
        val steps = ArrayList<LightStep>()
        o.optJSONArray("steps")?.let { a ->
            for (i in 0 until a.length()) {
                val s = a.optJSONObject(i) ?: continue
                val actions = ArrayList<LightAction>()
                s.optJSONArray("actions")?.let { aa ->
                    for (j in 0 until aa.length()) {
                        val x = aa.optJSONObject(j) ?: continue
                        actions += LightAction(x.optString("d"), x.optBoolean("on"), x.optInt("b", 100))
                    }
                }
                steps += LightStep(
                    id = s.optString("id"),
                    name = s.optString("name"),
                    occasion = runCatching { Occasion.valueOf(s.optString("occ")) }.getOrDefault(Occasion.SHABBOS),
                    part = runCatching { Part.valueOf(s.optString("part")) }.getOrDefault(Part.EVE),
                    anchor = runCatching { Anchor.valueOf(s.optString("anchor")) }.getOrDefault(Anchor.CLOCK),
                    minutes = s.optInt("min"),
                    actions = actions,
                )
            }
        }
        return LightConfig(o.optBoolean("enabled", false), o.optString("email"), devices, steps)
    }
}

/** Encrypts the Kasa password with a key kept in the Android Keystore (it can't be copied off the tablet). */
private object SecretBox {
    private const val ALIAS = "camdeck_lights_key"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return g.generateKey()
    }

    fun seal(s: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val ct = c.doFinal(s.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(c.iv + ct, Base64.NO_WRAP)
    }

    fun open(s: String): String = try {
        val b = Base64.decode(s, Base64.DEFAULT)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12))
        String(c.doFinal(b, 12, b.size - 12), Charsets.UTF_8)
    } catch (_: Exception) {
        ""
    }
}
