package app.camdeck.lights

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.LocalDateTime
import java.util.Date
import java.util.Locale

/**
 * Everything the Smart rules lighting (TESTING PHASE) keeps on the tablet, in its own file, apart from the Shabbos-lighting plan
 * in [LightStore]. There is no password here (the legacy switches need none).
 */
object SmartLightStore {
    private const val FILE = "camdeck_smart_lights"
    private const val LOG_LINES = 300
    @Volatile private var sp: SharedPreferences? = null
    private val _config = MutableStateFlow(SmartLightConfig())
    val config: StateFlow<SmartLightConfig> = _config
    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log

    @Synchronized
    fun init(context: Context) {
        if (sp != null) return
        val p = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        sp = p
        val raw = p.getString("config", null)
        var note = ""
        _config.value = try {
            val parsed = SmartLightJson.parse(JSONObject(raw ?: "{}"))
            if (parsed.dropped > 0) {
                p.edit().putString("config_damaged", raw).apply()
                note = "${parsed.dropped} saved rule(s) couldn't be read and were left out (a copy was kept)."
            }
            parsed.config
        } catch (_: Exception) {
            // Keep the unreadable copy: the next change would otherwise overwrite the only record of the rules.
            if (raw != null) p.edit().putString("config_damaged", raw).apply()
            note = "The saved Smart rules couldn't be read, so they start empty (a copy was kept)."
            SmartLightConfig()
        }
        _log.value = try {
            val a = JSONArray(p.getString("log", null) ?: "[]")
            (0 until a.length()).map { a.optString(it) }
        } catch (_: Exception) {
            emptyList()
        }
        if (note.isNotEmpty()) appendLog(note)
    }

    @Synchronized
    fun update(f: (SmartLightConfig) -> SmartLightConfig) {
        val n = f(_config.value)
        _config.value = n
        sp?.edit()?.putString("config", SmartLightJson.toJson(n).toString())?.apply()
    }

    /** The last moment the runner handled; orders after it (and not too late) are still carried out. */
    fun lastDone(): LocalDateTime? = sp?.getString("last_done", null)?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }

    fun setLastDone(t: LocalDateTime) {
        sp?.edit()?.putString("last_done", t.toString())?.apply()
    }

    @Synchronized
    fun appendLog(line: String) {
        val stamp = SimpleDateFormat("EEE MMM d HH:mm", Locale.US).format(Date())
        val next = (_log.value + "$stamp  $line").takeLast(LOG_LINES)
        _log.value = next
        val a = JSONArray()
        next.forEach { a.put(it) }
        sp?.edit()?.putString("log", a.toString())?.apply()
    }
}
