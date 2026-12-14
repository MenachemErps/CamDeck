package app.camdeck.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.camdeck.info.DayForecast
import app.camdeck.info.HourForecast
import app.camdeck.info.MoonPhase
import app.camdeck.info.Weather
import app.camdeck.info.WeatherRepository
import app.camdeck.info.WeatherRules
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
 * iOS-style weather pieces (owner, Dec 13, with iOS screenshots): the hours as a sideways strip, a sunrise / sunset
 * arc, a drawn moon, and small detail boxes (feels like, precipitation, humidity, UV, wind).
 *
 * Dec 13, later (owner): the sun, moon and detail boxes belong on the FIRST weather page, not under a day, and must sit
 * on ONE row because the tablet has little height. [WeatherTodayRow] lays them side by side: they share the full width
 * when they fit, and the row scrolls sideways when they don't. Only figures the forecast sources actually give are
 * shown: none gives pressure, visibility, wind direction or moonrise for every source, so those are left out.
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
 * Sunrise and sunset sit between the hours at their own minute, like iOS. With [now], the first hour is labelled Now (the first
 * hour, not the first item: a sunrise in the current hour sorts after it, but a sunset earlier in the hour... was taking the label).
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
    val firstHour = items.indexOfFirst { it is StripItem.Hour }
    val hasRain = hours.any { it.precipPct > 0 }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        items.forEachIndexed { i, item ->
            Column(Modifier.width(58.dp).padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when (item) {
                    is StripItem.Hour -> {
                        val h = item.h
                        Text(if (now && i == firstHour) "Now" else shortHour(h.time, use24h), style = type.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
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

/** A compact rounded box with a small capital heading, like the iOS weather boxes but short enough for one row. */
@Composable
private fun MiniCard(title: String, tiles: TileSize, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier, shape = MaterialTheme.shapes.large, color = colors.surfaceContainerHigh, contentColor = colors.onSurface) {
        Column(Modifier.padding(horizontal = tiles.pad + 2.dp, vertical = tiles.pad), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title.uppercase(Locale.getDefault()), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            content()
        }
    }
}

@Composable
private fun MiniValue(text: String, tiles: TileSize) {
    val style = when (tiles) {
        TileSize.SMALL -> MaterialTheme.typography.titleMedium
        TileSize.MEDIUM -> MaterialTheme.typography.titleLarge
        TileSize.LARGE -> MaterialTheme.typography.headlineSmall
    }
    Text(text, style = style, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun MiniNote(text: String, lines: Int = 1) =
    Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = lines, overflow = TextOverflow.Ellipsis)

/** One box of the row: the narrowest it may be drawn, and how to draw it into the given modifier. */
private class RowCard(val minWidth: Dp, val content: @Composable (Modifier) -> Unit)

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

/** Days until the next full and new moon. */
private fun moonCountdown(i: MoonPhase.Info): Pair<Int, Int> {
    val toFull = ((if (i.fraction < 0.5) 0.5 else 1.5) - i.fraction) * MoonPhase.SYNODIC_DAYS
    val toNew = (1.0 - i.fraction) * MoonPhase.SYNODIC_DAYS
    return toFull.roundToInt() to toNew.roundToInt()
}

private fun inDays(n: Int, what: String) = when (n) {
    0 -> "$what tonight"
    1 -> "$what in 1 day"
    else -> "$what in $n days"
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
            drawCircle(if (up) sunColor else dotFill, 5.dp.toPx(), p)
            drawCircle(if (up) Color.White.copy(alpha = 0.8f) else horizonColor, 5.dp.toPx(), p, style = Stroke(2.dp.toPx()))
        }
    }
}

/**
 * Today's sun, moon and detail boxes as ONE row under the banner on the first weather page. The sun and moon boxes are
 * wider (they carry a drawing); the rest are small. When all of them fit they share the width; on a narrower screen
 * (or with larger boxes chosen under "View") the row scrolls sideways instead of wrapping, so it never takes more
 * than one box of height.
 */
@Composable
internal fun WeatherTodayRow(w: Weather, use24h: Boolean, tiles: TileSize) {
    val day = LocalDate.now()
    val d = w.days.firstOrNull { it.date == day }
    val speed = if (w.fahrenheit) "mph" else "km/h"
    val moon = remember(day) { MoonPhase.on(day) }
    val now = LocalDateTime.now()
    val rise = d?.sunrise ?: w.sunrise
    val set = d?.sunset ?: w.sunset
    val tomorrowRise = w.days.firstOrNull { it.date == day.plusDays(1) }?.sunrise
    val k = tiles.widthScale * LocalDensity.current.fontScale.coerceAtLeast(1f)
    val small = 118.dp * k
    val cards = buildList {
        if (rise != null && set != null) add(RowCard(200.dp * k) { m ->
            val (label, time) = when {
                now.isBefore(rise) -> "Sunrise" to rise
                now.isBefore(set) -> "Sunset" to set
                tomorrowRise != null -> "Sunrise" to tomorrowRise
                else -> "Sunset" to set
            }
            MiniCard(label, tiles, m) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        MiniValue(hm(time, use24h), tiles)
                        MiniNote(if (label == "Sunrise") "Sunset ${hm(set, use24h)}" else "Sunrise ${hm(rise, use24h)}")
                        daylightText(rise, set)?.let { MiniNote("$it daylight") }
                    }
                    SunArc(rise, set, now, Modifier.weight(1f).height(44.dp))
                }
            }
        })
        add(RowCard(190.dp * k) { m ->
            val (toFull, toNew) = moonCountdown(moon)
            MiniCard(moon.name, tiles, m) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        MiniValue("${moon.illumination}% lit", tiles)
                        MiniNote(inDays(toFull, "Full moon"))
                        MiniNote(inDays(toNew, "New moon"))
                    }
                    MoonDisc(moon, Modifier.size(46.dp))
                }
            }
        })
        if (!w.feelsLike.isNaN()) add(RowCard(small) { m ->
            MiniCard("Feels like", tiles, m) {
                MiniValue("${w.feelsLike.roundToInt()}\u00B0", tiles)
                val diff = w.feelsLike - w.temp
                MiniNote(when {
                    diff <= -2 -> "Wind makes it feel cooler"
                    diff >= 2 -> "Humidity makes it feel warmer"
                    else -> "About the same as the actual"
                }, lines = 2)
            }
        })
        if (d != null) add(RowCard(small) { m ->
            MiniCard("Precipitation", tiles, m) {
                // Snow is shown as the snow itself (the amount below is the melted water, about a tenth of it).
                val snow = if (WeatherRules.snowWorthShowing(d.snow, w.fahrenheit)) WeatherRules.snowText(d.snow, w.fahrenheit) else ""
                val amt = WeatherRepository.amountText(d.precipAmount, w.fahrenheit)
                MiniValue(when {
                    snow.isNotEmpty() -> "$snow snow"
                    amt.isNotEmpty() -> amt
                    else -> "${d.precipPct}%"
                }, tiles)
                val next = w.days.firstOrNull { it.date.isAfter(day) && WeatherRepository.rainWorthShowing(it.precipPct, it.precipAmount, w.fahrenheit) }
                MiniNote(when {
                    snow.isNotEmpty() || amt.isNotEmpty() -> "${d.precipPct}% chance today"
                    next != null -> "Next: ${next.date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())}"
                    else -> "None expected"
                }, lines = 2)
            }
        })
        if (w.humidity > 0) add(RowCard(small) { m ->
            MiniCard("Humidity", tiles, m) {
                MiniValue("${w.humidity}%", tiles)
                dewPoint(w.temp, w.humidity, w.fahrenheit)?.let { MiniNote("Dew point ${it.roundToInt()}\u00B0", lines = 2) }
            }
        })
        if (d != null && d.uvMax > 0) add(RowCard(small) { m ->
            MiniCard("UV index", tiles, m) {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MiniValue(String.format(Locale.US, "%.0f", d.uvMax), tiles)
                    Text(uvWord(d.uvMax), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(bottom = 3.dp))
                }
                Spacer(Modifier.height(4.dp))
                UvBar(d.uvMax)
            }
        })
        if (w.wind > 0 || (d != null && d.windMax > 0)) add(RowCard(small) { m ->
            MiniCard("Wind", tiles, m) {
                MiniValue("${w.wind.roundToInt()} $speed", tiles)
                // Open-Meteo gives the day's strongest wind, Google its strongest gust: "up to" fits both.
                if (d != null && d.windMax > 0) MiniNote("Up to ${d.windMax.roundToInt()} $speed today", lines = 2)
            }
        })
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = 8.dp
        val need = cards.fold(0.dp) { sum, c -> sum + c.minWidth } + gap * (cards.size - 1)
        if (maxWidth >= need) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                cards.forEach { c -> c.content(Modifier.weight(c.minWidth.value).fillMaxHeight()) }
            }
        } else {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(gap)) {
                cards.forEach { c -> c.content(Modifier.width(c.minWidth).fillMaxHeight()) }
            }
        }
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
