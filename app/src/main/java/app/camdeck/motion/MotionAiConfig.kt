package app.camdeck.motion

import app.camdeck.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/**
 * The three switches for what ML Kit does with movement found on this tablet (Settings \u2192 Cameras \u2192 What moved). All off by default.
 *  - [tag]: look at the moving part and name it (Person, Animal, Vehicle);
 *  - [crop]: the small picture in the strip shows the movement with room around it;
 *  - [onlyKeep]: ignore a movement that is only plants, shadows or objects. Only counts while [tag] is on ([keepOnlyAlive]).
 */
data class MotionAiConfig(val tag: Boolean = false, val crop: Boolean = false, val onlyKeep: Boolean = false) {
    val keepOnlyAlive: Boolean get() = tag && onlyKeep

    fun toJson(): String = JSONObject().put("tag", tag).put("crop", crop).put("only", onlyKeep).toString()

    companion object {
        /** Never throws: anything unreadable is the default (everything off). */
        fun fromJson(text: String?): MotionAiConfig {
            if (text.isNullOrBlank()) return MotionAiConfig()
            return try {
                val o = JSONObject(text)
                MotionAiConfig(o.optBoolean("tag", false), o.optBoolean("crop", false), o.optBoolean("only", false))
            } catch (_: Exception) {
                MotionAiConfig()
            }
        }
    }
}

/** The saved switches, in the small cache store like the other on/off choices, so the settings schema is untouched. */
object MotionAiPrefs {
    private const val KEY = "motion_ai"
    private val _config = MutableStateFlow(MotionAiConfig())
    val config: StateFlow<MotionAiConfig> = _config
    @Volatile private var loaded = false

    /** Reads the saved choice once. Safe to call from every screen and from the detector. */
    fun load() {
        if (loaded || !Prefs.ready) return
        loaded = true
        _config.value = try {
            MotionAiConfig.fromJson(Prefs.getCache(KEY))
        } catch (_: Exception) {
            MotionAiConfig()
        }
    }

    fun update(change: (MotionAiConfig) -> MotionAiConfig) {
        load()
        val next = change(_config.value)
        _config.value = next
        try {
            Prefs.putCache(KEY, next.toJson())
        } catch (_: Exception) {
        }
    }
}
