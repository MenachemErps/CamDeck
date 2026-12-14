package app.camdeck.ui

import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** How the text on a colored part is colored: by the app (dark or light, whichever reads best), or fixed. */
enum class InkMode(val key: String) {
    AUTO("auto"),
    LIGHT("light"),
    DARK("dark"),
    CUSTOM("custom");

    companion object {
        /** The mode saved under [key]; anything unknown (or nothing saved) is [AUTO]. */
        fun of(key: String?): InkMode = entries.firstOrNull { it.key == key } ?: AUTO
    }
}

/**
 * The fine tuning of one colored part, on top of its color (Automatic or chosen) and its transparency. Pure (no Android, no Compose), so it is
 * unit tested.
 *
 *  - [brightness]: -50 to +50 percentage points added to the color's lightness. 0 leaves it alone.
 *  - [saturation]: -100 to +100 percent of the color's own saturation: -100 is gray, +100 doubles it. 0 leaves it alone. A gray color has nothing to
 *    boost, so it stays gray.
 *  - [ink] and [inkColor]: the text color; [inkColor] (0xRRGGBB) is used only with [InkMode.CUSTOM].
 *
 * The default tune changes nothing at all: with it, a part looks exactly as it did before these settings existed.
 */
data class TintTweak(
    val brightness: Int = 0,
    val saturation: Int = 0,
    val ink: InkMode = InkMode.AUTO,
    val inkColor: Int = 0xFFFFFF,
) {
    /** True when the shade of the color is changed. */
    val shade: Boolean get() = brightness != 0 || saturation != 0

    /** True when nothing is tuned (the part isn't stored then). */
    val isDefault: Boolean get() = !shade && ink == InkMode.AUTO

    /** The same, held to its ranges. */
    fun clamped(): TintTweak = copy(
        brightness = brightness.coerceIn(BRIGHTNESS_MIN, BRIGHTNESS_MAX),
        saturation = saturation.coerceIn(SATURATION_MIN, SATURATION_MAX),
        inkColor = inkColor and 0xFFFFFF,
    )

    companion object {
        const val BRIGHTNESS_MIN = -50
        const val BRIGHTNESS_MAX = 50
        const val SATURATION_MIN = -100
        const val SATURATION_MAX = 100
    }
}

/** Color arithmetic on 0xRRGGBB values. HSL (hue, saturation, lightness), so "brighter" and "more colorful" mean what they say. */
object TintMath {
    /** Hue 0 to 360, saturation 0 to 1, lightness 0 to 1. */
    fun rgbToHsl(rgb: Int): FloatArray {
        val r = ((rgb shr 16) and 0xFF) / 255f
        val g = ((rgb shr 8) and 0xFF) / 255f
        val b = (rgb and 0xFF) / 255f
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        val l = (mx + mn) / 2f
        val d = mx - mn
        if (d == 0f) return floatArrayOf(0f, 0f, l)
        val s = d / (1f - abs(2f * l - 1f))
        val sector = if (mx == r) ((g - b) / d) % 6f else if (mx == g) (b - r) / d + 2f else (r - g) / d + 4f
        val h = sector * 60f
        return floatArrayOf(if (h < 0f) h + 360f else h, s.coerceIn(0f, 1f), l)
    }

    fun hslToRgb(h: Float, s: Float, l: Float): Int {
        val c = (1f - abs(2f * l - 1f)) * s
        val hp = (((h % 360f) + 360f) % 360f) / 60f
        val x = c * (1f - abs(hp % 2f - 1f))
        val (r1, g1, b1) = when (hp.toInt()) {
            0 -> Triple(c, x, 0f)
            1 -> Triple(x, c, 0f)
            2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c)
            4 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val m = l - c / 2f
        fun ch(v: Float): Int = ((v + m) * 255f).roundToInt().coerceIn(0, 255)
        return (ch(r1) shl 16) or (ch(g1) shl 8) or ch(b1)
    }

    /** [rgb] with its lightness moved by [brightness] points and its saturation scaled by [saturation] percent. No change at 0 and 0. */
    fun adjust(rgb: Int, brightness: Int, saturation: Int): Int {
        if (brightness == 0 && saturation == 0) return rgb and 0xFFFFFF
        val hsl = rgbToHsl(rgb)
        val l = (hsl[2] + brightness / 100f).coerceIn(0f, 1f)
        val s = (hsl[1] * (1f + saturation / 100f)).coerceIn(0f, 1f)
        return hslToRgb(hsl[0], s, l)
    }

    /** The 0xRRGGBB value in [text] (six hex digits, with or without a leading #), or null. */
    fun parseHex(text: String): Int? {
        val t = text.trim().removePrefix("#")
        if (t.length != 6 || !t.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        return t.toInt(16)
    }
}

/** The saved text for the tunings of every part. Reading never throws: anything unreadable is "nothing tuned". */
object TintTweakCodec {
    private const val VERSION = 1

    fun encode(map: Map<String, TintTweak>): String {
        val t = JSONObject()
        for ((key, v) in map) {
            if (v.isDefault) continue
            t.put(key, JSONObject().put("b", v.brightness).put("s", v.saturation).put("i", v.ink.key).put("c", v.inkColor and 0xFFFFFF))
        }
        return JSONObject().put("v", VERSION).put("t", t).toString()
    }

    /** Only the parts in [known] are read; values are held to their ranges; a part with nothing tuned is left out. */
    fun decode(text: String?, known: Set<String>): Map<String, TintTweak> {
        if (text.isNullOrBlank()) return emptyMap()
        return try {
            val root = JSONObject(text)
            if (root.optInt("v", 0) != VERSION) return emptyMap()
            val t = root.optJSONObject("t") ?: return emptyMap()
            val out = LinkedHashMap<String, TintTweak>()
            for (key in known) {
                val o = t.optJSONObject(key) ?: continue
                val v = TintTweak(
                    brightness = o.optInt("b", 0), saturation = o.optInt("s", 0),
                    ink = InkMode.of(o.optString("i", "")), inkColor = o.optInt("c", 0xFFFFFF),
                ).clamped()
                if (!v.isDefault) out[key] = v
            }
            out
        } catch (_: Exception) {
            emptyMap()
        }
    }
}
