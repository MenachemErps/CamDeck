package app.camdeck.motion

import app.camdeck.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/**
 * The switches for what ML Kit does with movement found on this tablet (Settings \u2192 Cameras \u2192 What moved). All off by default.
 *  - [tag]: look at the moving part and name it (Person, Animal, Vehicle);
 *  - [crop]: the small picture in the strip shows the movement with room around it;
 *  - [onlyKeep]: ignore a movement that is only plants, shadows or objects. Only counts while [tag] is on ([keepOnlyAlive]);
 *  - [animals]: show a movement that turns out to be an animal. Off by default: a movement that is an animal is not shown at all (it is still
 *    named in the log). Only counts while [tag] is on;
 *  - [animalPercent]: how sure ML Kit must be to call something an animal, 50 to 95 (default 80). An animal guess under it is not counted
 *    ([DetectionKinds.classify]), so a weak guess neither makes a movement an animal nor hides a person;
 *  - [vehicles]: show a movement that turns out to be a vehicle. **On** by default, so nothing changes until it is switched off; off, a
 *    movement named Vehicle is not shown. A person beats a vehicle ([DetectionKinds]), so only a picture with no person word in it is dropped.
 *    Only counts while [tag] is on.
 *
 * What ML Kit is shown is the camera's look area ([MotionCamera.lookArea], [LookArea]), not this file's business.
 */
data class MotionAiConfig(
    val tag: Boolean = false,
    val crop: Boolean = false,
    val onlyKeep: Boolean = false,
    val animals: Boolean = false,
    val animalPercent: Int = DEFAULT_ANIMAL_PERCENT,
    val vehicles: Boolean = true,
) {
    val keepOnlyAlive: Boolean get() = tag && onlyKeep

    /**
     * True when the detection has to wait for the look at its picture before it is added (a few seconds at most), because the look can drop it: a
     * movement that is only plants, shadows or objects, an animal while animals are off, or a vehicle while vehicles are off. Otherwise it is added
     * at once and named afterwards.
     */
    val waitsForLook: Boolean get() = keepOnlyAlive || (tag && (!animals || !vehicles))

    /** [animalPercent] as ML Kit's 0 to 1 confidence, held to its range. */
    val animalMin: Float get() = animalPercent.coerceIn(MIN_ANIMAL_PERCENT, MAX_ANIMAL_PERCENT) / 100f

    fun toJson(): String = JSONObject().put("tag", tag).put("crop", crop).put("only", onlyKeep).put("animals", animals)
        .put("ap", animalPercent).put("veh", vehicles).toString()

    companion object {
        const val MIN_ANIMAL_PERCENT = 50
        const val MAX_ANIMAL_PERCENT = 95
        const val DEFAULT_ANIMAL_PERCENT = 80

        /**
         * Never throws: anything unreadable is the default (everything off, animals not shown, vehicles shown, 80%). A saved percent is held to
         * 50 to 95. A choice saved before the vehicle switch existed shows vehicles, as it did.
         */
        fun fromJson(text: String?): MotionAiConfig {
            if (text.isNullOrBlank()) return MotionAiConfig()
            return try {
                val o = JSONObject(text)
                MotionAiConfig(
                    o.optBoolean("tag", false), o.optBoolean("crop", false), o.optBoolean("only", false),
                    o.optBoolean("animals", false),
                    o.optInt("ap", DEFAULT_ANIMAL_PERCENT).coerceIn(MIN_ANIMAL_PERCENT, MAX_ANIMAL_PERCENT),
                    o.optBoolean("veh", true),
                )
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
