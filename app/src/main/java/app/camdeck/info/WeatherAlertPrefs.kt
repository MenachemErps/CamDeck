package app.camdeck.info

import app.camdeck.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Settings → Weather → Weather alerts (US). On by default; saved in the small cache store, so the settings schema is untouched. */
object WeatherAlertPrefs {
    private const val KEY = "weather_alerts"
    private val _on = MutableStateFlow(true)
    val on: StateFlow<Boolean> = _on
    @Volatile private var loaded = false

    fun load() {
        if (loaded || !Prefs.ready) return
        loaded = true
        _on.value = try { Prefs.getCache(KEY) != "0" } catch (_: Exception) { true }
    }

    fun set(v: Boolean) {
        load()
        _on.value = v
        try {
            Prefs.putCache(KEY, if (v) "1" else "0")
        } catch (_: Exception) {
        }
    }
}
