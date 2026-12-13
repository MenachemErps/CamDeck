package app.camdeck.info

import app.camdeck.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The saved choice of photo source ([PhotoSourceConfig]), in the small cache store like the Kids button's switch and the Hebrew-date
 * width, so the settings schema is untouched. Reading never throws; anything missing or unreadable is the default (Immich).
 */
object PhotoSourcePrefs {
    private const val KEY = "photo_source"

    private val _config = MutableStateFlow(PhotoSourceConfig())
    val config: StateFlow<PhotoSourceConfig> = _config
    @Volatile private var loaded = false

    /** Reads the saved choice once. Safe to call from every screen and from the photo code. */
    fun load() {
        if (loaded || !Prefs.ready) return
        loaded = true
        _config.value = try {
            PhotoSourceConfig.fromJson(Prefs.getCache(KEY))
        } catch (_: Exception) {
            PhotoSourceConfig()
        }
    }

    fun update(change: (PhotoSourceConfig) -> PhotoSourceConfig) {
        load()
        val next = change(_config.value).let { it.copy(count = it.count.coerceIn(PhotoSourceConfig.COUNT_RANGE.first, PhotoSourceConfig.COUNT_RANGE.last)) }
        _config.value = next
        try {
            Prefs.putCache(KEY, next.toJson())
        } catch (_: Exception) {
        }
    }
}
