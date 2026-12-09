package app.camdeck.data

import android.content.Context
import android.content.SharedPreferences
import app.camdeck.AppState
import app.camdeck.util.EventLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/**
 * Settings storage. Everything is one JSON document so it can be exported and imported.
 *
 * Three files, so a write only rewrites what changed (Android rewrites a whole preferences file on
 * every change):
 *  - "camdeck": the settings document only (small; written when you change a setting);
 *  - "camdeck_cache": downloaded data and small app state (weather, zmanim, Immich list, backup
 *    status, newer settings). Before, these lived in the settings file, so every weather refresh
 *    rewrote the settings, and every settings change rewrote all the cached data;
 *  - "camdeck_music": the music queue and position, saved while music plays.
 * Old cache entries are moved out of the settings file once, the first time this version runs.
 *
 * If the saved settings can't be read, they are never overwritten with the defaults on start:
 * the unreadable text is kept as "settings_corrupt", the event log says so, and [loadFailed] is
 * set so the screen can show it. The stored settings are only replaced once a setting is changed.
 */
object Prefs {
    private lateinit var sp: SharedPreferences
    private lateinit var cache: SharedPreferences
    private lateinit var music: SharedPreferences
    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings
    val current: AppSettings get() = _settings.value

    /** True when the saved settings couldn't be read at start and defaults are being used. */
    @Volatile var loadFailed: Boolean = false
        private set

    /** True once [init] has run and saved settings can be read. */
    val ready: Boolean get() = ::sp.isInitialized

    /** The repository updates came from before the project moved. */
    private const val OLD_UPDATE_REPO = "MenachemTC/camdeck-android"
    const val UPDATE_REPO = "MenachemErps/CamDeck"

    /** Cache keys written often enough to get a file of their own. */
    private val OWN_FILE = setOf("music_resume", "music_pos")

    fun init(context: Context) {
        val main = context.getSharedPreferences("camdeck", Context.MODE_PRIVATE)
        cache = context.getSharedPreferences("camdeck_cache", Context.MODE_PRIVATE)
        music = context.getSharedPreferences("camdeck_music", Context.MODE_PRIVATE)
        moveOldCache(main)
        val raw = main.getString("settings", null)
        val loaded = load(raw)
        if (loaded == null) {
            // Unreadable: keep the original text, use defaults for now, and don't overwrite it.
            loadFailed = true
            main.edit().putString("settings_corrupt", raw).putLong("settings_corrupt_at", System.currentTimeMillis()).apply()
            try {
                EventLog.log("Settings", "Saved settings couldn't be read; using defaults. The original is kept as settings_corrupt.")
            } catch (_: Throwable) {
            }
            _settings.value = migrate(AppSettings())
        } else {
            _settings.value = loaded
            // Save straight away when something was migrated, so the old values are gone for good.
            if (raw != null) {
                val json = loaded.toJson().toString()
                if (json != raw) main.edit().putString("settings", json).apply()
            }
        }
        sp = main   // last: [ready] only turns true once every store is set up
    }

    /** One time: cache entries from older versions move from the settings file to their own files. */
    private fun moveOldCache(main: SharedPreferences) {
        val old = try {
            main.all.filter { it.key.startsWith("cache_") && it.value is String }
        } catch (_: Exception) {
            return
        }
        if (old.isEmpty()) return
        val c = cache.edit()
        val m = music.edit()
        old.forEach { (k, v) -> (if (k.removePrefix("cache_") in OWN_FILE) m else c).putString(k, v as String) }
        c.commit()
        m.commit()
        val r = main.edit()
        old.keys.forEach { r.remove(it) }
        r.apply()
    }

    /** The saved settings, defaults when nothing is saved, or null when they can't be read. */
    private fun load(raw: String?): AppSettings? {
        if (raw == null) return migrate(AppSettings())
        return try { migrate(AppSettings.fromJson(JSONObject(raw))) } catch (_: Exception) { null }
    }

    /** Changes settings. Also counts as activity, so an idle timer doesn't close a screen mid-edit. */
    @Synchronized
    fun update(transform: (AppSettings) -> AppSettings) {
        val next = migrate(transform(_settings.value))
        if (next == _settings.value) {
            AppState.touch()
            return   // nothing changed: no rewrite of the settings file
        }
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

    private fun storeFor(key: String): SharedPreferences = if (key in OWN_FILE) music else cache

    fun getCache(key: String): String? = if (ready) storeFor(key).getString("cache_$key", null) else null

    fun putCache(key: String, value: String) {
        if (!ready) return
        val store = storeFor(key)
        // Writing the same value again would still rewrite the whole file.
        if (store.getString("cache_$key", null) == value) return
        store.edit().putString("cache_$key", value).apply()
    }

    fun removeCache(key: String) {
        if (ready) storeFor(key).edit().remove("cache_$key").apply()
    }
}
