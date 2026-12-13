package app.camdeck.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.camdeck.info.DayForecast
import app.camdeck.info.HourForecast
import app.camdeck.info.MoonPhase
import app.camdeck.info.Weather
import app.camdeck.info.WeatherRepository
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.roundToInt

/*
 * The weather day view, iOS-style (owner, Dec 13, with iOS screenshots): the hours as a sideways strip, a sunrise /
 * sunset arc, a moon card with a drawn moon, and square detail boxes (feels like, precipitation, humidity, UV, wind,
 * daylight). Only figures the forecast sources actually give are shown: none of the three gives pressure, visibility,
 * wind direction or moonrise for every source, so those boxes are left out rather than faked.
 */

private sealed class StripItem {
    abstract val time: LocalDateTime
    data class Hour(val h: HourForecast) : StripItem() { override val time: LocalDateTime get() = h.time }
    data class Sun(override val time: LocalDateTime, val rise: Boolean) : StripItem()
}

private fun shortHour(t: LocalDateTime, use24h: Boolean): String = when {
    use24h -> String.format(Locale.US, "%02d", t.hour)
    t.hour == 0 -> "12AM"
    t.hour == 12 -> "12PM"
    t.hour < 12 -> "${t.hour}AM"
    else -> "${t.hour - 12}PM"
}

/**
 * The day's hours side by side, scrolling sideways: time, icon, temperature, and a small rain bar with its chance.
 * Sunrise and sunset sit between the hours at their own minute, like iOS.
 */
@Composable
internal fun HourlyStrip(hours: List<HourForecast>, d: DayForecast?, use24h: Boolean, now: Boolean) {
    if (hours.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val light = colors.background.luminance() > 0.5f
    val sun = if (light) Color(0xFF795000) else Color(0xFFFFD477)
    val rain = if (light) Color(0xFF005A75) else Color(0xFF8EE6FF)
    val items = remember(hours, d) {
        val first = hours.first().time
        val last = hours.last().time.plusHours(1)
        buildList<StripItem> {
            hours.forEach { add(StripItem.Hour(it)) }
            d?.sunrise?.takeIf { !it.isBefore(first) && it.isBefore(last) }?.let { add(StripItem.Sun(it, true)) }
            d?.sunset?.takeIf { !it.isBefore(first) && it.isBefore(last) }?.let { add(StripItem.Sun(it, false)) }
        }.sortedBy { it.time }
    }
    val hasRain = hours.any { it.precipPct > 0 }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        items.forEachIndexed { i, item ->
            Column(Modifier.width(58.dp).padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when (item) {
                    is StripItem.Hour -> {
                        val h = item.h
                        Text(if (now && i == 0) "Now" else shortHour(h.time, use24h), style = type.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        WeatherGlyph(h.code, h.isDay, Modifier.size(26.dp), colors.onSurfaceVariant, celestial = sun, precipitation = rain)
                        Text("${h.temp.roundToInt()}\u00B0", style = type.titleMedium, maxLines = 1)
                        if (hasRain) {
                            Box(Modifier.width(14.dp).height(30.dp).clip(RoundedCornerShape(4.dp)).background(colors.surfaceContainerHighest),
                                contentAlignment = Alignment.BottomCenter) {
                                val f = h.precipPct.coerceIn(0, 100) / 100f
                                if (f > 0f) Box(Modifier.fillMaxWidth().fillMaxHeight(f).background(rain))
                            }
                            Text("${h.precipPct}%", style = type.labelSmall, color = if (h.precipPct > 0) rain else colors.onSurfaceVariant, maxLines = 1)
                        }
                    }
                    is StripItem.Sun -> {
                        Text(hm(item.time, use24h), style = type.labelMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        WeatherGlyph(0, true, Modifier.size(26.dp), colors.onSurfaceVariant, celestial = sun, precipitation = rain)
                        Text(if (item.rise) "Sunrise" else "Sunset", style = type.labelMedium, color = sun, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** A rounded box with a small capital heading, like the iOS weather boxes. */
@Composable
private fun InfoCard(title: String, tiles: TileSize, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier, shape = MaterialTheme.shapes.large, color = colors.surfaceContainerHigh, contentColor = colors.onSurface) {
        Column(Modifier.padding(tiles.pad + 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title.uppercase(Locale.getDefault()), style = tiles.labelStyle(), color = colors.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun BigValue(text: String, tiles: TileSize) {
    val style = when (tiles) {
        TileSize.SMALL -> MaterialTheme.typography.headlineSmall
        TileSize.MEDIUM -> MaterialTheme.typography.headlineMedium
        TileSize.LARGE -> MaterialTheme.typography.headlineLarge
    }
    Text(text, style = style, maxLines = 1)
}

@Composable
private fun Note(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Lays cards out [cols] to a row, each row as tall as its tallest card. */
@Composable
private fun CardGrid(cards: List<@Composable (Modifier) -> Unit>, cols: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        cards.chunked(cols).forEach { row ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { it(Modifier.weight(1f).fillMaxHeight()) }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Dew point (Magnus formula) in the same unit as [temp]; null without a humidity. */
private fun dewPoint(temp: Double, humidity: Int, fahrenheit: Boolean): Double? {
    if (humidity <= 0 || temp.isNaN()) return null
    val c = if (fahrenheit) (temp - 32) * 5 / 9 else temp
    val g = ln(humidity / 100.0) + 17.62 * c / (243.12 + c)
    val dp = 243.12 * g / (17.62 - g)
    return if (fahrenheit) dp * 9 / 5 + 32 else dp
}

private fun uvWord(uv: Double) = when {
    uv < 3 -> "Low"
    uv < 6 -> "Moderate"
    uv < 8 -> "High"
    uv < 11 -> "Very high"
    else -> "Extreme"
}

/** Days until the next full and new moon after [date]'s evening. */
private fun moonCountdown(i: MoonPhase.Info): Pair<Int, Int> {
    val toFull = ((if (i.fraction < 0.5) 0.5 else 1.5) - i.fraction) * MoonPhase.SYNODIC_DAYS
    val toNew = (1.0 - i.fraction) * MoonPhase.SYNODIC_DAYS
    return toFull.roundToInt() to toNew.roundToInt()
}

/** The moon drawn as seen: the lit part on the right while waxing, on the left while waning. */
@Composable
private fun MoonDisc(i: MoonPhase.Info, modifier: Modifier) {
    val lit = Color(0xFFE6E9F0)
    val dark = Color(0xFF2A3142)
    Canvas(modifier) {
        val r = size.minDimension / 2f
        val c = Offset(size.width / 2f, size.height / 2f)
        drawCircle(dark, r, c)
        val box = Size(2 * r, 2 * r)
        val tl = Offset(c.x - r, c.y - r)
        // Lit half: right half while waxing, left half while waning.
        drawArc(lit, if (i.waxing) -90f else 90f, 180f, true, tl, box)
        // The terminator: an ellipse that hides part of the lit half (crescent) or lights part of the dark half (gibbous).
        val k = cos(2 * PI * i.fraction).toFloat()
        val w = r * abs(k)
        if (w > 0.5f) drawOval(if (k > 0) dark else lit, Offset(c.x - w, c.y - r), Size(2 * w, 2 * r))
        drawCircle(Color.White.copy(alpha = 0.18f), r, c, style = Stroke(1.dp.toPx()))
    }
}

/**
 * The sun's path over the day, like iOS: a curve crossing the horizon at sunrise and sunset, brighter above it, with
 * a dot where the sun is now (today only).
 */
@Composable
private fun SunArc(rise: LocalDateTime, set: LocalDateTime, now: LocalDateTime?, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val light = colors.background.luminance() > 0.5f
    val sunColor = if (light) Color(0xFFB57600) else Color(0xFFFFD477)
    val faint = colors.onSurfaceVariant.copy(alpha = 0.35f)
    val horizonColor = colors.onSurfaceVariant.copy(alpha = 0.5f)
    val dotFill = colors.surfaceContainerHigh
    Canvas(modifier) {
        val day = rise.toLocalDate()
        fun min(t: LocalDateTime) = Duration.between(day.atStartOfDay(), t).toMinutes().toFloat()
        val r = min(rise)
        val s = min(set)
        if (s <= r) return@Canvas
        val noon = (r + s) / 2f
        val half = s - r
        val horizon = size.height * 0.62f
        val amp = size.height * 0.5f
        fun x(m: Float) = size.width * (m / 1440f)
        fun y(m: Float) = horizon - amp * cos(PI * (m - noon) / half).toFloat() * 0.9f
        val below = Path()
        val above = Path()
        var aboveStarted = false
        for (step in 0..144) {
            val m = step * 10f
            if (step == 0) below.moveTo(x(m), y(m)) else below.lineTo(x(m), y(m))
            if (m in r..s) {
                if (!aboveStarted) { above.moveTo(x(r), horizon); aboveStarted = true }
                above.lineTo(x(m), y(m))
            }
        }
        if (aboveStarted) above.lineTo(x(s), horizon)
        drawPath(below, faint, style = Stroke(2.dp.toPx()))
        if (aboveStarted) {
            drawPath(above, Brush.verticalGradient(listOf(sunColor.copy(alpha = 0.35f), sunColor.copy(alpha = 0.02f)), startY = horizon - amp, endY = horizon))
            drawPath(above, sunColor, style = Stroke(3.dp.toPx()))
        }
        drawLine(horizonColor, Offset(0f, horizon), Offset(size.width, horizon), 1.dp.toPx())
        if (now != null && now.toLocalDate() == day) {
            val m = min(now)
            val p = Offset(x(m), y(m))
            val up = m in r..s
            drawCircle(if (up) sunColor else dotFill, 6.dp.toPx(), p)
            drawCircle(if (up) Color.White.copy(alpha = 0.8f) else horizonColor, 6.dp.toPx(), p, style = Stroke(2.dp.toPx()))
        }
    }
}

/**
 * Everything under the day's headline: the sun and moon cards, then the detail boxes. Boxes that need "right now"
 * figures (feels like, humidity, wind now) only appear on today.
 */
@Composable
internal fun DayCards(w: Weather, d: DayForecast?, day: LocalDate, isToday: Boolean, use24h: Boolean, tiles: TileSize) {
    val speed = if (w.fahrenheit) "mph" else "km/h"
    val moon = remember(day) { MoonPhase.on(day) }
    val nowTime = if (isToday) LocalDateTime.now() else null
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cols = if (maxWidth > 720.dp) 3 else 2
        val big = buildList<@Composable (Modifier) -> Unit> {
            val rise = d?.sunrise
            val set = d?.sunset
            if (rise != null && set != null) add { m ->
                val next = if (nowTime != null && nowTime.isAfter(rise) && nowTime.isBefore(set)) "Sunset" to set
                    else if (nowTime != null && !nowTime.isBefore(set)) "Sunset" to set else "Sunrise" to rise
                InfoCard(next.first, tiles, m) {
                    BigValue(hm(next.second, use24h), tiles)
                    SunArc(rise, set, nowTime, Modifier.fillMaxWidth().height(64.dp))
                    Note(if (next.first == "Sunrise") "Sunset: ${hm(set, use24h)}" else "Sunrise: ${hm(rise, use24h)}")
                    daylightText(rise, set)?.let { Note("Daylight: $it") }
                }
            }
            add { m ->
                InfoCard(moon.name, tiles, m) {
                    val (toFull, toNew) = moonCountdown(moon)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            MoonRow("Illumination", "${moon.illumination}%")
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            MoonRow("Next full moon", if (toFull == 0) "Tonight" else "$toFull days")
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            MoonRow("Next new moon", if (toNew == 0) "Tonight" else "$toNew days")
                        }
                        MoonDisc(moon, Modifier.size(76.dp))
                    }
                }
            }
        }
        val small = buildList<@Composable (Modifier) -> Unit> {
            if (isToday && !w.feelsLike.isNaN()) add { m ->
                InfoCard("Feels like", tiles, m) {
                    BigValue("${w.feelsLike.roundToInt()}\u00B0", tiles)
                    Spacer(Modifier.weight(1f))
                    val diff = w.feelsLike - w.temp
                    Note(when {
                        diff <= -2 -> "Wind is making it feel cooler."
                        diff >= 2 -> "Humidity is making it feel warmer."
                        else -> "Similar to the actual temperature."
                    })
                }
            }
            if (d != null) add { m ->
                InfoCard("Precipitation", tiles, m) {
                    val amt = WeatherRepository.amountText(d.precipAmount, w.fahrenheit)
                    BigValue(if (amt.isNotEmpty()) amt else "${d.precipPct}%", tiles)
                    Text(if (isToday) "Today" else "This day", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.weight(1f))
                    val next = w.days.firstOrNull { it.date.isAfter(day) && WeatherRepository.rainWorthShowing(it.precipPct, it.precipAmount, w.fahrenheit) }
                    Note(when {
                        amt.isNotEmpty() && d.precipPct > 0 -> "${d.precipPct}% chance. " + (next?.let { "Next expected ${it.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())}." } ?: "")
                        next != null -> "Next expected ${next.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())}."
                        else -> "None expected in the forecast."
                    })
                }
            }
            if (isToday && w.humidity > 0) add { m ->
                InfoCard("Humidity", tiles, m) {
                    BigValue("${w.humidity}%", tiles)
                    Spacer(Modifier.weight(1f))
                    dewPoint(w.temp, w.humidity, w.fahrenheit)?.let { Note("The dew point is ${it.roundToInt()}\u00B0 right now.") }
                }
            }
            if (d != null && d.uvMax > 0) add { m ->
                InfoCard("UV index", tiles, m) {
                    BigValue(String.format(Locale.US, "%.0f", d.uvMax), tiles)
                    Text(uvWord(d.uvMax), style = MaterialTheme.typography.titleSmall)
                    UvBar(d.uvMax)
                }
            }
            if ((isToday && w.wind > 0) || (d != null && d.windMax > 0)) add { m ->
                InfoCard("Wind", tiles, m) {
                    if (isToday && w.wind > 0) {
                        BigValue("${w.wind.roundToInt()} $speed", tiles)
                        Text("Now", style = MaterialTheme.typography.titleSmall)
                    } else BigValue("${d!!.windMax.roundToInt()} $speed", tiles)
                    Spacer(Modifier.weight(1f))
                    if (d != null && d.windMax > 0) Note(if (isToday && w.wind > 0) "Up to ${d.windMax.roundToInt()} $speed today." else "Strongest wind of the day.")
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            CardGrid(big, 2)
            if (small.isNotEmpty()) CardGrid(small, cols)
        }
    }
}

@Composable
private fun MoonRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End, maxLines = 1)
    }
}

/** The UV scale as a green-to-purple bar with a dot at the day's maximum. */
@Composable
private fun UvBar(uv: Double) {
    val ring = MaterialTheme.colorScheme.surfaceContainerHigh
    Canvas(Modifier.fillMaxWidth().height(10.dp)) {
        val h = size.height * 0.5f
        val y = size.height / 2f
        drawLine(Brush.horizontalGradient(listOf(Color(0xFF4CAF50), Color(0xFFFFEB3B), Color(0xFFFF9800), Color(0xFFF44336), Color(0xFF9C27B0))),
            Offset(0f, y), Offset(size.width, y), h, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        val x = (size.width * (uv / 11.0).coerceIn(0.0, 1.0)).toFloat()
        drawCircle(Color.White, size.height / 2f, Offset(x.coerceIn(size.height / 2f, size.width - size.height / 2f), y))
        drawCircle(ring, size.height / 2f, Offset(x.coerceIn(size.height / 2f, size.width - size.height / 2f), y), style = Stroke(1.5f))
    }
}
