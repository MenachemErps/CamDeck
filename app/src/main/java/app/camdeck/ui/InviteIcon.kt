package app.camdeck.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp

/*
 * The three "sparkle" action icons: Fact about this Hebrew date, Friday vort, and Scan an invitation.
 * They are drawn in code (outline + sparkles, one soft blue-to-teal gradient) so they stay sharp at any size and
 * need no image files. The envelope that used to be stored here as a Base64 PNG was replaced by InviteScanIcon below.
 */

private val InkStart = Color(0xFF8CC4FF)
private val InkEnd = Color(0xFF5FD7C2)

/** Draws on a 24 x 24 grid that is scaled to the canvas. */
private class Ink(private val d: DrawScope, private val u: Float, private val brush: Brush) {
    private val stroke = Stroke(width = 1.5f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
    private fun o(x: Float, y: Float) = Offset(x * u, y * u)

    fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
        d.drawLine(brush, o(x1, y1), o(x2, y2), strokeWidth = 1.5f * u, cap = StrokeCap.Round)
    }

    fun rect(x: Float, y: Float, w: Float, h: Float, r: Float) {
        d.drawRoundRect(brush, o(x, y), Size(w * u, h * u), CornerRadius(r * u, r * u), style = stroke)
    }

    fun circle(cx: Float, cy: Float, r: Float, filled: Boolean = false) {
        d.drawCircle(brush, r * u, o(cx, cy), style = if (filled) Fill else stroke)
    }

    fun poly(vararg pts: Pair<Float, Float>, closed: Boolean = true) {
        val path = Path()
        pts.forEachIndexed { i, pt ->
            if (i == 0) path.moveTo(pt.first * u, pt.second * u) else path.lineTo(pt.first * u, pt.second * u)
        }
        if (closed) path.close()
        d.drawPath(path, brush, style = stroke)
    }

    /** A four-pointed sparkle with curved sides. */
    fun sparkle(cx: Float, cy: Float, r: Float) {
        val path = Path()
        path.moveTo(cx * u, (cy - r) * u)
        path.quadraticTo(cx * u, cy * u, (cx + r) * u, cy * u)
        path.quadraticTo(cx * u, cy * u, cx * u, (cy + r) * u)
        path.quadraticTo(cx * u, cy * u, (cx - r) * u, cy * u)
        path.quadraticTo(cx * u, cy * u, cx * u, (cy - r) * u)
        path.close()
        d.drawPath(path, brush)
    }
}

@Composable
private fun SparkIcon(iconSize: Dp, modifier: Modifier, description: String?, draw: Ink.() -> Unit) {
    val base = modifier.size(iconSize)
    val m = if (description != null) base.semantics { contentDescription = description } else base
    Canvas(m) {
        val u = this.size.minDimension / 24f
        val brush = Brush.linearGradient(listOf(InkStart, InkEnd), start = Offset.Zero, end = Offset(this.size.width, this.size.height))
        val ink = Ink(this, u, brush)
        ink.draw()
    }
}

/** A calendar with a Star of David and a light bulb: the fact about today's Hebrew date. */
@Composable
fun FactIcon(size: Dp, modifier: Modifier = Modifier, description: String? = null) {
    SparkIcon(size, modifier, description) {
        rect(2f, 5f, 13f, 14.5f, 2.5f)
        line(2f, 9.5f, 15f, 9.5f)
        line(5.5f, 3f, 5.5f, 6.5f)
        line(11.5f, 3f, 11.5f, 6.5f)
        poly(8.5f to 11.6f, 11.1f to 16.1f, 5.9f to 16.1f)
        poly(8.5f to 17.6f, 11.1f to 13.1f, 5.9f to 13.1f)
        circle(18.6f, 16.4f, 2.5f)
        line(17.4f, 20.2f, 19.8f, 20.2f)
        sparkle(19.2f, 5.2f, 2.6f)
        sparkle(21.7f, 9.2f, 1.1f)
    }
}

/** A scroll with a speech bubble: the Friday vort. */
@Composable
fun VortIcon(size: Dp, modifier: Modifier = Modifier, description: String? = null) {
    SparkIcon(size, modifier, description) {
        line(2.5f, 5.5f, 2.5f, 17.5f)
        line(10f, 5.5f, 10f, 17.5f)
        circle(2.5f, 4.6f, 1.1f, filled = true)
        circle(2.5f, 18.4f, 1.1f, filled = true)
        circle(10f, 4.6f, 1.1f, filled = true)
        circle(10f, 18.4f, 1.1f, filled = true)
        line(4.6f, 8.5f, 7.9f, 8.5f)
        line(4.6f, 11.5f, 7.9f, 11.5f)
        line(4.6f, 14.5f, 7.9f, 14.5f)
        rect(11.8f, 12.2f, 10f, 7f, 2.4f)
        poly(14.2f to 19.2f, 13.2f to 22f, 16.6f to 19.2f, closed = false)
        line(14.2f, 15.6f, 14.2f, 16.8f)
        line(16.2f, 14.8f, 16.2f, 17.6f)
        line(18.2f, 15.2f, 18.2f, 17.2f)
        line(20.2f, 15.8f, 20.2f, 16.6f)
        sparkle(18.6f, 5.2f, 2.6f)
        sparkle(21.5f, 9f, 1.1f)
    }
}

/** An envelope with sparkles, used for every invitation-scan button. */
@Composable
fun InviteScanIcon(size: Dp, modifier: Modifier = Modifier) {
    SparkIcon(size, modifier, "Scan an invitation") {
        rect(2f, 8.5f, 15f, 11f, 2.2f)
        poly(2.8f to 9.6f, 9.5f to 14.8f, 16.2f to 9.6f, closed = false)
        sparkle(19.4f, 5.2f, 2.8f)
        sparkle(21.8f, 10f, 1.1f)
    }
}
