package app.camdeck.data

import android.content.Context
import android.content.SharedPreferences
import app.camdeck.AppState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/** Settings storage. Everything is one JSON document so it can be exported and imported. */
object Prefs {
    private lateinit var sp: SharedPreferences
    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings
    val current: AppSettings get() = _settings.value

    /** True once [init] has run and saved settings can be read. */
    val ready: Boolean get() = ::sp.isInitialized

    /** The repository updates came from before the project moved. */
    private const val OLD_UPDATE_REPO = "MenachemTC/camdeck-android"
    const val UPDATE_REPO = "MenachemErps/CamDeck"

    fun init(context: Context) {
        sp = context.getSharedPreferences("camdeck", Context.MODE_PRIVATE)
        val raw = sp.getString("settings", null)
        val loaded = load(raw)
        _settings.value = loaded
        // Save straight away when something was migrated, so the old values are gone for good.
        if (raw != null) {
            val json = loaded.toJson().toString()
            if (json != raw) sp.edit().putString("settings", json).apply()
        }
    }

    private fun load(raw: String?): AppSettings {
        if (raw == null) return migrate(AppSettings())
        return try { migrate(AppSettings.fromJson(JSONObject(raw))) } catch (_: Exception) { migrate(AppSettings()) }
    }

    /** Changes settings. Also counts as activity, so an idle timer doesn't close a screen mid-edit. */
    @Synchronized
    fun update(transform: (AppSettings) -> AppSettings) {
        val next = migrate(transform(_settings.value))
        _settings.value = next
        AppState.touch()
        sp.edit().putString("settings", next.toJson().toString()).apply()
    }

    /**
     * Older versions had separate "this week" zmanim ("nextCandles", "nextHavdalah") next to the
     * Friday/Saturday-only ones. They are one zman each now ("candles", "shabbosEnds"), shown all
     * week, so old choices are renamed and duplicates dropped (the first placement wins).
     */
    private val LEGACY_ZKEYS = mapOf("nextCandles" to "candles", "nextHavdalah" to "shabbosEnds")

    /**
     * Applied on load, on every change, and to restored backups and imported settings:
     *  - the update source still pointing at the old repository is moved to the new one (a saved
     *    setting otherwise outlives the new default forever);
     *  - the old zmanim keys are renamed.
     */
    private fun migrate(a: AppSettings): AppSettings {
        var r = a
        if (r.updateRepo.trim().trim('/').equals(OLD_UPDATE_REPO, ignoreCase = true)) {
            r = r.copy(updateRepo = UPDATE_REPO)
        }
        if (r.zFields.any { it.key in LEGACY_ZKEYS }) {
            val fields = r.zFields.map { f -> LEGACY_ZKEYS[f.key]?.let { f.copy(key = it) } ?: f }.distinctBy { it.key }
            r = r.copy(zFields = fields)
        }
        return r
    }

    fun getCache(key: String): String? = if (::sp.isInitialized) sp.getString("cache_$key", null) else null

    fun putCache(key: String, value: String) {
        if (::sp.isInitialized) sp.edit().putString("cache_$key", value).apply()
    }

    fun removeCache(key: String) {
        if (::sp.isInitialized) sp.edit().remove("cache_$key").apply()
    }
}
