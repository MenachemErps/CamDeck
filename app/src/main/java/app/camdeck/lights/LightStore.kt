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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * One Kasa switch CamDeck manages. [id] is its MAC address, which doesn't change when its IP does. [legacy]: it answers on the local
 * port 9999 (added from the rules screen, or found to answer there), so rules mode uses it; otherwise it belongs to the older
 * Kasa-account plan.
 */
data class LightDevice(val id: String, val ip: String, val name: String, val model: String, val legacy: Boolean = false)

/** Which plan a holy day uses. A day that is both Shabbos and Yom Tov uses the Yom Tov plan. */
enum class Occasion(val label: String) {
    SHABBOS("Shabbos"),
    YT1("Yom Tov \u00b7 1st day"),
    YT2("Yom Tov \u00b7 2nd day"),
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

/** Whether the saved Kasa password can be used. [UNREADABLE]: saved, but this tablet can't decrypt it any more. */
enum class PasswordState { NONE, OK, UNREADABLE }

/**
 * Everything the Shabbos-lighting feature keeps on the tablet, in its own file so it can't disturb
 * the rest of the settings. The file is kept out of Android backups (see res/xml/backup_rules.xml),
 * so the password never leaves the tablet.
 *
 * The Kasa password is encrypted with a key that only this app on this tablet can use (Android
 * Keystore). The "owned" lists remember which schedule rules on each switch CamDeck wrote, so it
 * never touches the ones made in the Kasa app.
 *
 * The light rules ([rules], Smart-Action style) are used when [rulesMode] is on (the default): they run on the legacy (port 9999)
 * switches ([LightDevice.legacy]) through [RuleSync]. The older step plan ([LightConfig.steps]) is used only when it is off.
 */
object LightStore {
    private const val FILE = "camdeck_lights"
    private const val LOG_LINES = 300
    // Read from the sync thread and the screen; set once in init().
    @Volatile private var sp: SharedPreferences? = null
    private val _config = MutableStateFlow(LightConfig())
    val config: StateFlow<LightConfig> = _config
    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log
    private val _rules = MutableStateFlow<List<SmartRule>>(emptyList())
    val rules: StateFlow<List<SmartRule>> = _rules
    private val _rulesMode = MutableStateFlow(true)
    val rulesMode: StateFlow<Boolean> = _rulesMode

    @Synchronized
    fun init(context: Context) {
        if (sp != null) return
        val p = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        sp = p
        val raw = p.getString("config", null)
        var damaged = false
        _config.value = try {
            parse(JSONObject(raw ?: "{}"))
        } catch (_: Exception) {
            // Keep the unreadable copy: the next change here would otherwise overwrite the only
            // record of the switches and the plan.
            damaged = true
            if (raw != null) p.edit().putString("config_damaged", raw).apply()
            LightConfig()
        }
        _log.value = try {
            val a = JSONArray(p.getString("log", null) ?: "[]")
            (0 until a.length()).map { a.optString(it) }
        } catch (_: Exception) {
            emptyList()
        }
        if (damaged) {
            appendLog(
                "The saved lighting settings couldn't be read, so they start empty (a copy was kept). " +
                    "Rules CamDeck already wrote stay on the switches; add the switches again to manage them."
            )
        }
        _rulesMode.value = p.getBoolean("rules_mode", true)
        val rawRules = p.getString("smart_rules", null)
        val loaded = SmartRuleJson.decode(rawRules)
        _rules.value = loaded.rules
        if (loaded.skipped != 0 && rawRules != null) {
            p.edit().putString("smart_rules_damaged", rawRules).apply()
            appendLog(
                if (loaded.skipped < 0) "The saved light rules couldn't be read, so they start empty (a copy was kept)."
                else "${loaded.skipped} saved light rule(s) couldn't be read and were left out (a copy was kept)."
            )
        }
    }

    @Synchronized
    fun update(f: (LightConfig) -> LightConfig) {
        val n = f(_config.value)
        _config.value = n
        sp?.edit()?.putString("config", toJson(n).toString())?.apply()
    }

    // ------------------------------------------------------------------ light rules

    @Synchronized
    fun updateRules(f: (List<SmartRule>) -> List<SmartRule>) {
        val n = f(_rules.value)
        _rules.value = n
        sp?.edit()?.putString("smart_rules", SmartRuleJson.encode(n).toString())?.apply()
    }

    fun setRulesMode(v: Boolean) {
        _rulesMode.value = v
        sp?.edit()?.putBoolean("rules_mode", v)?.apply()
    }

    // ------------------------------------------------------------------ password

    fun passwordState(): PasswordState {
        val raw = sp?.getString("pw", null) ?: return PasswordState.NONE
        return if (SecretBox.open(raw) != null) PasswordState.OK else PasswordState.UNREADABLE
    }

    fun password(): String = sp?.getString("pw", null)?.let { SecretBox.open(it) } ?: ""
    fun hasPassword(): Boolean = passwordState() == PasswordState.OK

    /** False when the password couldn't be encrypted or written (the tablet's key store failed); nothing changes then. */
    fun setPassword(p: String): Boolean = try {
        val sealed = SecretBox.seal(p)
        sp?.edit()?.putString("pw", sealed)?.commit() == true
    } catch (_: Exception) {
        false
    }

    // ------------------------------------------------------------------ where to search

    /** The network the switch search looks at ("192.168.20"), or "" for the network this tablet is on. */
    fun scanSubnet(): String = sp?.getString("scan_subnet", null)?.let { LightSubnet.parse(it) } ?: ""

    /** [prefix] from [LightSubnet.parse], or "" to go back to the tablet's own network. */
    fun setScanSubnet(prefix: String) {
        sp?.edit()?.putString("scan_subnet", prefix)?.apply()
    }

    // ------------------------------------------------------------------ rules on the switches

    fun owned(deviceId: String): Set<String> = sp?.getStringSet("owned_$deviceId", null)?.toSet() ?: emptySet()
    fun setOwned(deviceId: String, ids: Set<String>) {
        sp?.edit()?.putStringSet("owned_$deviceId", HashSet(ids))?.commit()
    }

    fun testIds(deviceId: String): Set<String> = sp?.getStringSet("test_$deviceId", null)?.toSet() ?: emptySet()
    fun setTestIds(deviceId: String, ids: Set<String>) {
        sp?.edit()?.putStringSet("test_$deviceId", HashSet(ids))?.commit()
    }

    /** Test rules are left alone until this time (the test is still running), then removed. */
    fun testUntil(deviceId: String): Long = sp?.getLong("test_until_$deviceId", 0L) ?: 0L
    fun setTestUntil(deviceId: String, at: Long) {
        sp?.edit()?.putLong("test_until_$deviceId", at)?.commit()
    }

    fun anyTestRules(): Boolean = _config.value.devices.any { testIds(it.id).isNotEmpty() }

    /** True once a switch has refused a brightness inside a schedule rule: its rules are on/off only. */
    fun noBrightness(deviceId: String): Boolean = sp?.getBoolean("nobri_$deviceId", false) ?: false
    fun setNoBrightness(deviceId: String, v: Boolean) {
        sp?.edit()?.putBoolean("nobri_$deviceId", v)?.apply()
    }

    // ------------------------------------------------------------------ results

    /** The last attempt of any kind (including "resting over Shabbos"). */
    fun saveLast(text: String, ok: Boolean, at: Long) {
        sp?.edit()?.putString("last_text", text)?.putBoolean("last_ok", ok)?.putLong("last_at", at)?.apply()
    }
    fun lastText(): String = sp?.getString("last_text", null) ?: ""
    fun lastOk(): Boolean = sp?.getBoolean("last_ok", false) ?: false
    fun lastAt(): Long = sp?.getLong("last_at", 0L) ?: 0L

    /** The last time every switch was actually read back and compared with the plan. */
    fun saveReal(text: String, ok: Boolean, at: Long) {
        sp?.edit()?.putString("real_text", text)?.putBoolean("real_ok", ok)?.putLong("real_at", at)?.apply()
    }
    fun realText(): String = sp?.getString("real_text", null) ?: ""
    fun realOk(): Boolean = sp?.getBoolean("real_ok", false) ?: false
    fun realAt(): Long = sp?.getLong("real_at", 0L) ?: 0L

    /** A short history of what was written and checked, kept apart from the app's busy event log. */
    @Synchronized
    fun appendLog(line: String) {
        val stamp = SimpleDateFormat("EEE MMM d HH:mm", Locale.US).format(Date())
        val next = (_log.value + "$stamp  $line").takeLast(LOG_LINES)
        _log.value = next
        val a = JSONArray()
        next.forEach { a.put(it) }
        sp?.edit()?.putString("log", a.toString())?.apply()
    }

    // ------------------------------------------------------------------ JSON

    private fun toJson(c: LightConfig): JSONObject {
        val devices = JSONArray()
        c.devices.forEach { d ->
            devices.put(JSONObject().put("id", d.id).put("ip", d.ip).put("name", d.name).put("model", d.model).put("legacy", d.legacy))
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
                devices += LightDevice(
                    d.optString("id"), d.optString("ip"), d.optString("name"), d.optString("model"), d.optBoolean("legacy", false),
                )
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

    /** The password, or null when it can't be decrypted on this tablet. */
    fun open(s: String): String? = try {
        val b = Base64.decode(s, Base64.DEFAULT)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12))
        String(c.doFinal(b, 12, b.size - 12), Charsets.UTF_8)
    } catch (_: Exception) {
        null
    }
}
