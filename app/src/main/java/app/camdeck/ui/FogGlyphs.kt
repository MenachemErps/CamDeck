package app.camdeck.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import app.camdeck.info.WeatherRules

/**
 * The fog family of weather icons, drawn in the same 24-unit grid as [WeatherGlyph] ([ox], [oy] the grid's corner, [u] one unit).
 * Before, fog, haze, smoke and dust were all three plain level lines, which read as a menu button more than weather.
 *  - Fog / mist (WMO 45, 48): a small cloud above two lines, the usual fog icon (Material's "foggy").
 *  - Haze: the sun (a ring at night) behind two lines.
 *  - Smoke and dust: three wavy lines, a little dimmed.
 */
internal fun DrawScope.drawFogFamily(code: Int, isDay: Boolean, ink: Color, celestial: Color, ox: Float, oy: Float, u: Float) {
    fun p(x: Float, y: Float) = Offset(ox + x * u, oy + y * u)
    fun line(x: Float, y: Float, xx: Float, yy: Float) = drawLine(ink, p(x, y), p(xx, yy), 1.65f * u, StrokeCap.Round)
    when {
        code == 45 || code == 48 -> {
            drawCircle(ink, 3.4f * u, p(8f, 9f))
            drawCircle(ink, 4.4f * u, p(12.5f, 7f))
            drawCircle(ink, 3.1f * u, p(17f, 9.2f))
            drawRect(ink, p(8f, 9f), Size(9f * u, 3.4f * u))
            line(4f, 16.5f, 20f, 16.5f)
            line(7f, 20.5f, 17f, 20.5f)
        }
        code == WeatherRules.HAZE -> {
            if (isDay) {
                drawCircle(celestial, 3.4f * u, p(12f, 9f))
                // Rays on the upper half only: the lines cover the rest.
                for (i in 0..4) {
                    val a = Math.PI + i * Math.PI / 4
                    val dx = kotlin.math.cos(a).toFloat()
                    val dy = kotlin.math.sin(a).toFloat()
                    drawLine(celestial, p(12f + dx * 5f, 9f + dy * 5f), p(12f + dx * 6.6f, 9f + dy * 6.6f), 1.65f * u, StrokeCap.Round)
                }
            } else {
                drawCircle(celestial, 3.2f * u, p(12f, 9f), style = Stroke(1.4f * u))
            }
            line(4f, 15f, 20f, 15f)
            line(6f, 19f, 18f, 19f)
        }
        else -> {
            val dim = ink.copy(alpha = ink.alpha * 0.7f)
            for (y in floatArrayOf(7.5f, 12f, 16.5f)) {
                val path = Path().apply {
                    moveTo(p(3f, y).x, p(3f, y).y)
                    var x = 3f
                    while (x < 21f) {
                        quadraticTo(p(x + 1.5f, y - 2f).x, p(x + 1.5f, y - 2f).y, p(x + 3f, y).x, p(x + 3f, y).y)
                        quadraticTo(p(x + 4.5f, y + 2f).x, p(x + 4.5f, y + 2f).y, p(x + 6f, y).x, p(x + 6f, y).y)
                        x += 6f
                    }
                }
                drawPath(path, dim, style = Stroke(1.65f * u, cap = StrokeCap.Round))
            }
        }
    }
}
