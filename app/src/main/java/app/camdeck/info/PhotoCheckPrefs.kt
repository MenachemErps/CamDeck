package app.camdeck.info

import app.camdeck.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The Photo check's rules ([PhotoRules.Config]: which labels count, the Bare skin rule and its percentages), saved in the small cache store
 * like the other on/off choices, so the settings schema is untouched. Defaults: every label on, Bare skin off.
 */
object PhotoCheckPrefs {
    private const val KEY = "photo_check_rules"
    /** The rules ([PhotoRules.Config.tag]) the remembered answers were last made with. */
    private const val APPLIED_KEY = "photo_check_applied"
    private val _config = MutableStateFlow(PhotoRules.Config())
    val config: StateFlow<PhotoRules.Config> = _config
    @Volatile private var loaded = false

    /** Reads the saved rules once. Safe to call from every screen and from the check. */
    fun load() {
        if (loaded || !Prefs.ready) return
        loaded = true
        _config.value = try {
            PhotoRules.Config.fromJson(Prefs.getCache(KEY))
        } catch (_: Exception) {
            PhotoRules.Config()
        }
    }

    fun update(change: (PhotoRules.Config) -> PhotoRules.Config) {
        load()
        val next = change(_config.value)
        if (next == _config.value) return
        _config.value = next
        try {
            Prefs.putCache(KEY, next.toJson())
        } catch (_: Exception) {
        }
    }

    /**
     * True when the remembered answers were made with other rules than the current ones (a switch changed, or an app update changed
     * [PhotoRules.VERSION], or they were never marked), so every picture has to be checked again once.
     */
    fun needsRecheck(): Boolean {
        load()
        return try {
            Prefs.getCache(APPLIED_KEY) != _config.value.tag()
        } catch (_: Exception) {
            false
        }
    }

    /** Remembers that the answers now match the rules named [tag]. */
    fun markChecked(tag: String) {
        try {
            Prefs.putCache(APPLIED_KEY, tag)
        } catch (_: Exception) {
        }
    }
}
