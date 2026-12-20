package app.camdeck.spotify

import app.camdeck.data.Prefs
import app.camdeck.util.EventLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** An approved Spotify artist and the picture address used to show it. */
data class SpotifyArtist(val id: String, val name: String, val thumb: String = "")

/**
 * The Spotify switch, public client id, approved artist list and chosen tablet device.
 * The client id is public because Spotify login uses PKCE and has no client secret.
 */
data class SpotifyConfig(
    val enabled: Boolean = false,
    val clientId: String = "",
    val approved: List<SpotifyArtist> = emptyList(),
    val deviceId: String = "",
    val deviceName: String = "",
) {
    /** The approved artist ids, used for filtering without comparing names. */
    val approvedIds: Set<String> get() = approved.map { it.id }.toSet()

    /** Whether a Spotify device has been chosen by id or name. */
    val hasDevice: Boolean get() = deviceId.isNotBlank() || deviceName.isNotBlank()

    /** Adds a valid artist once and sorts the list by lowercase name; an existing entry for the id is kept. */
    fun withApproved(a: SpotifyArtist): SpotifyConfig {
        if (!SpotifyRules.isValidId(a.id)) return this
        val existing = approved.firstOrNull { it.id == a.id }
        val list = (approved.filterNot { it.id == a.id } + (existing ?: a))
            .distinctBy { it.id }
            .sortedBy { it.name.lowercase() }
        return copy(approved = list)
    }

    /** Removes every saved entry with [id]. */
    fun withoutId(id: String): SpotifyConfig = copy(approved = approved.filterNot { it.id == id })

    /** Encodes the config using compact, stable keys; the public client id is trimmed before saving. */
    fun toJson(): JSONObject = JSONObject()
        .put("on", enabled)
        .put("cid", clientId.trim())
        .put("ok", JSONArray().also { rows ->
            approved.forEach { artist ->
                rows.put(JSONObject().put("i", artist.id).put("n", artist.name).put("t", artist.thumb))
            }
        })
        .put("dev", deviceId)
        .put("devn", deviceName)

    companion object {
        /** Reads a config while discarding malformed or incomplete artist rows. */
        fun fromJson(o: JSONObject): SpotifyConfig {
            val rows = o.optJSONArray("ok") ?: JSONArray()
            val artists = (0 until rows.length()).mapNotNull { index ->
                val row = rows.optJSONObject(index) ?: return@mapNotNull null
                val id = text(row, "i")
                val name = text(row, "n")
                if (!SpotifyRules.isValidId(id) || name.isBlank()) {
                    null
                } else {
                    SpotifyArtist(id, name, text(row, "t"))
                }
            }.distinctBy { it.id }.sortedBy { it.name.lowercase() }

            return SpotifyConfig(
                enabled = o.optBoolean("on"),
                clientId = text(o, "cid").trim(),
                approved = artists,
                deviceId = text(o, "dev"),
                deviceName = text(o, "devn"),
            )
        }

        private fun text(o: JSONObject, key: String): String =
            if (o.isNull(key)) "" else o.optString(key, "")
    }
}

/**
 * Loads Spotify settings once from the cache and keeps changes live in a [StateFlow].
 * Corrupt saved data is preserved, and changes are refused until the settings store is ready.
 */
object SpotifyPrefs {
    private const val KEY = "spotify_cfg"
    private const val CORRUPT = "spotify_cfg_corrupt"
    private const val LOG_TAG = "Spotify"
    private const val LOG_FAILURE = "Spotify: login failed"

    private val _config = MutableStateFlow(SpotifyConfig())

    /** The currently loaded Spotify configuration, updated when settings change. */
    val config: StateFlow<SpotifyConfig> = _config

    @Volatile
    private var loaded = false
    private var readFailureLogged = false

    /** True once the saved settings were read successfully (or found to be absent or corrupt and kept aside). */
    val isLoaded: Boolean get() = loaded

    /**
     * Loads the saved config once when [Prefs] is ready; malformed data is kept aside before defaults are used.
     * [loaded] is set only after the saved text was read without an error. If the read throws, the defaults are shown but
     * nothing may be saved ([update] refuses) until a later call reads successfully, so a failed read can never replace the
     * real saved config (approved artists included) with defaults.
     */
    fun load() {
        if (loaded || !Prefs.ready) return
        synchronized(this) {
            if (loaded) return
            val raw = try {
                Prefs.getCache(KEY)
            } catch (_: Exception) {
                if (!readFailureLogged) {
                    readFailureLogged = true
                    EventLog.log(LOG_TAG, LOG_FAILURE)
                }
                return
            }
            _config.value = if (raw == null) {
                SpotifyConfig()
            } else {
                try {
                    SpotifyConfig.fromJson(JSONObject(raw))
                } catch (_: Exception) {
                    keepCorrupt(raw)
                    SpotifyConfig()
                }
            }
            loaded = true
        }
    }

    private fun keepCorrupt(raw: String) {
        try {
            if (Prefs.getCache(CORRUPT) == null) Prefs.putCache(CORRUPT, raw)
            EventLog.log(LOG_TAG, LOG_FAILURE)
        } catch (_: Exception) {
            EventLog.log(LOG_TAG, LOG_FAILURE)
        }
    }

    /** Returns the current config, loading it first when the app's settings store is ready. */
    fun current(): SpotifyConfig {
        load()
        return _config.value
    }

    /** Applies and saves [f]; returns false without changing anything until the saved settings have been read. */
    fun update(f: (SpotifyConfig) -> SpotifyConfig): Boolean {
        load()
        if (!loaded) {
            EventLog.log(LOG_TAG, LOG_FAILURE)
            return false
        }
        synchronized(this) {
            val changed = f(_config.value)
            val next = changed.copy(clientId = changed.clientId.trim())
            try {
                Prefs.putCache(KEY, next.toJson().toString())
            } catch (_: Exception) {
                EventLog.log(LOG_TAG, LOG_FAILURE)
            }
            _config.value = next
        }
        return true
    }
}
