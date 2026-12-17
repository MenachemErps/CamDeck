package app.camdeck.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The color wheel's math: HSV (hue in degrees, saturation and value 0..1) to and from 0xRRGGBB, and where a color's dot sits on the wheel. The
 * wheel is every hue around it and the saturation growing from the center (white) to the rim (full color); brightness is the separate slider
 * under it. Hue 0 is at 3 o'clock and grows clockwise, the same as Compose's sweep gradient draws it. No Android, so it is unit tested
 * (ColorWheelMathTest).
 */
internal object ColorWheelMath {
    data class Hsv(val h: Float, val s: Float, val v: Float)

    /** 0xRRGGBB of the color. [h] may be any number of degrees; [s] and [v] are limited to 0..1. */
    fun toRgb(h: Float, s: Float, v: Float): Int {
        val hh = ((h % 360f) + 360f) % 360f
        val ss = s.coerceIn(0f, 1f)
        val vv = v.coerceIn(0f, 1f)
        val c = vv * ss
        val x = c * (1f - abs((hh / 60f) % 2f - 1f))
        val m = vv - c
        val (r, g, b) = when {
            hh < 60f -> Triple(c, x, 0f)
            hh < 120f -> Triple(x, c, 0f)
            hh < 180f -> Triple(0f, c, x)
            hh < 240f -> Triple(0f, x, c)
            hh < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        fun ch(f: Float) = ((f + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
        return (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
    }

    /** The HSV of 0xRRGGBB (anything above the low 24 bits is ignored). A gray has hue 0. */
    fun fromRgb(rgb: Int): Hsv {
        val r = ((rgb shr 16) and 0xFF) / 255f
        val g = ((rgb shr 8) and 0xFF) / 255f
        val b = (rgb and 0xFF) / 255f
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val d = max - min
        val h = when {
            d < 1e-6f -> 0f
            max == r -> 60f * (((g - b) / d) % 6f)
            max == g -> 60f * ((b - r) / d + 2f)
            else -> 60f * ((r - g) / d + 4f)
        }
        return Hsv(if (h < 0f) h + 360f else h, if (max <= 0f) 0f else d / max, max)
    }

    /**
     * The hue (degrees) and saturation of the point ([x], [y]) on a wheel centered at ([cx], [cy]). Saturation is the distance from the center as a
     * share of [radius], held at 1 outside the rim, so a finger that slides off the edge stays on the rim. At the very center the angle means
     * nothing, so [fallbackHue] is kept.
     */
    fun pointToHs(x: Float, y: Float, cx: Float, cy: Float, radius: Float, fallbackHue: Float): Pair<Float, Float> {
        val dx = x - cx
        val dy = y - cy
        val dist = sqrt(dx * dx + dy * dy)
        val s = if (radius <= 0f) 0f else (dist / radius).coerceIn(0f, 1f)
        if (dist < 0.5f) return fallbackHue to s
        var deg = (atan2(dy.toDouble(), dx.toDouble()) * 180.0 / PI).toFloat()
        if (deg < 0f) deg += 360f
        if (deg >= 360f) deg -= 360f
        return deg to s
    }

    /** Where the dot of hue [h] and saturation [s] sits: the inverse of [pointToHs]. */
    fun hsToPoint(h: Float, s: Float, cx: Float, cy: Float, radius: Float): Pair<Float, Float> {
        val a = h.toDouble() * PI / 180.0
        val d = s.coerceIn(0f, 1f) * radius
        return (cx + (cos(a) * d).toFloat()) to (cy + (sin(a) * d).toFloat())
    }
}

private const val WHEEL_DEFAULT_RGB = 0x3D7BD9
private const val MIN_VALUE = 0.1f

/** Twelve hues around the circle plus the first again, for the sweep gradient. */
private val HUE_COLORS: List<Color> = (0..12).map { Color(0xFF000000.toInt() or ColorWheelMath.toRgb(it * 30f, 1f, 1f)) }

/**
 * A color wheel with a dot you drag: every hue around the circle, the color getting stronger toward the rim, with a brightness slider under it. It
 * is only the color; how see-through it is is the Transparency slider, which is separate. The color is handed to [onCommit] (as 0xRRGGBB) when
 * the finger lifts or the slider is let go, not on every move, so a drag doesn't save the settings dozens of times.
 *
 * [rgb] is the saved color, or null for none. When it changes from outside (a swatch, the hex box, Automatic) the dot follows. A color the wheel
 * itself just handed over is the color it is already showing, so it is not read back: the dot doesn't jump when a gray or a very dark color has
 * lost its hue on the way.
 *
 * Dec 16 fix: "the color it is already showing" is worked out from the dot and the slider right now ([ColorWheelMath.toRgb]). It was compared with the
 * last color the wheel had handed over, which goes stale: after the wheel chose X, a swatch chose Y and a swatch chose X again, the third color
 * matched the stale one and the dot stayed where Y had put it.
 * The wheel is a touch control: the swatches and the hex box beside it do the same thing without it.
 */
@Composable
internal fun ColorWheel(rgb: Int?, modifier: Modifier = Modifier, onCommit: (Int) -> Unit) {
    val first = remember { ColorWheelMath.fromRgb(rgb ?: WHEEL_DEFAULT_RGB) }
    var hue by remember { mutableFloatStateOf(first.h) }
    var sat by remember { mutableFloatStateOf(first.s) }
    var value by remember { mutableFloatStateOf(first.v.coerceAtLeast(MIN_VALUE)) }
    val commitNow by rememberUpdatedState(onCommit)
    LaunchedEffect(rgb) {
        val c = rgb?.and(0xFFFFFF)
        if (c != null && c != ColorWheelMath.toRgb(hue, sat, value)) {
            val n = ColorWheelMath.fromRgb(c)
            hue = n.h
            sat = n.s
            value = n.v.coerceAtLeast(MIN_VALUE)
        }
    }
    fun commit() {
        commitNow(ColorWheelMath.toRgb(hue, sat, value))
    }
    val current = ColorWheelMath.toRgb(hue, sat, value)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(220.dp).semantics { contentDescription = "Color wheel. Drag the dot to choose a color." }) {
            Canvas(
                Modifier.fillMaxSize().pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        fun moveTo(p: Offset) {
                            val r = minOf(size.width, size.height) / 2f
                            val (h, s) = ColorWheelMath.pointToHs(p.x, p.y, size.width / 2f, size.height / 2f, r, hue)
                            hue = h
                            sat = s
                        }
                        moveTo(down.position)
                        down.consume()
                        do {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: break
                            if (change.pressed) {
                                moveTo(change.position)
                                change.consume()
                            }
                        } while (event.changes.any { it.pressed })
                        commit()
                    }
                }
            ) {
                val r = minOf(size.width, size.height) / 2f
                val c = Offset(size.width / 2f, size.height / 2f)
                drawCircle(Brush.sweepGradient(HUE_COLORS, c), r, c)
                drawCircle(Brush.radialGradient(listOf(Color.White, Color.Transparent), c, r), r, c)
                drawCircle(Color.Black.copy(alpha = 1f - value), r, c)
                val (px, py) = ColorWheelMath.hsToPoint(hue, sat, c.x, c.y, r)
                val dot = Offset(px, py)
                drawCircle(Color.White, 13.dp.toPx(), dot)
                drawCircle(Color.Black.copy(alpha = 0.35f), 13.dp.toPx(), dot, style = Stroke(1.5.dp.toPx()))
                drawCircle(Color(0xFF000000.toInt() or current), 10.dp.toPx(), dot)
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Brightness", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Slider(
                value = value, onValueChange = { value = it }, onValueChangeFinished = { commit() },
                valueRange = MIN_VALUE..1f, modifier = Modifier.weight(1f).semantics { contentDescription = "Brightness of the color" }
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(32.dp).clip(CircleShape).background(Color(0xFF000000.toInt() or current)))
            Text(String.format(Locale.US, "#%06X", current), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}
