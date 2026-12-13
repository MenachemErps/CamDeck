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
 * Old cache entries are moved out of the settings file once, the first time this version runs (see [moveOldCache]).
 *
 * The keys and camera passwords in the settings document are saved locked with the Android Keystore (see [Secrets] and
 * docs/secrets.md): locked on the way out ([encode]), unlocked on the way in ([load]). In memory they are plain, as before,
 * so nothing else in the app changed. A plain key saved by an older version is locked the first time this version starts.
 * A key that can't be unlocked (the key store isn't ready yet right after a boot, or its key is gone after a reinstall) comes
 * back blank in memory, but its locked text is held and written back unchanged on every save, so a start-up hiccup never
 * destroys a key and the next start opens it; the original text is also kept once as "settings_locked" and Settings says so.
 *
 * If the saved settings can't be read, they are never overwritten with the defaults on start:
 * the unreadable text is kept as "settings_corrupt", the event log says so, and [loadFailed] is
 * set so the screen can show it. The stored settings are only replaced once a setting is changed.
 * While [loadFailed] is set, automatic backups are paused (see AutoBackup), so the good backups from before aren't
 * replaced with backups of the defaults. Restoring a backup clears it ([clearLoadFailed]).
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

    /** How many saved keys couldn't be unlocked while the settings were read at start. */
    private var lockedOnLoad = 0

    @Volatile private var warnedPlain = false

    fun init(context: Context) {
        val main = context.getSharedPreferences("camdeck", Context.MODE_PRIVATE)
        cache = context.getSharedPreferences("camdeck_cache", Context.MODE_PRIVATE)
        music = context.getSharedPreferences("camdeck_music", Context.MODE_PRIVATE)
        moveOldCache(main)
        val raw = main.getString("settings", null)
        val loaded = load(raw)
        if (lockedOnLoad > 0) keepLocked(main, raw)
        if (loaded == null) {
            // Unreadable: keep the original text, use defaults for now, and don't overwrite it.
            loadFailed = true
            main.edit().putString("settings_corrupt", raw).putLong("settings_corrupt_at", System.currentTimeMillis()).apply()
            log("Saved settings couldn't be read; using defaults. The original is kept as settings_corrupt. Automatic backups are paused until a backup is restored.")
            _settings.value = migrate(AppSettings())
        } else {
            _settings.value = loaded
            // Save straight away when something was migrated or a plain key needs locking, so the old text is gone for good.
            // Keys that couldn't be unlocked are written back as they were, so this never changes them.
            if (raw != null) {
                val json = encode(loaded)
                if (json != raw) main.edit().putString("settings", json).apply()
            }
        }
        sp = main   // last: [ready] only turns true once every store is set up
    }

    /** Keys that couldn't be unlocked: keep the original text once as a last-resort copy and say so. */
    private fun keepLocked(main: SharedPreferences, raw: String?) {
        try {
            if (raw != null && !main.contains("settings_locked")) main.edit().putString("settings_locked", raw).apply()
        } catch (_: Exception) {
        }
        log("$lockedOnLoad saved key(s) couldn't be unlocked right now. They are kept as they are; a restart tries again. After a reinstall, restore your key backup in Settings \u2192 Backup.")
    }

    /** A backup was restored: the settings in use are the user's again, not the defaults. */
    fun clearLoadFailed() {
        if (!loadFailed) return
        loadFailed = false
        log("Settings restored from a backup; automatic backups resume.")
    }

    /** The event log may not be set up yet this early in start-up; a log line is never worth a failed start. */
    private fun log(text: String) {
        try {
            EventLog.log("Settings", text)
        } catch (_: Throwable) {
        }
    }

    /**
     * One time: cache entries from older versions move from the settings file to their own files.
     *
     * An entry is removed from the settings file only once its copy is committed in the new file, so a failed write never loses
     * it; whatever is left is moved at the next start. Only entries the new file doesn't have yet are copied: one that is already
     * there was moved by an earlier, interrupted run and may have been updated since, so it is kept. Before, the old entries were
     * removed whether or not the copies had been written. Any failure here is logged and never stops the app from starting.
     */
    private fun moveOldCache(main: SharedPreferences) {
        try {
            val old = main.all.filter { it.key.startsWith("cache_") && it.value is String }
            if (old.isEmpty()) return
            val (toMusic, toCache) = old.entries.partition { it.key.removePrefix("cache_") in OWN_FILE }
            val moved = copyMissing(music, toMusic) + copyMissing(cache, toCache)
            if (moved.isNotEmpty()) {
                val r = main.edit()
                moved.forEach { r.remove(it) }
                r.apply()
            }
            if (moved.size < old.size) {
                log("Moved " + moved.size + " of " + old.size + " old cache entries; the rest will be moved at the next start.")
            }
        } catch (e: Exception) {
            log("Couldn't move the old cache entries (" + e.javaClass.simpleName + "); they stay where they are for now.")
        }
    }

    /** Copies the entries [dest] doesn't have yet and returns the keys that are now safely in [dest]. */
    private fun copyMissing(dest: SharedPreferences, entries: List<Map.Entry<String, Any?>>): List<String> {
        if (entries.isEmpty()) return emptyList()
        val (present, missing) = entries.partition { dest.contains(it.key) }
        val done = present.map { it.key }
        if (missing.isEmpty()) return done
        val e = dest.edit()
        missing.forEach { e.putString(it.key, it.value as String) }
        return if (e.commit()) done + missing.map { it.key } else done
    }

    /** The saved settings, defaults when nothing is saved, or null when they can't be read. Keys are unlocked here. */
    private fun load(raw: String?): AppSettings? {
        if (raw == null) return migrate(AppSettings())
        return try {
            val o = JSONObject(raw)
            lockedOnLoad = Secrets.fields.openSettings(o)
            migrate(AppSettings.fromJson(o))
        } catch (_: Exception) {
            null
        }
    }

    /** The text to save: the settings document with its keys locked. Held keys that couldn't be unlocked are put back as they were. */
    private fun encode(s: AppSettings): String {
        val o = s.toJson()
        val f = Secrets.fields
        f.sealSettings(o)
        if (!warnedPlain && f.hasPlain(o)) {
            warnedPlain = true
            log("Couldn't lock the saved keys with the tablet's key store; they were saved without it.")
        }
        return o.toString()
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
        sp.edit().putString("settings", encode(next)).apply()
    }

    /** Saves the settings again as they are (used after the held keys were forgotten, so their locked text leaves the file). */
    @Synchronized
    fun resave() {
        if (!ready) return
        sp.edit().putString("settings", encode(_settings.value)).apply()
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
