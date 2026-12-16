@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package app.camdeck.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle as UiTextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.camdeck.data.AppSettings
import app.camdeck.info.HourForecast
import app.camdeck.info.MoonPhase
import app.camdeck.info.Weather
import app.camdeck.info.WeatherRepository
import app.camdeck.info.WeatherRules
import app.camdeck.util.SunCalc
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/** How big the weather detail boxes (rain, wind, sunrise ...) are drawn. Kept on the tablet between openings. */
internal enum class TileSize(val label: String, val pad: Dp, val widthScale: Float) {
    SMALL("Small", 6.dp, 0.8f), MEDIUM("Medium", 10.dp, 1f), LARGE("Large", 14.dp, 1.3f);

    @Composable fun labelStyle(): UiTextStyle = when (this) {
        SMALL -> MaterialTheme.typography.labelSmall
        MEDIUM -> MaterialTheme.typography.labelMedium
        LARGE -> MaterialTheme.typography.labelLarge
    }
    @Composable fun valueStyle(): UiTextStyle = when (this) {
        SMALL -> MaterialTheme.typography.titleSmall
        MEDIUM -> MaterialTheme.typography.titleMedium
        LARGE -> MaterialTheme.typography.headlineSmall
    }
}

/** What the day view shows: the graphs, the hourly strip, or both. */
internal enum class DayLayout(val label: String) { GRAPHS("Graphs"), LIST("Hourly"), BOTH("Both") }

/** Which graphs the day view draws. */
internal enum class DayCharts(val label: String) { TEMP("Temperature"), RAIN("Rain"), BOTH("Both") }

/** A choice saved on the tablet (its own small preferences file, so it never touches the main settings). */
@Composable
internal fun <T : Enum<T>> rememberWeatherChoice(key: String, default: T, values: Array<T>): MutableState<T> {
    val context = LocalContext.current
    val sp = remember { context.getSharedPreferences("weather_view", Context.MODE_PRIVATE) }
    val state = remember(key) { mutableStateOf(values.firstOrNull { it.name == sp.getString(key, null) } ?: default) }
    LaunchedEffect(key, state.value) { sp.edit().putString(key, state.value.name).apply() }
    return state
}

/** A titled row of chips; one is selected. Scrolls sideways when it doesn't fit. */
@Composable
internal fun <T> OptionChips(title: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.widthIn(min = 96.dp))
        options.forEach { (v, l) -> FilterChip(selected = v == selected, onClick = { onSelect(v) }, label = { Text(l) }) }
    }
}

@Composable
internal fun TileSizeChips(size: TileSize, onSelect: (TileSize) -> Unit) =
    OptionChips("Detail boxes", TileSize.entries.map { it to it.label }, size, onSelect)

private fun minuteOfDay(t: LocalDateTime) = t.hour * 60 + t.minute

private fun axisLabel(hour: Int, use24h: Boolean): String = when {
    use24h -> String.format(Locale.US, "%02d:00", hour)
    hour == 0 -> "12AM"
    hour == 12 -> "12PM"
    hour < 12 -> "${hour}AM"
    else -> "${hour - 12}PM"
}

/**
 * The row of days across the top (like the iOS weather "Conditions" view). Tap a day to show it.
 * Dec 16: each day is named in words for TalkBack ("Show the weather for Wednesday, December 16"; it said the date as 2026-12-16) and the chosen
 * day is marked as selected (before, only its color said which one it was).
 */
@Composable
internal fun WeatherDayStrip(days: List<LocalDate>, selected: LocalDate, onSelect: (LocalDate) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val spoken = remember { DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.getDefault()) }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        days.forEach { d ->
            val on = d == selected
            Column(
                Modifier.widthIn(min = 48.dp).clip(MaterialTheme.shapes.medium)
                    .clickable(role = Role.Button, onClickLabel = "Show the weather for " + d.format(spoken)) { onSelect(d) }
                    .semantics { this.selected = on }
                    .padding(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(d.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()), style = type.labelMedium, color = colors.onSurfaceVariant)
                Box(Modifier.size(38.dp).clip(CircleShape).background(if (on) colors.primary else Color.Transparent), contentAlignment = Alignment.Center) {
                    Text("${d.dayOfMonth}", style = type.titleMedium, color = if (on) colors.onPrimary else colors.onSurface,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
    }
}

/**
 * One of the day's figures (rain, sunrise, moon ...) as a small rounded chip, shown beside the condition at the top of the day view.
 * "Detail boxes" in View makes the text a step smaller or larger; the chip stays compact either way.
 */
@Composable
private fun DayChip(label: String, value: String, size: TileSize) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val valueStyle = when (size) {
        TileSize.SMALL -> type.labelMedium
        TileSize.MEDIUM -> type.labelLarge
        TileSize.LARGE -> type.titleSmall
    }
    Column(
        Modifier.clip(MaterialTheme.shapes.small).background(colors.surfaceContainerHighest)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(label, style = type.labelSmall, color = colors.onSurfaceVariant, maxLines = 1)
        Text(value, style = valueStyle, fontWeight = FontWeight.SemiBold, color = colors.onSurface, maxLines = 1)
    }
}

/**
 * The day's temperature as a filled line graph across the whole day (midnight to midnight), with hour icons above it,
 * a temperature scale on the right, time labels below and the high (H) and low (L) marked. Hours the forecast no
 * longer has (earlier today) are left empty. Dec 16: the graph says its low and high out loud (it was a picture only).
 */
@Composable
internal fun DayTempChart(hours: List<HourForecast>, use24h: Boolean, modifier: Modifier = Modifier) {
    if (hours.size < 2) return
    val colors = MaterialTheme.colorScheme
    val light = colors.background.luminance() > 0.5f
    val lineColor = if (light) Color(0xFF0277BD) else Color(0xFF7FD8FF)
    val sun = if (light) Color(0xFF795000) else Color(0xFFFFD477)
    val rain = if (light) Color(0xFF005A75) else Color(0xFF8EE6FF)
    val gridColor = colors.outlineVariant.copy(alpha = 0.6f)
    val labelColor = colors.onSurfaceVariant
    val dotFill = colors.surfaceContainer
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = labelColor)
    val markStyle = MaterialTheme.typography.labelMedium.copy(color = colors.onSurface, fontWeight = FontWeight.SemiBold)
    val lo = hours.minOf { it.temp }
    val hi = hours.maxOf { it.temp }
    val yMin = floor((lo - 2) / 4.0) * 4
    val yMax = max(yMin + 8, ceil((hi + 2) / 4.0) * 4)
    val axisW = 44.dp
    Column(modifier) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(26.dp)) {
            val plotW = (maxWidth - axisW).coerceAtLeast(20.dp)
            hours.filter { it.time.hour % 2 == 0 }.forEach { h ->
                val f = minuteOfDay(h.time) / 1440f
                val x = (plotW * f).coerceIn(0.dp, plotW - 20.dp)
                WeatherGlyph(h.code, h.isDay, Modifier.offset(x = x).size(20.dp), labelColor, celestial = sun, precipitation = rain)
            }
        }
        Canvas(Modifier.fillMaxWidth().height(200.dp).semantics {
            contentDescription = "Temperature graph for the day: low ${lo.roundToInt()}\u00B0, high ${hi.roundToInt()}\u00B0"
        }) {
            val axis = axisW.toPx()
            val bottom = 18.dp.toPx()
            val top = 16.dp.toPx()
            val pw = size.width - axis
            val ph = size.height - bottom - top
            fun x(t: LocalDateTime) = pw * minuteOfDay(t) / 1440f
            fun y(v: Double) = top + ph * (1f - ((v - yMin) / (yMax - yMin)).toFloat())
            for (i in 0..4) {
                val v = yMin + (yMax - yMin) * i / 4
                val yy = y(v)
                drawLine(gridColor, Offset(0f, yy), Offset(pw, yy), 1f)
                val tl = measurer.measure("${v.roundToInt()}\u00B0", labelStyle)
                drawText(tl, topLeft = Offset(pw + 6.dp.toPx(), yy - tl.size.height / 2f))
            }
            for (hr in listOf(0, 6, 12, 18)) {
                val xx = pw * hr * 60 / 1440f
                drawLine(gridColor, Offset(xx, top), Offset(xx, top + ph), 1f)
                val tl = measurer.measure(axisLabel(hr, use24h), labelStyle)
                drawText(tl, topLeft = Offset(xx + 4.dp.toPx(), top + ph + 2.dp.toPx()))
            }
            drawLine(gridColor, Offset(pw, top), Offset(pw, top + ph), 1f)
            val pts = hours.map { Offset(x(it.time), y(it.temp)) }
            val path = Path().apply {
                moveTo(pts[0].x, pts[0].y)
                for (i in 1 until pts.size) {
                    val p0 = pts[i - 1]
                    val p1 = pts[i]
                    val mx = (p0.x + p1.x) / 2f
                    cubicTo(mx, p0.y, mx, p1.y, p1.x, p1.y)
                }
            }
            val area = Path().apply {
                addPath(path)
                lineTo(pts.last().x, top + ph)
                lineTo(pts.first().x, top + ph)
                close()
            }
            drawPath(area, Brush.verticalGradient(listOf(lineColor.copy(alpha = 0.45f), lineColor.copy(alpha = 0.06f)), startY = top, endY = top + ph))
            drawPath(path, lineColor, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            val hiIdx = hours.indices.maxBy { hours[it].temp }
            val loIdx = hours.indices.minBy { hours[it].temp }
            val marks = if (hours[hiIdx].temp == hours[loIdx].temp) listOf(hiIdx to "H") else listOf(hiIdx to "H", loIdx to "L")
            for ((idx, label) in marks) {
                val p = pts[idx]
                drawCircle(dotFill, 5.dp.toPx(), p)
                drawCircle(lineColor, 5.dp.toPx(), p, style = Stroke(2.dp.toPx()))
                val tl = measurer.measure(label, markStyle)
                val ty = if (label == "H") p.y - tl.size.height - 6.dp.toPx() else p.y + 6.dp.toPx()
                drawText(tl, topLeft = Offset(
                    (p.x - tl.size.width / 2f).coerceIn(0f, max(0f, pw - tl.size.width)),
                    ty.coerceIn(0f, max(0f, size.height - tl.size.height))
                ))
            }
        }
    }
}

/** Chance of rain for each hour as bars across the day, on a 0-100% scale. Dec 16: the graph says its highest chance out loud. */
@Composable
internal fun DayRainChart(hours: List<HourForecast>, use24h: Boolean, modifier: Modifier = Modifier) {
    if (hours.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val light = colors.background.luminance() > 0.5f
    val rain = if (light) Color(0xFF0277BD) else Color(0xFF7FD8FF)
    val gridColor = colors.outlineVariant.copy(alpha = 0.6f)
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = colors.onSurfaceVariant)
    val peak = hours.maxOf { it.precipPct }.coerceIn(0, 100)
    Canvas(modifier.fillMaxWidth().height(120.dp).semantics {
        contentDescription = if (peak <= 0) "Chance of rain graph for the day: no rain expected" else "Chance of rain graph for the day: highest chance $peak%"
    }) {
        val axis = 44.dp.toPx()
        val bottom = 18.dp.toPx()
        val top = 6.dp.toPx()
        val pw = size.width - axis
        val ph = size.height - bottom - top
        for (pct in listOf(0, 50, 100)) {
            val yy = top + ph * (1f - pct / 100f)
            drawLine(gridColor, Offset(0f, yy), Offset(pw, yy), 1f)
            val tl = measurer.measure("$pct%", labelStyle)
            drawText(tl, topLeft = Offset(pw + 6.dp.toPx(), yy - tl.size.height / 2f))
        }
        for (hr in listOf(0, 6, 12, 18)) {
            val xx = pw * hr * 60 / 1440f
            drawLine(gridColor, Offset(xx, top), Offset(xx, top + ph), 1f)
            val tl = measurer.measure(axisLabel(hr, use24h), labelStyle)
            drawText(tl, topLeft = Offset(xx + 4.dp.toPx(), top + ph + 2.dp.toPx()))
        }
        val slot = pw / 24f
        val bw = slot * 0.6f
        hours.forEach { h ->
            if (h.precipPct <= 0) return@forEach
            val bh = ph * (h.precipPct.coerceIn(0, 100) / 100f)
            val bx = pw * minuteOfDay(h.time) / 1440f + (slot - bw) / 2f
            drawRoundRect(rain, topLeft = Offset(bx, top + ph - bh), size = Size(bw, bh), cornerRadius = CornerRadius(2.dp.toPx()))
        }
    }
}

/**
 * One day of the forecast, opened by tapping a day: like the iOS weather "Conditions" view. A strip of days on top
 * switches between them without closing. "View" (top right) lets the user choose graphs, the hourly strip or both,
 * which graphs, and how big the detail boxes are; the choices are kept on the tablet.
 *
 * Dec 13 (owner, with iOS screenshots): the hours are a sideways strip ([HourlyStrip]) instead of a long list. The
 * iOS-style sun / moon / detail boxes live on the first weather page ([WeatherTodayRow]), not here.
 *
 * Dec 14: for today the big temperature and icon are now's, so the words under them are now's too (they were the day's, so a sun
 * could sit next to "Light rain"). Snow shows its depth; the chance for today is for the hours left.
 *
 * Dec 15 (owner): the day's figures are small chips beside the condition instead of big tiles further down ([DayChip]), wrapping
 * onto a second line when they don't fit. Sunrise, sunset and daylight are worked out on the tablet ([SunCalc]) for any day the
 * source gives none for (the Weather Service gives none at all), so every day of the strip shows them.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DayConditionsDialog(s: AppSettings, w: Weather, startDay: LocalDate, onDismiss: () -> Unit) {
    var day by remember { mutableStateOf(startDay) }
    var showOptions by remember { mutableStateOf(false) }
    var layout by rememberWeatherChoice("dayLayout", DayLayout.BOTH, DayLayout.entries.toTypedArray())
    var charts by rememberWeatherChoice("dayCharts", DayCharts.BOTH, DayCharts.entries.toTypedArray())
    var tiles by rememberWeatherChoice("tileSize", TileSize.MEDIUM, TileSize.entries.toTypedArray())
    val d = w.days.firstOrNull { it.date == day }
    val hours = remember(w, day) { w.hours.filter { it.time.toLocalDate() == day }.sortedBy { it.time } }
    val isToday = day == LocalDate.now()
    val moon = remember(day) { MoonPhase.on(day) }
    val speed = if (w.fahrenheit) "mph" else "km/h"
    val lat = s.weatherLat
    val lon = s.weatherLon
    // The source's own times when it has them, else worked out on the tablet for the town.
    val rise = remember(d, day, lat, lon) {
        d?.sunrise ?: if (lat != null && lon != null) runCatching { SunCalc.sunrise(day, lat, lon) }.getOrNull() else null
    }
    val set = remember(d, day, lat, lon) {
        d?.sunset ?: if (lat != null && lon != null) runCatching { SunCalc.sunset(day, lat, lon) }.getOrNull() else null
    }
    val sub = day.format(DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy", Locale.getDefault()))
    DetailDialog(TextArea.FORECAST, "Conditions", sub, onDismiss, actions = {
        FilterChip(selected = showOptions, onClick = { showOptions = !showOptions }, label = { Text("View") })
    }) {
        val colors = MaterialTheme.colorScheme
        val type = MaterialTheme.typography
        val light = colors.background.luminance() > 0.5f
        val sun = if (light) Color(0xFF795000) else Color(0xFFFFD477)
        val rain = if (light) Color(0xFF005A75) else Color(0xFF8EE6FF)
        val showGraphs = layout != DayLayout.LIST
        val showList = layout != DayLayout.GRAPHS
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (showOptions) ForecastSection("View") {
                OptionChips("Show", DayLayout.entries.map { it to it.label }, layout) { layout = it }
                if (showGraphs) OptionChips("Graphs", DayCharts.entries.map { it to it.label }, charts) { charts = it }
                TileSizeChips(tiles) { tiles = it }
            }
            WeatherDayStrip(w.days.map { it.date }, day) { day = it }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                val big = if (isToday) w.temp else d?.max
                if (big != null) Text("${big.roundToInt()}\u00B0", style = type.displaySmall, fontWeight = FontWeight.SemiBold)
                if (d != null) WeatherGlyph(if (isToday) w.code else d.code, if (isToday) w.isDay else true, Modifier.size(36.dp),
                    colors.onSurfaceVariant, describe = false, celestial = sun, precipitation = rain)
                if (d != null) Column {
                    Text(if (isToday) w.condText.ifBlank { WeatherRepository.describe(w.code, w.isDay).second } else WeatherRepository.describe(d.code).second,
                        style = type.titleSmall)
                    Text("H:${d.max.roundToInt()}\u00B0  L:${d.min.roundToInt()}\u00B0", color = colors.onSurfaceVariant, style = type.bodyMedium)
                }
                if (d != null) {
                    val chips = buildList {
                        add((if (isToday) "Rain, rest of today" else "Precipitation") to withAmount(d.precipPct, d.precipAmount, w.fahrenheit))
                        if (WeatherRules.snowWorthShowing(d.snow, w.fahrenheit)) add("Snow" to WeatherRules.snowText(d.snow, w.fahrenheit))
                        if (d.windMax > 0) add("Wind up to" to "${d.windMax.roundToInt()} $speed")
                        if (d.uvMax > 0) add("UV max" to String.format(Locale.US, "%.0f", d.uvMax))
                        rise?.let { add("Sunrise" to hm(it, s.use24h)) }
                        set?.let { add("Sunset" to hm(it, s.use24h)) }
                        daylightText(rise, set)?.let { add("Daylight" to it) }
                        add("Moon" to MoonPhase.label(moon))
                    }
                    FlowRow(
                        Modifier.weight(1f).padding(start = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        chips.forEach { (label, value) -> DayChip(label, value, tiles) }
                    }
                }
            }
            val noHours = when {
                w.source.startsWith("Google") -> "Google gives hourly weather for the next 24 hours only. The day's figures are above."
                else -> "Hourly weather isn't available this far ahead yet. The day's figures are above."
            }
            if (hours.isEmpty()) Text(noHours, color = colors.onSurfaceVariant, style = type.bodyMedium, modifier = Modifier.padding(horizontal = 4.dp))
            if (showList && hours.isNotEmpty()) ForecastSection("Hour by hour") { HourlyStrip(hours, d, s.use24h, isToday) }
            if (showGraphs && charts != DayCharts.RAIN && hours.size >= 2) ForecastSection("Temperature") {
                DayTempChart(hours, s.use24h)
                if (isToday) Text("Earlier hours of today aren't kept by the forecast.", color = colors.onSurfaceVariant, style = type.labelSmall)
            }
            if (showGraphs && charts != DayCharts.TEMP && hours.isNotEmpty()) ForecastSection("Chance of precipitation") {
                val chance = d?.precipPct ?: hours.maxOf { it.precipPct }
                Text(if (isToday) "Chance for the rest of today: $chance%" else "The day's chance: $chance%", color = colors.onSurfaceVariant, style = type.bodyMedium)
                DayRainChart(hours, s.use24h)
            }
        }
    }
}
