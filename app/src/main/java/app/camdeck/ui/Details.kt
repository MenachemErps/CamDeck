package app.camdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.camdeck.data.AppSettings
import app.camdeck.data.CustomEvent
import app.camdeck.data.Prefs
import app.camdeck.data.ZNames
import app.camdeck.info.CalEvent
import app.camdeck.info.CalendarRepository
import app.camdeck.info.DailyZmanim
import app.camdeck.info.HebcalMonth
import app.camdeck.info.HebrewDate
import app.camdeck.info.HolidayItem
import app.camdeck.info.MoonPhase
import app.camdeck.info.TorahBits
import app.camdeck.info.Weather
import app.camdeck.info.WeatherRepository
import app.camdeck.util.EventLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
private fun DetailDialog(area: TextArea, title: String, subtitle: String, onDismiss: () -> Unit,
    actions: (@Composable RowScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    ReturnWhenIdle(Prefs.current.homeReturnSec) { onDismiss() }
    DeckTextSize(area) {
        val colors = MaterialTheme.colorScheme
        Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxWidth(0.96f).fillMaxHeight(0.94f).trackTouches(), shape = MaterialTheme.shapes.extraLarge,
                color = colors.surface, contentColor = colors.onSurface) {
                BoxWithConstraints {
                    // Wide dialogs keep the actions (month arrows) in the title row; narrow ones put them on their own row.
                    val inline = maxWidth >= 560.dp
                    Column(Modifier.fillMaxSize().padding(12.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                                Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (subtitle.isNotBlank()) Text(subtitle, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (inline && actions != null) Row(verticalAlignment = Alignment.CenterVertically, content = actions)
                            IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Close $title") }
                        }
                        if (!inline && actions != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically, content = actions)
                        Spacer(Modifier.height(6.dp))
                        content()
                    }
                }
            }
        }
    }
}

private fun withAmount(pct: Int, amount: Double, fahrenheit: Boolean): String {
    val a = WeatherRepository.amountText(amount, fahrenheit)
    return "$pct%" + if (a.isNotEmpty()) " \u00B7 $a" else ""
}

/** "9 h 14 m" between sunrise and sunset, or null when either is missing. */
private fun daylightText(rise: LocalDateTime?, set: LocalDateTime?): String? {
    if (rise == null || set == null) return null
    val d = Duration.between(rise, set)
    if (d.isNegative || d.isZero) return null
    return "${d.toHours()} h ${d.toMinutes() % 60} m"
}

private data class ForecastColors(val sky: Color, val horizon: Color, val ink: Color, val muted: Color, val sun: Color, val rain: Color)

private fun forecastColors(code: Int, day: Boolean, light: Boolean): ForecastColors {
    val (sky, horizon) = when {
        !day -> if (light) 0xFFDCE8FF to 0xFFCBDDF7 else 0xFF14284A to 0xFF2A4272
        code in 95..99 -> if (light) 0xFFE3E8F0 to 0xFFD5DCE8 else 0xFF263040 to 0xFF3E4C61
        code in 71..77 || code in 85..86 -> if (light) 0xFFE5F5FF to 0xFFCFEBF5 else 0xFF15384E to 0xFF26516A
        code in 51..67 || code in 80..82 -> if (light) 0xFFCBF1EC to 0xFFBFE4FA else 0xFF124049 to 0xFF1E4F68
        code == 3 || code == 45 || code == 48 -> if (light) 0xFFE1EAFB to 0xFFD5E0F4 else 0xFF29384F to 0xFF3D4D69
        else -> if (light) 0xFFC9E9FF to 0xFFFFE6B1 else 0xFF123D69 to 0xFF315586
    }
    return if (light) ForecastColors(Color(sky), Color(horizon), Color(0xFF12253D), Color(0xFF344B65), Color(0xFF795000), Color(0xFF005A75))
    else ForecastColors(Color(sky), Color(horizon), Color(0xFFF6F8FF), Color(0xFFD1DDF3), Color(0xFFFFD477), Color(0xFF8EE6FF))
}

@Composable
private fun ForecastSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = colors.surfaceContainer,
        contentColor = colors.onSurface) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

/**
 * The weather numbers (rain, wind, humidity, sunrise, sunset ...) as small tiles on the sky banner. They are split
 * into lines of nearly equal length (5 tiles in 3 + 2), and the last line is padded so every tile has the same width.
 */
@Composable
private fun BannerStats(stats: List<Pair<String, String>>, columns: Int, fill: Color, ink: Color, muted: Color, modifier: Modifier) {
    val type = MaterialTheme.typography
    val lines = (stats.size + columns - 1) / columns
    val perLine = (stats.size + lines - 1) / lines
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        stats.chunked(perLine).forEach { line ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                line.forEach { (label, value) ->
                    Column(Modifier.weight(1f).fillMaxHeight().clip(MaterialTheme.shapes.medium).background(fill)
                        .padding(horizontal = 10.dp, vertical = 7.dp), verticalArrangement = Arrangement.Center) {
                        Text(label, color = muted, style = type.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(value, color = ink, style = type.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                repeat(perLine - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Equal-width tiles in balanced rows (3 + 2 rather than 4 + 1), for the detail sections. */
@Composable
private fun StatTiles(stats: List<Pair<String, String>>) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val font = LocalDensity.current.fontScale.coerceAtLeast(1f)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val maxCols = if (maxWidth >= 620.dp * font) 4 else if (maxWidth >= 250.dp * font) 2 else 1
        val rowCount = ((stats.size + maxCols - 1) / maxCols).coerceAtLeast(1)
        val count = ((stats.size + rowCount - 1) / rowCount).coerceAtLeast(1)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            stats.chunked(count).forEach { row ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { (label, value) ->
                        Surface(Modifier.weight(1f).fillMaxHeight(), shape = MaterialTheme.shapes.medium,
                            color = colors.secondaryContainer, contentColor = colors.onSecondaryContainer) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(label, style = type.labelMedium)
                                Text(value, style = type.titleMedium)
                            }
                        }
                    }
                    repeat(count - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
fun WeatherDetailDialog(s: AppSettings, w: Weather, onDismiss: () -> Unit) {
    val now = LocalDateTime.now()
    val date = now.toLocalDate()
    val today = w.days.firstOrNull { it.date == date }
    val speed = if (w.fahrenheit) "mph" else "km/h"
    val rainPct = WeatherRepository.rainChanceAhead(w)
    val rainAmt = WeatherRepository.rainAmountAhead(w)
    val updated = SimpleDateFormat(if (s.use24h) "HH:mm" else "h:mm a", Locale.US).format(Date(w.fetchedAt))
    val moon = remember(date) { MoonPhase.at(System.currentTimeMillis()) }
    var openDay by remember { mutableStateOf<LocalDate?>(null) }
    val stats = buildList {
        add("Rain, next 12 h" to withAmount(rainPct, rainAmt, w.fahrenheit))
        add("Wind" to "${w.wind.roundToInt()} $speed")
        if (w.humidity > 0) add("Humidity" to "${w.humidity}%")
        if (today != null && today.windMax > 0) add("Gusts today up to" to "${today.windMax.roundToInt()} $speed")
        if (today != null && today.uvMax > 0) add("UV index max" to String.format(Locale.US, "%.0f", today.uvMax))
        w.sunrise?.let { add("Sunrise" to hm(it, s.use24h)) }
        w.sunset?.let { add("Sunset" to hm(it, s.use24h)) }
        daylightText(w.sunrise, w.sunset)?.let { add("Daylight" to it) }
        add("Moon" to MoonPhase.label(moon))
    }
    DetailDialog(TextArea.FORECAST, s.weatherPlace.substringBefore(',').ifBlank { "Weather" }, "Updated $updated \u00B7 ${w.source}", onDismiss) {
        val colors = MaterialTheme.colorScheme
        val type = MaterialTheme.typography
        val font = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val light = colors.background.luminance() > 0.5f
        val c = remember(w.code, w.isDay, light) { forecastColors(w.code, w.isDay, light) }
        val sun = if (light) Color(0xFF795000) else Color(0xFFFFD477)
        val rain = if (light) Color(0xFF005A75) else Color(0xFF8EE6FF)
        val nowHour = now.withMinute(0).withSecond(0).withNano(0)
        val hours = w.hours.filter { !it.time.isBefore(nowHour) }.take(48)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            // On a wide dialog the weather numbers sit on the banner next to the temperature; narrower ones keep them in their own section.
            val statsOnBanner = maxWidth >= 640.dp * font
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BoxWithConstraints(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)
                    .background(Brush.horizontalGradient(listOf(c.sky, c.horizon))).padding(16.dp)) {
                    val narrow = maxWidth < 320.dp * font
                    @Composable fun Reading() {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            WeatherGlyph(w.code, w.isDay, Modifier.size(if (narrow) 32.dp else 48.dp), c.muted,
                                describe = false, celestial = c.sun, precipitation = c.rain)
                            Text("${w.temp.roundToInt()}\u00B0", color = c.ink, style = if (narrow) type.displaySmall else type.displayMedium,
                                fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                    @Composable fun Summary() {
                        Text(w.condText.ifBlank { WeatherRepository.describe(w.code, w.isDay).second }, color = c.ink, style = type.titleMedium)
                        Text("Feels like ${w.feelsLike.roundToInt()}\u00B0", color = c.muted, style = type.bodyMedium)
                        if (today != null) Text("High ${today.max.roundToInt()}\u00B0 \u00B7 Low ${today.min.roundToInt()}\u00B0", color = c.muted, style = type.bodyMedium)
                    }
                    if (narrow) Column(verticalArrangement = Arrangement.spacedBy(3.dp)) { Reading(); Summary() }
                    else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        Reading()
                        Column(Modifier.weight(if (statsOnBanner) 0.8f else 1f), verticalArrangement = Arrangement.spacedBy(3.dp)) { Summary() }
                        if (statsOnBanner) BannerStats(stats, if (stats.size >= 7) 4 else 3,
                            fill = if (light) Color.White.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.12f),
                            ink = c.ink, muted = c.muted, modifier = Modifier.weight(2.2f))
                    }
                }
                if (hours.isNotEmpty()) ForecastSection("Hourly forecast") {
                    val hasRain = hours.any { it.precipPct > 0 }
                    val hasAmount = hours.any { it.precipAmount > 0 }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        hours.forEach { h ->
                            val current = h.time == nowHour
                            val ink = if (current) c.ink else colors.onSurface
                            val muted = if (current) c.muted else colors.onSurfaceVariant
                            Column(Modifier.width(78.dp * font).clip(MaterialTheme.shapes.medium)
                                .background(if (current) c.horizon else Color.Transparent).padding(vertical = 5.dp),
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(h.time.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()), color = muted, style = type.labelSmall)
                                Text(if (current) "Now" else hm(h.time, s.use24h), color = ink, style = type.labelMedium, maxLines = 1)
                                WeatherGlyph(h.code, h.isDay, Modifier.size(24.dp), muted, celestial = sun, precipitation = rain)
                                Text("${h.temp.roundToInt()}\u00B0", color = ink, style = type.titleMedium, maxLines = 1)
                                if (hasRain) Text(if (h.precipPct > 0) "${h.precipPct}%" else " ", color = rain, style = type.labelSmall, maxLines = 1)
                                if (hasAmount) Text(if (h.precipAmount > 0) WeatherRepository.amountText(h.precipAmount, w.fahrenheit) else " ",
                                    color = muted, style = type.labelSmall, maxLines = 1)
                            }
                        }
                    }
                }
                if (w.days.isNotEmpty()) ForecastSection("Daily forecast \u00B7 tap a day for its hours") {
                    val min = w.days.minOf { it.min }
                    val span = (w.days.maxOf { it.max } - min).coerceAtLeast(1.0)
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        // On wide screens the day name gets a fixed column so the temperature bar fills the rest of the row.
                        val roomy = maxWidth >= 560.dp * font
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            w.days.forEachIndexed { index, d ->
                                if (index > 0) HorizontalDivider(color = colors.outlineVariant)
                                val dayName = if (d.date == date) "Today" else d.date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())
                                Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                                    .clickable(role = Role.Button, onClickLabel = "Show hourly weather for $dayName") { openDay = d.date }
                                    .padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    WeatherGlyph(d.code, true, Modifier.size(24.dp), colors.onSurfaceVariant, describe = false,
                                        celestial = sun, precipitation = rain)
                                    Column(if (roomy) Modifier.width(170.dp * font) else Modifier.weight(1f)) {
                                        Text(dayName, color = if (d.date == date) colors.primary else colors.onSurface, style = type.titleSmall)
                                        Text(WeatherRepository.describe(d.code).second, color = colors.onSurfaceVariant, style = type.bodySmall)
                                        if (d.precipPct > 0) Text("Rain ${withAmount(d.precipPct, d.precipAmount, w.fahrenheit)}", color = rain, style = type.labelSmall)
                                    }
                                    Column(Modifier.weight(if (roomy) 1f else 0.8f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("${d.min.roundToInt()}\u00B0", color = colors.onSurfaceVariant, style = type.labelLarge)
                                            Text("${d.max.roundToInt()}\u00B0", color = colors.onSurface, style = type.labelLarge)
                                        }
                                        Row(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(colors.surfaceContainerHighest)) {
                                            val start = ((d.min - min) / span).toFloat().coerceIn(0f, 0.98f)
                                            val length = ((d.max - d.min) / span).toFloat().coerceAtLeast(0.02f).coerceAtMost(1f - start)
                                            val end = 1f - start - length
                                            if (start > 0f) Spacer(Modifier.weight(start))
                                            Box(Modifier.weight(length).fillMaxHeight().clip(CircleShape).background(Brush.horizontalGradient(listOf(colors.primary, sun))))
                                            if (end > 0f) Spacer(Modifier.weight(end))
                                        }
                                    }
                                    Text("\u203A", color = colors.onSurfaceVariant, style = type.titleLarge)
                                }
                            }
                        }
                    }
                }
                if (!statsOnBanner) ForecastSection("Weather details") { StatTiles(stats) }
                Text(when {
                    w.source.startsWith("Google") -> "Weather data: Google"
                    w.source.startsWith("US National") -> "Weather data: US National Weather Service (weather.gov)"
                    else -> "Weather data: ${w.source} \u00B7 Open-Meteo.com (CC BY 4.0)"
                } + " \u00B7 Moon phase worked out on this tablet", color = colors.onSurfaceVariant, style = type.labelSmall)
            }
        }
    }
    openDay?.let { d -> DayHoursDialog(s, w, d) { openDay = null } }
}

/**
 * One day of the forecast, opened by tapping it in the daily list: that day's figures (rain, gusts, UV, sunrise,
 * sunset, daylight, moon) and its hours one under another, each with a small temperature bar against the day's range.
 * Hours that already passed today aren't shown (the forecast doesn't keep them). A day past the end of the source's
 * hourly forecast says so instead of showing an empty list.
 */
@Composable
private fun DayHoursDialog(s: AppSettings, w: Weather, day: LocalDate, onDismiss: () -> Unit) {
    val d = w.days.firstOrNull { it.date == day }
    val hours = w.hours.filter { it.time.toLocalDate() == day }
    val speed = if (w.fahrenheit) "mph" else "km/h"
    val title = if (day == LocalDate.now()) "Today" else day.format(DateTimeFormatter.ofPattern("EEEE, MMM d", Locale.getDefault()))
    val sub = d?.let { "${WeatherRepository.describe(it.code).second} \u00B7 High ${it.max.roundToInt()}\u00B0 \u00B7 Low ${it.min.roundToInt()}\u00B0" }.orEmpty()
    val moon = remember(day) { MoonPhase.on(day) }
    val stats = buildList {
        if (d != null) {
            if (d.precipPct > 0) add("Rain" to withAmount(d.precipPct, d.precipAmount, w.fahrenheit))
            if (d.windMax > 0) add("Gusts up to" to "${d.windMax.roundToInt()} $speed")
            if (d.uvMax > 0) add("UV index max" to String.format(Locale.US, "%.0f", d.uvMax))
            d.sunrise?.let { add("Sunrise" to hm(it, s.use24h)) }
            d.sunset?.let { add("Sunset" to hm(it, s.use24h)) }
            daylightText(d.sunrise, d.sunset)?.let { add("Daylight" to it) }
        }
        add("Moon tonight" to MoonPhase.label(moon))
    }
    DetailDialog(TextArea.FORECAST, title, sub, onDismiss) {
        val colors = MaterialTheme.colorScheme
        val type = MaterialTheme.typography
        val font = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val light = colors.background.luminance() > 0.5f
        val sun = if (light) Color(0xFF795000) else Color(0xFFFFD477)
        val rain = if (light) Color(0xFF005A75) else Color(0xFF8EE6FF)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ForecastSection("The day") { StatTiles(stats) }
            ForecastSection("Hour by hour") {
                if (hours.isEmpty()) {
                    Text(when {
                        w.source.startsWith("Google") -> "Google gives hourly weather for the next 24 hours only. The day's figures are above."
                        else -> "Hourly weather isn't available this far ahead yet. The day's figures are above."
                    }, color = colors.onSurfaceVariant, style = type.bodyMedium)
                } else {
                    val lo = hours.minOf { it.temp }
                    val span = (hours.maxOf { it.temp } - lo).coerceAtLeast(1.0)
                    val hasRain = hours.any { it.precipPct > 0 }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        hours.forEachIndexed { i, h ->
                            if (i > 0) HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(hm(h.time, s.use24h), style = type.labelLarge, maxLines = 1, modifier = Modifier.width(72.dp * font))
                                WeatherGlyph(h.code, h.isDay, Modifier.size(24.dp), colors.onSurfaceVariant, celestial = sun, precipitation = rain)
                                Text(WeatherRepository.describe(h.code, h.isDay).second, color = colors.onSurfaceVariant, style = type.bodySmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                if (hasRain) Text(if (h.precipPct > 0) "${h.precipPct}%" else "", color = rain, style = type.labelMedium,
                                    maxLines = 1, textAlign = TextAlign.End, modifier = Modifier.width(44.dp * font))
                                Row(Modifier.width(72.dp).height(6.dp).clip(CircleShape).background(colors.surfaceContainerHighest)) {
                                    val f = ((h.temp - lo) / span).toFloat().coerceIn(0.04f, 1f)
                                    Box(Modifier.weight(f).fillMaxHeight().clip(CircleShape).background(Brush.horizontalGradient(listOf(colors.primary, sun))))
                                    if (f < 1f) Spacer(Modifier.weight(1f - f))
                                }
                                Text("${h.temp.roundToInt()}\u00B0", style = type.titleMedium, maxLines = 1, textAlign = TextAlign.End,
                                    modifier = Modifier.width(44.dp * font))
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun itemTitle(h: HolidayItem, hebrew: Boolean) = if (hebrew && h.hebrew.isNotBlank()) h.hebrew else h.title
private fun itemColor(h: HolidayItem): Color = when (h.category) {
    "holiday" -> Palette.Accent2
    "roshchodesh" -> Palette.Accent
    "candles", "havdalah" -> Palette.Warn
    else -> Palette.TextDim
}
private fun evColor(ev: CalEvent) = Color(ev.color or 0xFF000000.toInt())
private fun onColor(bg: Color) = if (bg.luminance() > 0.179f) Color.Black else Color.White

@Composable
fun CalendarDetailDialog(s: AppSettings, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val today = LocalDate.now()
    val currentMonth = YearMonth.from(today)
    var shown by remember { mutableStateOf(currentMonth) }
    var selected by remember { mutableStateOf(today) }
    fun move(delta: Long) {
        shown = shown.plusMonths(delta)
        selected = shown.atDay(selected.dayOfMonth.coerceAtMost(shown.lengthOfMonth()))
    }
    LaunchedEffect(shown, s.weatherLat, s.weatherLon, s.candleMinutes) { HebcalMonth.load(shown, s) }
    val all by HebcalMonth.data.collectAsState()
    val items = all[shown.toString()].orEmpty()
    val byDate = remember(items) { items.groupBy { it.date } }
    val live by Prefs.settings.collectAsState()
    var events by remember(shown) { mutableStateOf<Map<LocalDate, List<CalEvent>>>(emptyMap()) }
    LaunchedEffect(shown, s.calendarIds, live.customEvents) { events = CalendarRepository.monthEvents(context, shown, s.calendarIds) }
    var editing by remember { mutableStateOf<Pair<CustomEvent?, LocalDate>?>(null) }
    var viewing by remember { mutableStateOf<Pair<CalEvent, LocalDate>?>(null) }
    var scanning by remember { mutableStateOf(false) }
    val title = shown.month.getDisplayName(TextStyle.FULL, Locale.getDefault()) + " " + shown.year
    val sub = if (s.hebrewDateHebrew) HebrewDate.monthRangeHebrew(shown) else HebrewDate.monthRange(shown)
    DetailDialog(TextArea.CALENDAR, title, sub, onDismiss, actions = {
        NavText("\u2039") { move(-1) }
        NavText("Today") { shown = currentMonth; selected = today }
        NavText("\u203A") { move(1) }
    }) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val font = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val wide = maxWidth >= 670.dp * font
            val threshold = with(LocalDensity.current) { 48.dp.toPx() }
            val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
            val onMove by rememberUpdatedState<(Long) -> Unit>({ move(it) })
            val cells = remember(shown) { buildCells(shown) }
            val swipe = Modifier.pointerInput(threshold, direction) {
                var drag = 0f
                detectHorizontalDragGestures(onDragStart = { drag = 0f }, onDragEnd = {
                    if (drag * direction < -threshold) onMove(1)
                    if (drag * direction > threshold) onMove(-1)
                }) { change, amount -> change.consume(); drag += amount }
            }
            @Composable fun Grid(modifier: Modifier) {
                Column(modifier.then(swipe)) {
                    Row(Modifier.fillMaxWidth()) {
                        (listOf(DayOfWeek.SUNDAY) + DayOfWeek.entries.filter { it != DayOfWeek.SUNDAY }).forEach { dow ->
                            Text(dow.getDisplayName(if (wide) TextStyle.SHORT else TextStyle.NARROW, Locale.getDefault()),
                                color = if (dow == DayOfWeek.SATURDAY) Palette.Accent else Palette.TextDim,
                                style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                        }
                    }
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        cells.chunked(7).forEach { week ->
                            Row(Modifier.fillMaxWidth().height((if (wide) 84.dp else 48.dp) * font)) {
                                week.forEach { cell ->
                                    Box(Modifier.weight(1f).fillMaxHeight().padding(1.dp)) {
                                        if (cell != null) BigDayCell(cell, today, selected, byDate[cell.date].orEmpty(), events[cell.date].orEmpty(), s, wide) { selected = cell.date }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            @Composable fun Schedule(modifier: Modifier) {
                DayDetails(selected, byDate[selected].orEmpty(), events[selected].orEmpty(), s, modifier,
                    onAdd = { editing = null to selected }, onScan = { scanning = true }, onOpen = { viewing = it to selected })
            }
            if (wide) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Grid(Modifier.weight(2.2f).fillMaxHeight())
                Schedule(Modifier.weight(1f).fillMaxHeight())
            } else Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Grid(Modifier.weight(1.15f).fillMaxWidth())
                Schedule(Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
    viewing?.let { (ev, day) -> EventDetailDialog(ev, day, s, onEdit = { c -> viewing = null; editing = c to day }) { viewing = null } }
    editing?.let { (ev, day) -> EventEditorDialog(ev, day, { editing = null }) }
    if (scanning) InviteScanDialog(selected) { scanning = false }
}

@Composable
private fun BigDayCell(cell: MonthCell, today: LocalDate, selected: LocalDate, holidays: List<HolidayItem>, events: List<CalEvent>,
    s: AppSettings, wide: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val isSelected = cell.date == selected
    val bg = when {
        isSelected -> colors.secondaryContainer
        holidays.any { it.major } -> colors.tertiaryContainer
        cell.date.dayOfWeek == DayOfWeek.SATURDAY -> colors.surfaceContainerHigh
        else -> colors.surfaceContainerLow
    }
    val heb = when {
        cell.hDay == 1 && s.hebrewLetters -> cell.hMonthHe
        cell.hDay == 1 -> cell.hMonth
        s.hebrewLetters -> HebrewDate.gematria(cell.hDay)
        else -> cell.hDay.toString()
    }
    val lines = holidays.filter { it.category != "candles" && it.category != "havdalah" }
    val sorted = events.sortedWith(compareBy({ !it.allDay }, { it.begin }))
    Column(Modifier.fillMaxSize().clip(MaterialTheme.shapes.small).background(bg)
        .then(if (isSelected) Modifier.border(1.5.dp, colors.primary, MaterialTheme.shapes.small) else Modifier)
        .semantics { this.selected = isSelected }
        .clickable(role = Role.Button, onClickLabel = "Show schedule for ${cell.date}", onClick = onClick).padding(horizontal = 3.dp, vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val isToday = cell.date == today
            Text(cell.date.dayOfMonth.toString(), color = if (isToday) colors.onPrimary else colors.onSurface,
                style = MaterialTheme.typography.labelMedium, modifier = Modifier.clip(CircleShape)
                    .background(if (isToday) colors.primary else Color.Transparent).padding(horizontal = 4.dp, vertical = 2.dp))
            if (wide) {
                Spacer(Modifier.weight(1f))
                Text(heb, color = colors.onSurfaceVariant, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (!wide) {
            Text(heb, color = colors.onSurfaceVariant, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                if (lines.isNotEmpty()) Dot(colors.tertiary)
                if (events.isNotEmpty()) Dot(colors.primary)
            }
        } else {
            val visibleHolidays = lines.take(3)
            val visibleEvents = sorted.take(3 - visibleHolidays.size)
            visibleHolidays.forEach { h -> Text(itemTitle(h, s.hebrewDateHebrew), color = itemColor(h), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            visibleEvents.forEach { ev ->
                val c = evColor(ev)
                if (ev.allDay) {
                    Text(ev.title, color = onColor(c), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraSmall).background(c).padding(horizontal = 3.dp),
                        style = bidiStyle())
                } else {
                    // The time keeps its own slot so a long Hebrew or mixed-direction title is cut at its end, not through the time.
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(timeText(ev.startTime(), s.use24h), color = colors.onSurfaceVariant, fontSize = 10.sp, maxLines = 1, softWrap = false)
                        Text(ev.title, color = colors.onSurface, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f), style = bidiStyle())
                    }
                }
            }
            val more = lines.size + events.size - visibleHolidays.size - visibleEvents.size
            if (more > 0) Text("+$more more", color = colors.onSurfaceVariant, fontSize = 9.sp, maxLines = 1)
        }
    }
}

@Composable
private fun DayDetails(day: LocalDate, holidays: List<HolidayItem>, events: List<CalEvent>, s: AppSettings, modifier: Modifier,
    onAdd: () -> Unit, onScan: () -> Unit, onOpen: (CalEvent) -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val today = LocalDate.now()
    val hebrewZ = s.zNames == ZNames.HEBREW
    val zst by DailyZmanim.state.collectAsState()
    val zDay = zst.days[day] ?: zst.day?.takeIf { it.date == day }
    var showZ by remember { mutableStateOf(false) }
    var zErr by remember(day) { mutableStateOf("") }
    var loading by remember(day) { mutableStateOf(false) }
    var fact by remember { mutableStateOf<LocalDate?>(null) }
    fact?.let { TorahBitDialog(TorahBits.Kind.FACT, it, false) { fact = null } }
    LaunchedEffect(day, showZ) {
        if (showZ && DailyZmanim.cached(day) == null) {
            loading = true
            zErr = ""
            try { DailyZmanim.dayFor(context, Prefs.current, day) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { zErr = e.message ?: e.javaClass.simpleName; EventLog.log("Zmanim", "Calendar look-up for $day failed: $zErr") }
            finally { loading = false }
        }
    }
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(day == today) {
        while (day == today) { now = LocalDateTime.now(); delay(30_000) }
    }
    val p = HebrewDate.partsOf(day)
    val heb = if (s.hebrewDateHebrew) "${HebrewDate.letters(p.day)} ${p.monthHe} ${HebrewDate.letters(p.year)}" else "${p.day} ${p.monthName} ${p.year}"
    Column(modifier.clip(MaterialTheme.shapes.large).background(colors.surfaceContainer).verticalScroll(rememberScrollState()).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(day.format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.getDefault())), style = type.titleMedium)
                Text(heb, color = colors.primary, style = type.bodySmall.merge(Bidi.style(heb)))
            }
            TorahChip("Fact", { fact = day })
        }
        FlowRowSimple(listOf<@Composable () -> Unit>(
            { FilterChip(selected = showZ, onClick = { showZ = !showZ }, label = { Text(if (hebrewZ) "\u05D6\u05DE\u05E0\u05D9\u05DD" else "Zmanim") }) },
            { TextButton(onClick = onScan) { InviteScanIcon(20.dp); Spacer(Modifier.width(4.dp)); Text("Scan") } },
            { TextButton(onClick = onAdd) { Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Text("Add event") } }
        ))
        if (showZ) {
            val have = zDay?.entries?.map { it.key }.orEmpty().toSet()
            val extra = holidays.mapNotNull { h ->
                val t = h.time ?: return@mapNotNull null
                when {
                    h.category == "candles" && "candles" !in have -> DailyZmanim.Entry("candles", "Candle lighting", "", t)
                    h.category == "havdalah" && "shabbosEnds" !in have -> DailyZmanim.Entry("shabbosEnds", "Shabbos/Yom Tov ends", "", t)
                    else -> null
                }
            }
            val entries = (zDay?.entries.orEmpty() + extra).sortedBy { it.time }
            if (entries.isEmpty()) Text(when { loading -> "Loading zmanim\u2026"; zErr.isNotBlank() -> "Couldn't load zmanim: $zErr"; else -> "No zmanim for this day." }, style = type.bodySmall)
            entries.forEach { e ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(DailyZmanim.label(e.key, hebrewZ, e), style = type.bodySmall.merge(bidiStyle()), modifier = Modifier.weight(1f))
                    Text(hm(e.time, s.use24h), style = type.labelMedium)
                }
            }
            if (zDay != null) Text(listOf(zDay.place, zDay.source).filter { it.isNotBlank() }.joinToString(" \u00B7 "), color = colors.onSurfaceVariant, style = type.labelSmall)
        }
        holidays.forEach { h -> Text(itemTitle(h, s.hebrewDateHebrew), color = itemColor(h), style = type.bodySmall.merge(bidiStyle())) }
        Text("Events", style = type.titleSmall)
        if (events.isEmpty()) Text(if (CalendarRepository.hasPermission(context)) "Nothing scheduled." else "Nothing added. Tablet calendar access is off.",
            color = colors.onSurfaceVariant, style = type.bodySmall)
        val sorted = events.sortedWith(compareBy({ !it.allDay }, { it.begin }))
        var nowDrawn = day != today
        sorted.forEach { ev ->
            val c = evColor(ev)
            val start = ev.startTime()
            val end = ev.endTime()
            if (!nowDrawn && !ev.allDay && start.isAfter(now)) {
                HorizontalDivider(color = colors.error, thickness = 2.dp)
                nowDrawn = true
            }
            val over = day == today && !ev.allDay && !end.isAfter(now)
            Surface(onClick = { onOpen(ev) }, modifier = Modifier.fillMaxWidth().alpha(if (over) 0.68f else 1f),
                shape = MaterialTheme.shapes.small, color = if (ev.allDay) c else colors.surfaceContainerHigh,
                contentColor = if (ev.allDay) onColor(c) else colors.onSurface) {
                Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                    Text(ev.title, style = type.bodyMedium.merge(bidiStyle()), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        color = if (!ev.allDay && ev.customId.isNotEmpty()) colors.error else LocalContentColor.current)
                    if (!ev.allDay) {
                        Text("${timeText(start, s.use24h)} \u2013 ${timeText(end, s.use24h)}", color = colors.onSurfaceVariant, style = type.labelSmall)
                        val sub = listOf(ev.location, ev.calendarName).filter { it.isNotBlank() }.joinToString(" \u00B7 ")
                        if (sub.isNotBlank()) Text(sub, color = colors.onSurfaceVariant, style = type.bodySmall.merge(bidiStyle()))
                        if (day == today && !start.isAfter(now) && end.isAfter(now)) Text("Happening now", color = Palette.Good, style = type.labelSmall)
                    }
                }
            }
        }
        if (!nowDrawn && sorted.any { !it.allDay }) HorizontalDivider(color = colors.error, thickness = 2.dp)
    }
}
