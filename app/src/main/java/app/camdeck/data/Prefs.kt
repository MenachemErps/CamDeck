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

    fun init(context: Context) {
        sp = context.getSharedPreferences("camdeck", Context.MODE_PRIVATE)
        _settings.value = load()
    }

    private fun load(): AppSettings {
        val raw = sp.getString("settings", null) ?: return migrate(AppSettings())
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

    private fun migrate(a: AppSettings): AppSettings {
        if (a.zFields.none { it.key in LEGACY_ZKEYS }) return a
        val fields = a.zFields.map { f -> LEGACY_ZKEYS[f.key]?.let { f.copy(key = it) } ?: f }.distinctBy { it.key }
        return a.copy(zFields = fields)
    }

    fun getCache(key: String): String? = if (::sp.isInitialized) sp.getString("cache_$key", null) else null

    fun putCache(key: String, value: String) {
        if (::sp.isInitialized) sp.edit().putString("cache_$key", value).apply()
    }
}
