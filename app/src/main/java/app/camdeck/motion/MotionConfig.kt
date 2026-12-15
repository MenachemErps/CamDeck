package app.camdeck.motion

import android.content.Context
import app.camdeck.protect.Detection
import app.camdeck.protect.DetectionFocus
import app.camdeck.protect.DetectionLimits
import app.camdeck.util.EventLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToInt

const val MOTION_MAX_ZONES = 4

/** A watched box, as fractions of the picture (0 = left / top, 1 = right / bottom). */
data class MotionZone(val x1: Float, val y1: Float, val x2: Float, val y2: Float)

/** The trip line, as fractions of the picture. [direction]: 0 both ways, 1 one way, -1 the other way. */
data class MotionLine(val ax: Float, val ay: Float, val bx: Float, val by: Float, val direction: Int = 0)

/**
 * One camera's motion settings. Off by default. With no zones and no line, the whole picture is watched.
 *
 * [lookZones] is the **look area** for What moved: the only part of the picture ML Kit is shown when it names what moved ([LookArea]).
 * Separate from the zones on purpose: the zones decide whether something moved, the look area decides what ML Kit may see (draw it around the
 * door, steps and walkway and leave the road and the sidewalk out). With no look area the zones are used; with neither, the whole picture.
 */
data class MotionCamera(
    val enabled: Boolean = false,
    /** 1 (big clear movement only) to 5 (small, faint movement too). */
    val sensitivity: Int = 3,
    /** How often the picture is checked. */
    val everyMs: Int = 500,
    /** Quiet time after a motion detection. */
    val cooldownSec: Int = 20,
    val zones: List<MotionZone> = emptyList(),
    val line: MotionLine? = null,
    val lookZones: List<MotionZone> = emptyList(),
) {
    fun toParams(w: Int, h: Int): MotionParams = MotionParams.forSensitivity(
        sensitivity, w, h,
        zones.map {
            intArrayOf((it.x1 * w).roundToInt(), (it.y1 * h).roundToInt(), (it.x2 * w).roundToInt(), (it.y2 * h).roundToInt())
        },
        line?.let { LineSpec(it.ax * w, it.ay * h, it.bx * w, it.by * h, it.direction) },
        // Only a line drawn: report crossings, not general movement.
        watchZones = zones.isNotEmpty() || line == null,
    )

    /** What ML Kit may see: the look area when one is drawn, else the zones; empty means the whole picture. */
    fun lookArea(): List<MotionZone> = if (lookZones.isNotEmpty()) lookZones else zones
}

/** Saving and loading the settings as text. Reads anything, never throws. */
object MotionJson {
    private fun zonesJson(list: List<MotionZone>): JSONArray {
        val a = JSONArray()
        list.forEach { z ->
            a.put(
                JSONObject().put("x1", z.x1.toDouble()).put("y1", z.y1.toDouble())
                    .put("x2", z.x2.toDouble()).put("y2", z.y2.toDouble())
            )
        }
        return a
    }

    fun encode(map: Map<String, MotionCamera>): String {
        val o = JSONObject()
        map.forEach { (id, c) ->
            val cam = JSONObject()
                .put("enabled", c.enabled)
                .put("sensitivity", c.sensitivity)
                .put("everyMs", c.everyMs)
                .put("cooldownSec", c.cooldownSec)
                .put("zones", zonesJson(c.zones))
            if (c.lookZones.isNotEmpty()) cam.put("look", zonesJson(c.lookZones))
            c.line?.let { l ->
                cam.put(
                    "line",
                    JSONObject().put("ax", l.ax.toDouble()).put("ay", l.ay.toDouble())
                        .put("bx", l.bx.toDouble()).put("by", l.by.toDouble()).put("direction", l.direction)
                )
            }
            o.put(id, cam)
        }
        return o.toString()
    }

    fun decode(text: String?): Map<String, MotionCamera> = decodeOrNull(text) ?: emptyMap()

    /** Like [decode], but null when [text] is there and can't be read at all (so the caller can keep it instead of overwriting it). */
    fun decodeOrNull(text: String?): Map<String, MotionCamera>? {
        if (text.isNullOrBlank()) return emptyMap()
        return try {
            val o = JSONObject(text)
            val out = LinkedHashMap<String, MotionCamera>()
            o.keys().forEach { id -> o.optJSONObject(id)?.let { out[id] = camera(it) } }
            out
        } catch (_: Exception) {
            null
        }
    }

    private fun frac(o: JSONObject, key: String): Float = o.optDouble(key, 0.0).toFloat().coerceIn(0f, 1f)

    private fun zonesOf(a: JSONArray?): List<MotionZone> {
        if (a == null) return emptyList()
        val zones = ArrayList<MotionZone>()
        for (i in 0 until a.length()) {
            a.optJSONObject(i)?.let { z -> zones += MotionZone(frac(z, "x1"), frac(z, "y1"), frac(z, "x2"), frac(z, "y2")) }
        }
        return zones.take(MOTION_MAX_ZONES)
    }

    private fun camera(o: JSONObject): MotionCamera {
        val line = o.optJSONObject("line")?.let { l ->
            MotionLine(frac(l, "ax"), frac(l, "ay"), frac(l, "bx"), frac(l, "by"), l.optInt("direction", 0).coerceIn(-1, 1))
        }
        return MotionCamera(
            enabled = o.optBoolean("enabled", false),
            sensitivity = o.optInt("sensitivity", 3).coerceIn(1, 5),
            everyMs = o.optInt("everyMs", 500).coerceIn(250, 2000),
            cooldownSec = o.optInt("cooldownSec", 20).coerceIn(5, 300),
            zones = zonesOf(o.optJSONArray("zones")),
            line = line,
            lookZones = zonesOf(o.optJSONArray("look")),
        )
    }
}

/**
 * Settings for motion detection on this tablet, in their own preferences file so they can never disturb the main
 * settings. Keyed by the CamDeck camera's id. Everything is off until switched on for a camera.
 *
 * A saved copy that can't be read is first copied aside ("cameras_corrupt" in the same file, kept, never replaced by a later failure)
 * and the event log says so. Before, the defaults were used and the next change saved them over it, so every camera's zones, line
 * and look area were lost with no copy left.
 */
object LocalMotionPrefs {
    private const val FILE = "motion_detect"
    private const val KEY = "cameras"
    private const val CORRUPT = "cameras_corrupt"
    private val _config = MutableStateFlow<Map<String, MotionCamera>>(emptyMap())
    val config: StateFlow<Map<String, MotionCamera>> = _config
    @Volatile private var loaded = false
    @Volatile private var appContext: Context? = null

    fun init(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val app = context.applicationContext
            appContext = app
            _config.value = try {
                val sp = app.getSharedPreferences(FILE, Context.MODE_PRIVATE)
                val raw = sp.getString(KEY, null)
                MotionJson.decodeOrNull(raw) ?: run {
                    if (!sp.contains(CORRUPT)) sp.edit().putString(CORRUPT, raw).apply()
                    EventLog.log("Motion", "The saved motion settings couldn't be read. The original is kept as $CORRUPT; draw the zones again.")
                    emptyMap()
                }
            } catch (e: Exception) {
                EventLog.log("Motion", "Couldn't read the motion settings (" + e.javaClass.simpleName + "); using defaults")
                emptyMap()
            }
            loaded = true
        }
    }

    @Synchronized
    fun update(cameraId: String, change: (MotionCamera) -> MotionCamera) {
        val next = _config.value + (cameraId to change(_config.value[cameraId] ?: MotionCamera()))
        _config.value = next
        val app = appContext ?: return
        try {
            app.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, MotionJson.encode(next)).apply()
        } catch (e: Exception) {
            EventLog.log("Motion", "Couldn't save the motion settings (" + e.javaClass.simpleName + ")")
        }
    }
}

/** What motion detection has found and says: the detections for the strip, a status line per camera, a preview picture. */
object LocalMotion {
    /** Detections from this tablet carry this in front of the CamDeck camera's id, so they never mix with Protect's. */
    const val ID_PREFIX = "local:"

    /**
     * Most of the tablet's own detections kept at once, in all cameras. Each holds a 480-pixel picture (about half a megabyte), so this
     * is at most about 20 MB. Before, 12: with the strip able to show 30, the strip couldn't have shown more than 12.
     */
    private const val MAX_KEPT = 40

    fun detectionCameraId(cameraId: String): String = ID_PREFIX + cameraId

    private val _detections = MutableStateFlow<List<Detection>>(emptyList())
    val detections: StateFlow<List<Detection>> = _detections

    private val _status = MutableStateFlow<Map<String, String>>(emptyMap())
    val status: StateFlow<Map<String, String>> = _status

    fun add(d: Detection, keepMinutes: Int) {
        val cutoff = System.currentTimeMillis() - DetectionLimits.keepMs(keepMinutes)
        _detections.update { list -> (listOf(d) + list).filter { it.at >= cutoff }.sortedByDescending { it.at }.take(MAX_KEPT) }
    }

    /** Changes the detection with [id] (when it is still there): the name it got once it was looked at. Does nothing for an id that has gone. */
    fun update(id: String, change: (Detection) -> Detection) {
        _detections.update { list -> if (list.none { it.id == id }) list else list.map { if (it.id == id) change(it) else it } }
    }

    /** Removes the detection with [id] and the view it had. */
    fun remove(id: String) {
        DetectionFocus.remove(id)
        _detections.update { list -> if (list.none { it.id == id }) list else list.filter { it.id != id } }
    }

    /** Puts detections saved before a restart back in the strip (merged with any found meanwhile). */
    fun restore(list: List<Detection>) {
        if (list.isEmpty()) return
        _detections.update { cur -> (cur + list).distinctBy { it.id }.sortedByDescending { it.at }.take(MAX_KEPT) }
    }

    fun prune(keepMinutes: Int) {
        val cutoff = System.currentTimeMillis() - DetectionLimits.keepMs(keepMinutes)
        _detections.update { list -> if (list.all { it.at >= cutoff }) list else list.filter { it.at >= cutoff } }
    }

    /** An empty [text] removes the camera's status line. */
    fun setStatus(cameraId: String, text: String) {
        _status.update { m ->
            if (text.isEmpty()) (if (m.containsKey(cameraId)) m - cameraId else m)
            else if (m[cameraId] == text) m else m + (cameraId to text)
        }
    }

    /** The latest picture the detector saw, saved as a small file so the zone editor can draw on it later. */
    fun previewFile(context: Context, cameraId: String): File =
        File(context.cacheDir, "motion_preview_" + cameraId.filter { it.isLetterOrDigit() || it == '-' } + ".jpg")
}
