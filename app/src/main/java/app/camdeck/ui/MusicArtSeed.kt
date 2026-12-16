package app.camdeck.ui

import kotlin.math.abs

/**
 * The colour of an album cover, for tinting the player the way Material 3 dynamic colour does: the most colourful hue that covers a
 * good part of the picture (not the plain average, which comes out grey-brown for most covers), and the tones the player's own
 * colours are made at. Plain Kotlin on ARGB ints, so it is unit-tested on the PC (MusicArtSeedTest).
 */
internal object MusicArtSeed {
    /** [hue] in degrees (0 until 360), [sat] 0..1. */
    data class Seed(val hue: Float, val sat: Float)

    /** The lightness of each colour the player uses, per theme. Chosen so every pair passes 4.5:1 contrast at every hue (tested). */
    data class Tones(
        val primary: Float, val onPrimary: Float,
        val container: Float, val onContainer: Float,
        val secondaryContainer: Float, val onSecondaryContainer: Float,
    )

    val DARK = Tones(0.78f, 0.14f, 0.26f, 0.92f, 0.24f, 0.92f)

    /** In the light theme onPrimary stays white (lightness 1). */
    val LIGHT = Tones(0.28f, 1f, 0.87f, 0.13f, 0.88f, 0.14f)

    const val SAT_MIN = 0.30f
    const val SAT_MAX = 0.65f

    /** The secondary colours are a quieter version of the cover's hue. */
    const val SECONDARY_SAT = 0.45f

    private const val BUCKETS = 24

    /** The cover's colour from its pixels (any size; the app passes 32 x 32), or null for a grey or nearly grey picture. */
    fun pick(pixels: IntArray): Seed? {
        if (pixels.isEmpty()) return null
        val weight = DoubleArray(BUCKETS)
        val hueSum = DoubleArray(BUCKETS)
        val satSum = DoubleArray(BUCKETS)
        var counted = 0
        val hsl = FloatArray(3)
        for (p in pixels) {
            if ((p ushr 24) < 128) continue
            counted++
            toHsl(p, hsl)
            val s = hsl[1]
            val l = hsl[2]
            if (s < 0.2f || l < 0.12f || l > 0.92f) continue
            val b = ((hsl[0] / 360f) * BUCKETS).toInt().coerceIn(0, BUCKETS - 1)
            weight[b] += s.toDouble()
            hueSum[b] += hsl[0] * s.toDouble()
            satSum[b] += s * s.toDouble()
        }
        if (counted == 0) return null
        var best = -1
        var bestScore = 0.0
        for (i in 0 until BUCKETS) {
            val score = weight[i] + 0.5 * (weight[(i + BUCKETS - 1) % BUCKETS] + weight[(i + 1) % BUCKETS])
            if (score > bestScore) {
                bestScore = score
                best = i
            }
        }
        // Too little colour in the picture: keep the app's own colours.
        if (best < 0 || weight[best] < counted * 0.04) return null
        val hue = (hueSum[best] / weight[best]).toFloat()
        val sat = (satSum[best] / weight[best]).toFloat()
        return Seed(((hue % 360f) + 360f) % 360f, sat)
    }

    /** [out] = hue (degrees), saturation, lightness of an ARGB colour. */
    fun toHsl(argb: Int, out: FloatArray) {
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val l = (max + min) / 2f
        val d = max - min
        if (d < 1e-6f) {
            out[0] = 0f; out[1] = 0f; out[2] = l
            return
        }
        val s = d / (1f - abs(2f * l - 1f))
        val h = when (max) {
            r -> 60f * (((g - b) / d) % 6f)
            g -> 60f * (((b - r) / d) + 2f)
            else -> 60f * (((r - g) / d) + 4f)
        }
        out[0] = if (h < 0f) h + 360f else h
        out[1] = s.coerceIn(0f, 1f)
        out[2] = l
    }

    /** An opaque ARGB colour from hue (degrees), saturation and lightness. */
    fun fromHsl(hue: Float, sat: Float, light: Float): Int {
        val s = sat.coerceIn(0f, 1f)
        val l = light.coerceIn(0f, 1f)
        val c = (1f - abs(2f * l - 1f)) * s
        val hp = (((hue % 360f) + 360f) % 360f) / 60f
        val x = c * (1f - abs(hp % 2f - 1f))
        val (r1, g1, b1) = when {
            hp < 1f -> Triple(c, x, 0f)
            hp < 2f -> Triple(x, c, 0f)
            hp < 3f -> Triple(0f, c, x)
            hp < 4f -> Triple(0f, x, c)
            hp < 5f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val m = l - c / 2f
        fun ch(v: Float) = ((v + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(r1) shl 16) or (ch(g1) shl 8) or ch(b1)
    }
}
