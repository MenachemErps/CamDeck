@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.camdeck.data.AppSettings
import app.camdeck.data.ClockPlacement
import app.camdeck.data.CustomEvent
import app.camdeck.data.ExtraPrefs
import app.camdeck.data.HebChange
import app.camdeck.data.LayoutMode
import app.camdeck.data.Placement
import app.camdeck.data.Prefs
import app.camdeck.data.WidgetSlot
import app.camdeck.info.CalEvent
import app.camdeck.info.CalendarRepository
import app.camdeck.info.DailyZmanim
import app.camdeck.info.HebcalMonth
import app.camdeck.info.HebrewDate
import app.camdeck.info.HolidayItem
import app.camdeck.info.Weather
import app.camdeck.info.WeatherAlert
import app.camdeck.info.WeatherRepository
import app.camdeck.info.WeatherRules
import app.camdeck.kiosk.CrashGuard
import app.camdeck.util.SunCalc
import kotlinx.coroutines.delay
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

sealed class PanelItem {
    data object Weather : PanelItem()
    data object Month : PanelItem()
    data object Agenda : PanelItem()
    data object Daily : PanelItem()
    data object Music : PanelItem()
    data object Photos : PanelItem()
    data class Widget(val slot: WidgetSlot) : PanelItem()
}

val PanelItem.sizeKey: String
    get() = when (this) {
        PanelItem.Weather -> "weather"
        PanelItem.Month -> "month"
        PanelItem.Agenda -> "agenda"
        PanelItem.Daily -> "zmanim"
        PanelItem.Music -> "music"
        PanelItem.Photos -> "photos"
        is PanelItem.Widget -> "w${slot.id}"
    }

val SIZED_CARDS = listOf("weather" to "Weather", "month" to "Month calendar", "agenda" to "Upcoming events",
    "zmanim" to "Zmanim card", "music" to "Music player", "photos" to "Photos (Immich)")

fun defaultWidth(key: String): Int = when (key) {
    "weather", "photos" -> 16
    "month", "music" -> 12
    else -> 10
}

fun panelItems(s: AppSettings, where: Placement): List<PanelItem> {
    val out = mutableListOf<PanelItem>()
    if (s.weatherPlacement == where) out += PanelItem.Weather
    if (s.monthPlacement == where) out += PanelItem.Month
    if (s.agendaPlacement == where) out += PanelItem.Agenda
    if (s.zPlacement == where) out += PanelItem.Daily
    if (ExtraPrefs.current.musicPlacement == where) out += PanelItem.Music
    if (ExtraPrefs.current.immichPlacement == where) out += PanelItem.Photos
    if (!CrashGuard.safeMode) s.widgets.filter { it.placement == where }.forEach { out += PanelItem.Widget(it) }
    return CardOrder.sort(out, s)
}

@Composable
fun SidePanel(activity: MainActivity, settings: AppSettings, items: List<PanelItem>, modifier: Modifier) {
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { item -> key(item.sizeKey) {
            val h = when (item) {
                is PanelItem.Widget -> 0
                PanelItem.Photos -> settings.cardHeights["photos"] ?: ExtraPrefs.current.immichCardDp.coerceIn(140, 600)
                else -> settings.cardHeights[item.sizeKey] ?: 0
            }
            val mod = if (h > 0) Modifier.fillMaxWidth().height(h.dp) else Modifier.fillMaxWidth()
            PanelItemView(activity, settings, item, compact = h > 0, modifier = mod)
        } }
    }
}

@Composable
fun Strip(activity: MainActivity, settings: AppSettings, items: List<PanelItem>, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        items.forEach { item -> key(item.sizeKey) {
            val w = (settings.cardWidths[item.sizeKey] ?: defaultWidth(item.sizeKey)).coerceIn(3, 50)
            PanelItemView(activity, settings, item, compact = true, modifier = Modifier.weight(w / 10f))
        } }
    }
}

@Composable
fun PanelItemView(activity: MainActivity, settings: AppSettings, item: PanelItem, compact: Boolean, modifier: Modifier) {
    when (item) {
        PanelItem.Weather -> WeatherCard(settings, modifier)
        PanelItem.Month -> MonthCalendarCard(settings, compact, modifier)
        PanelItem.Agenda -> AgendaCard(compact, modifier)
        PanelItem.Daily -> ZmanimCard(settings, modifier)
        PanelItem.Music -> MusicCard(compact, modifier)
        PanelItem.Photos -> ImmichCard(modifier.fillMaxHeight())
        is PanelItem.Widget -> WidgetCard(activity, settings, item.slot, compact, modifier)
    }
}

/** Tonal card: same surface and corner radius as the clock and weather tiles, no outline. */
@Composable
fun PanelCard(modifier: Modifier = Modifier, padding: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) {
    val shape = MaterialTheme.shapes.extraLarge
    Column(modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceContainer).padding(padding), content = content)
}

@Composable
private fun rememberNow(): Long {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(60_000L - value % 60_000L + 5)
        }
    }
    return now
}

/** Resolve Hebrew date rollover from today's zmanim, local solar calculation, or weather sunset. */
internal fun hebRolled(s: AppSettings, day: DailyZmanim.Day? = DailyZmanim.state.value.day): Boolean {
    val now = LocalDateTime.now()
    if (s.hebChange == HebChange.MIDNIGHT) return false
    val tzeis = s.hebChange == HebChange.TZEIS
    val key = if (tzeis) "tzeis" else "shkiah"
    day?.entries?.firstOrNull { it.key == key }?.time?.let { t ->
        if (t.toLocalDate() == now.toLocalDate()) return now.isAfter(t)
    }
    val lat = s.weatherLat
    val lon = s.weatherLon
    if (lat != null && lon != null) {
        val today = now.toLocalDate()
        val t = if (tzeis) SunCalc.tzeis(today, lat, lon) else SunCalc.sunset(today, lat, lon)
        if (t != null) return now.isAfter(t)
    }
    val sunset = WeatherRepository.state.value?.sunset ?: return false
    if (sunset.toLocalDate() != now.toLocalDate()) return false
    return now.isAfter(if (tzeis) sunset.plusMinutes(45) else sunset)
}

@Composable
fun ClockBar(s: AppSettings, updateReady: Boolean, setupIncomplete: Boolean, onOpenSettings: () -> Unit) {
    val weather by WeatherRepository.state.collectAsState()
    // The small weather icon here (shown while the weather tile is off) follows sunrise and sunset by the minute too.
    val tickNow = rememberNow()
    LaunchedEffect(tickNow) { WeatherRepository.tick() }
    val colors = MaterialTheme.colorScheme
    val sizes = ExtraPrefs.current.textSizes
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val narrow = maxWidth < 520.dp
        val clock = rememberGridClockContent(s, if (narrow) "EEE, MMM d" else "EEEE, MMM d")
        val timeSp = when {
            narrow -> 27f
            standardExpressive && maxWidth >= 700.dp && !s.showSeconds -> 40f
            else -> 38f
        }
        val timeWidth = maxWidth * if (narrow) 0.39f else 0.29f
        Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(colors.surfaceContainer)
            .padding(start = 2.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (narrow) 4.dp else 10.dp)) {
            GearButton(setupIncomplete, onOpenSettings)
            Column(Modifier.widthIn(max = timeWidth)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(clock.time, color = colors.onSurface, fontSize = (timeSp * ClockText.TIME.scale(sizes)).sp,
                        fontWeight = if (standardExpressive) FontWeight.Medium else FontWeight.Light, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (clock.ampm.isNotEmpty()) Text(clock.ampm, color = colors.onSurfaceVariant, fontSize = (12f * ClockText.TIME.scale(sizes)).sp,
                        maxLines = 1, modifier = Modifier.padding(start = 3.dp, bottom = 3.dp))
                }
                ClockLineTextSize(ClockText.DATE) {
                    Text(clock.date, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (s.showHebrewDate) {
                Column(Modifier.weight(1.25f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(clock.hebrew, color = colors.primary, fontSize = ((if (narrow) 16f else 20f) * ClockText.HEBREW.scale(sizes)).sp,
                            style = Bidi.style(clock.hebrew), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        GridClockTorahAction(clock)
                    }
                    if (s.clockShowParsha && clock.extras.isNotEmpty()) ClockLineTextSize(ClockText.PARSHA) {
                        Text(Bidi.join(clock.extras, "  \u00B7  ", rtl = s.hebrewDateHebrew),
                            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (narrow) clock.events.firstOrNull()?.let { (day, ev) ->
                        ClockLineTextSize(ClockText.EVENTS) {
                            Text(gridClockEventLine(day, ev, s.use24h, clock.today), color = colors.error,
                                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            if ((!narrow || !s.showHebrewDate) && clock.events.isNotEmpty()) Column(Modifier.weight(1f)) {
                val shown = clock.events.take(if (narrow) 1 else 3)
                ClockLineTextSize(ClockText.EVENTS) {
                    shown.forEachIndexed { i, (day, ev) ->
                        val more = if (i == shown.lastIndex && clock.events.size > shown.size) "  +${clock.events.size - shown.size}" else ""
                        Text(gridClockEventLine(day, ev, s.use24h, clock.today) + more, color = colors.error,
                            style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (clock.hasZmanim) {
                val zmanimModifier = Modifier.weight(1f)
                ClockLineTextSize(ClockText.ZMANIM) { ZmanimClockItems(s, zmanimModifier) }
            }
            if (!s.showHebrewDate && clock.events.isEmpty() && !clock.hasZmanim) Spacer(Modifier.weight(1f))
            weather?.takeIf { s.weatherPlacement == Placement.OFF && !narrow }?.let { w ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    WeatherGlyph(w.code, w.isDay, Modifier.size(20.dp), colors.onSurface)
                    Text("${w.temp.roundToInt()}\u00B0", color = colors.onSurface, maxLines = 1)
                }
            }
            if (updateReady) Surface(onClick = onOpenSettings, shape = CircleShape, color = colors.tertiaryContainer,
                contentColor = colors.onTertiaryContainer) {
                Text("Update", style = MaterialTheme.typography.labelSmall, maxLines = 1, modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp))
            }
        }
    }
}

@Composable
fun MiniClockOverlay(s: AppSettings, modifier: Modifier) {
    val clock = rememberGridClockContent(s.copy(showSeconds = false), "EEE, MMM d")
    val weather by WeatherRepository.state.collectAsState()
    val sizes = ExtraPrefs.current.textSizes
    Row(modifier.background(Color(0xB3000000), CircleShape).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(listOf(clock.time, clock.ampm).filter { it.isNotBlank() }.joinToString(" "), color = Color.White,
            fontSize = (22f * ClockText.TIME.scale(sizes)).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (s.showHebrewDate) Text(clock.hebrew, color = Color(0xFFBFE3FF), style = Bidi.style(clock.hebrew),
            fontSize = (17f * ClockText.HEBREW.scale(sizes)).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        clock.events.firstOrNull()?.let { (day, ev) ->
            Text(gridClockEventLine(day, ev, s.use24h, clock.today), color = Color(0xFFFFB4AB),
                fontSize = (15f * ClockText.EVENTS.scale(sizes)).sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
        }
        weather?.takeIf { s.weatherPlacement != Placement.OFF }?.let { w ->
            WeatherGlyph(w.code, w.isDay, Modifier.size(20.dp), Color.White)
            Text("${w.temp.roundToInt()}\u00B0", color = Color.White, fontSize = 18.sp, maxLines = 1)
        }
    }
}

internal fun weatherGradient(code: Int, isDay: Boolean): Brush {
    val colors = when {
        !isDay -> listOf(Color(0xFF152440), Color(0xFF304674))
        code in 95..99 -> listOf(Color(0xFF263040), Color(0xFF414E62))
        code in setOf(71, 73, 75, 77, 85, 86) -> listOf(Color(0xFF314A64), Color(0xFF4A6380))
        code in 51..67 || code in 80..82 || code in 89..90 -> listOf(Color(0xFF263F5B), Color(0xFF465F7B))
        code in setOf(3, 45, 48) || WeatherRules.isHaze(code) -> listOf(Color(0xFF344759), Color(0xFF526578))
        else -> listOf(Color(0xFF17477F), Color(0xFF285F9D))
    }
    return Brush.verticalGradient(colors)
}

internal val OnSky = Color.White
internal val OnSkyDim = Color(0xFFE0E9F7)
internal val RainBlue = Color(0xFFBFE3FF)

/**
 * The night moon (Dec 16): Material's own "dark mode" crescent, with a small four-point sparkle in its bite when the icon is big enough to show it.
 * Both are 24 x 24 paths drawn in [WeatherGlyph] (the core icon set has no clear-night weather picture). It replaces a hand-drawn shape that
 * looked like a fin. The path text is parsed once.
 */
private val MoonCrescent: Path by lazy {
    PathParser().parsePathString(
        "M12,3c-4.97,0 -9,4.03 -9,9s4.03,9 9,9 9,-4.03 9,-9c0,-0.46 -0.04,-0.92 -0.1,-1.36 " +
            "-0.98,1.37 -2.58,2.26 -4.4,2.26 -2.98,0 -5.4,-2.42 -5.4,-5.4 0,-1.81 0.89,-3.42 2.26,-4.4 " +
            "-0.44,-0.06 -0.9,-0.1 -1.36,-0.1z"
    ).toPath()
}

private val MoonSparkle: Path by lazy {
    PathParser().parsePathString("M17,4.4L17.65,6.55L19.8,7.2L17.65,7.85L17,10L16.35,7.85L14.2,7.2L16.35,6.55Z").toPath()
}

/**
 * Condition artwork uses normalized coordinates, not font-dependent emoji. Fog is a small cloud over two lines, haze the sun behind lines,
 * smoke and dust dimmed wavy lines ([drawFogFamily]); hail is a cloud with round stones (bigger than the snow dots), and with thunder it
 * keeps the bolt. At night the sun is the moon (see [MoonCrescent]): a soft cream in a dark theme (the sun color, lightened), a slate blue in a
 * light one, so it reads on both skies.
 */
@Composable
internal fun WeatherGlyph(code: Int, isDay: Boolean, modifier: Modifier, ink: Color = OnSky, describe: Boolean = true,
    celestial: Color = ink, precipitation: Color = ink) {
    val description = WeatherRepository.describe(code, isDay).second
    Canvas(if (describe) modifier.semantics { contentDescription = description } else modifier) {
        val u = minOf(size.width, size.height) / 24f
        val ox = (size.width - 24 * u) / 2
        val oy = (size.height - 24 * u) / 2
        fun p(x: Float, y: Float) = Offset(ox + x * u, oy + y * u)
        fun line(x: Float, y: Float, xx: Float, yy: Float, color: Color = ink) =
            drawLine(color, p(x, y), p(xx, yy), 1.65f * u, StrokeCap.Round)
        // The moon's color: the sun color made paler on a dark sky; a slate blue when the sun color is dark (light theme).
        val moonInk = if (celestial.luminance() > 0.5f) lerp(celestial, Color.White, 0.55f) else Color(0xFF3B5B8E)
        // The crescent centered at ([cx], [cy]) of the 24 grid, [scale] times its natural 18 units wide; the sparkle only when asked.
        fun moon(cx: Float, cy: Float, scale: Float, sparkle: Boolean) {
            val c = p(cx, cy)
            withTransform({
                translate(c.x, c.y)
                scale(scale * u, scale * u, Offset.Zero)
                translate(-12f, -12f)
            }) {
                drawPath(MoonCrescent, moonInk)
                if (sparkle) drawPath(MoonSparkle, moonInk)
            }
        }
        fun sun(cx: Float, cy: Float, radius: Float) {
            if (isDay) {
                drawCircle(celestial, radius * u, p(cx, cy))
                repeat(8) { i ->
                    val a = i * Math.PI / 4
                    val dx = kotlin.math.cos(a).toFloat()
                    val dy = kotlin.math.sin(a).toFloat()
                    line(cx + dx * (radius + 1.6f), cy + dy * (radius + 1.6f), cx + dx * (radius + 3.2f), cy + dy * (radius + 3.2f), celestial)
                }
            } else {
                // Radius 5 is the big clear-night moon (14.4 units wide); radius 3 the small one behind a cloud. The sparkle needs room: only
                // on the big moon and only when the icon is at least 26 dp, where it is more than a speck.
                moon(cx, cy, radius * 0.16f, sparkle = radius >= 5f && minOf(size.width, size.height) >= 26.dp.toPx())
            }
        }
        if (code == 0) {
            sun(12f, 12f, 5f)
        } else if (code == 45 || code == 48 || WeatherRules.isHaze(code)) {
            drawFogFamily(code, isDay, ink, celestial, ox, oy, u)
        } else {
            val partial = code in 1..2
            if (partial) sun(8f, 8f, 3f)
            val cloud = if (partial) ink.copy(alpha = 0.82f) else ink
            drawCircle(cloud, 4f * u, p(8f, 12f))
            drawCircle(cloud, 5f * u, p(13f, 10f))
            drawCircle(cloud, 3.6f * u, p(18f, 12.4f))
            drawRect(cloud, p(8f, 12f), Size(10f * u, 4f * u))
            when {
                code in 95..99 -> { line(13f, 17f, 10f, 20f, celestial); line(10f, 20f, 14f, 20f, celestial); line(14f, 20f, 11f, 23f, celestial) }
                code in 89..90 -> listOf(8f to 19.5f, 13f to 21.5f, 18f to 19.5f).forEach { (x, y) -> drawCircle(precipitation, 1.6f * u, p(x, y)) }
                code in setOf(71, 73, 75, 77, 85, 86) -> listOf(7f, 12f, 17f).forEach { drawCircle(precipitation, 1.1f * u, p(it, 20f)) }
                code in 51..67 || code in 80..82 -> listOf(8f, 13f, 18f).forEach { line(it, 18.5f, it - 1.7f, 21.5f, precipitation) }
            }
        }
    }
}

private data class WeatherTileColors(val sky: Color, val horizon: Color, val panel: Color, val selected: Color,
    val ink: Color, val muted: Color, val sun: Color, val rain: Color)

private fun tileWeatherColors(code: Int, isDay: Boolean, light: Boolean): WeatherTileColors {
    val (sky, horizon) = when {
        !isDay -> if (light) 0xFFDCE8FF to 0xFFCBDDF7 else 0xFF14284A to 0xFF2A4272
        code in 95..99 -> if (light) 0xFFE3E8F0 to 0xFFD5DCE8 else 0xFF263040 to 0xFF3E4C61
        code in 71..77 || code in 85..86 -> if (light) 0xFFE5F5FF to 0xFFCFEBF5 else 0xFF15384E to 0xFF26516A
        code in 51..67 || code in 80..82 || code in 89..90 -> if (light) 0xFFCBF1EC to 0xFFBFE4FA else 0xFF124049 to 0xFF1E4F68
        code == 3 || code == 45 || code == 48 || WeatherRules.isHaze(code) -> if (light) 0xFFE1EAFB to 0xFFD5E0F4 else 0xFF29384F to 0xFF3D4D69
        else -> if (light) 0xFFC9E9FF to 0xFFFFE6B1 else 0xFF123D69 to 0xFF315586
    }
    return if (light) WeatherTileColors(Color(sky), Color(horizon), Color(0xFFF4F8FF), Color(0xFFFFE1A3),
        Color(0xFF12253D), Color(0xFF344B65), Color(0xFF795000), Color(0xFF005A75))
    else WeatherTileColors(Color(sky), Color(horizon), Color(0xFF1B2C49), Color(0xFF374D76),
        Color(0xFFF6F8FF), Color(0xFFD1DDF3), Color(0xFFFFD477), Color(0xFF8EE6FF))
}

/**
 * Lays out the weather tile by measuring, not guessing. It picks the richest combination that fits the tile completely
 * and never clips a band. The children must be wrapped in a Box each so their positions are stable:
 * 0 header with chips, 1 slim header (no chips), 2 hourly with title, 3 hourly compact, 4 daily with title and rain line,
 * 5 daily compact, 6 age note.
 */
@Composable
private fun WeatherStack(modifier: Modifier, gap: Dp, content: @Composable () -> Unit) {
    Layout(content = content, modifier = modifier) { measurables, c ->
        val g = gap.roundToPx()
        val p = measurables.map { it.measure(Constraints(maxWidth = c.maxWidth)) }
        val limit = if (c.hasBoundedHeight) c.maxHeight else Int.MAX_VALUE
        fun total(ids: List<Int>): Int {
            val used = ids.filter { it < p.size && p[it].height > 0 }
            return used.sumOf { p[it].height } + g * (used.size - 1).coerceAtLeast(0)
        }
        val tiers = listOf(listOf(0, 2, 4), listOf(0, 3, 5), listOf(1, 3, 5), listOf(0, 2), listOf(0, 3), listOf(1, 3), listOf(0), listOf(1))
        val pick = tiers.firstOrNull { total(it) <= limit } ?: listOf(1)
        val shown = (if (total(pick + 6) <= limit) pick + 6 else pick).filter { it < p.size && p[it].height > 0 }
        val used = total(shown)
        val width = if (c.hasBoundedWidth) c.maxWidth else (p.maxOfOrNull { it.width } ?: 0)
        val height = if (c.hasBoundedHeight) c.maxHeight else used
        layout(width, height) {
            var y = ((height - used) / 2).coerceAtLeast(0)
            for (i in shown) {
                p[i].placeRelative(0, y)
                y += p[i].height + g
            }
        }
    }
}

@Composable
fun WeatherCard(s: AppSettings, modifier: Modifier) {
    val weather by WeatherRepository.state.collectAsState()
    val error by WeatherRepository.error.collectAsState()
    val alerts by WeatherRepository.alerts.collectAsState()
    val now = rememberNow()
    // Every minute: sun or moon at sunrise and sunset, the hour that passed, alerts that ended (nothing is downloaded).
    LaunchedEffect(now) { WeatherRepository.tick() }
    var detail by remember { mutableStateOf(false) }
    val w = weather
    if (w == null) {
        PanelCard(modifier, padding = 12.dp) {
            Text("Weather", color = Palette.Text, style = MaterialTheme.typography.titleSmall)
            Text(when {
                s.weatherLat == null -> "Pick your town in Settings \u2192 Weather."
                error != null -> "Weather unavailable right now."
                else -> "Loading weather\u2026"
            }, color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
        }
        return
    }
    val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val c = remember(w.code, w.isDay, light) { tileWeatherColors(w.code, w.isDay, light) }
    val shape = MaterialTheme.shapes.extraLarge
    BoxWithConstraints(modifier.clip(shape).background(Brush.verticalGradient(listOf(c.sky, c.horizon)))
        .clickable(onClickLabel = "Open full forecast") { detail = true }) {
        val font = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val tight = maxWidth < 225.dp * font
        val short = constraints.hasBoundedHeight && maxHeight < 88.dp * font
        val ageMin = ((now - w.fetchedAt) / 60_000).toInt()
        val localNow = remember(now) { LocalDateTime.now() }
        val date = localNow.toLocalDate()
        WeatherStack(Modifier.then(if (constraints.hasBoundedHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth())
            .padding(if (short) 6.dp else 10.dp), gap = 7.dp) {
            Box { WeatherHeader(s, w, c, tight, short, true, date, alerts) }
            Box { WeatherHeader(s, w, c, tight, short, false, date, alerts) }
            Box { HourlyRow(s, w, c, localNow, true) }
            Box { HourlyRow(s, w, c, localNow, false) }
            Box { DailyRow(w, c, date, true) }
            Box { DailyRow(w, c, date, false) }
            Box {
                if (ageMin > 60 && !short) Text("Updated ${ageText(ageMin)} ago", color = c.muted,
                    fontSize = 11.sp, maxLines = 1, modifier = Modifier.padding(horizontal = 4.dp))
            }
        }
    }
    if (detail) WeatherDetailDialog(s, w) { detail = false }
}

private fun ageText(min: Int): String = when {
    min < 120 -> "$min min"
    min < 48 * 60 -> "${min / 60} h"
    else -> "${min / 1440} days"
}

internal fun hm(t: LocalDateTime, use24h: Boolean): String =
    t.format(DateTimeFormatter.ofPattern(if (use24h) "HH:mm" else "h:mm a", Locale.US)).lowercase(Locale.US)

/** One chip under the temperature. [priority]: when the tile is too narrow for every chip, the lowest numbers are left out first. */
private class WeatherChip(val label: String, val background: Color, val ink: Color, val priority: Int)

/**
 * A row of chips that never scrolls and never shows a half chip. They keep their order; if they do not all fit the width,
 * the least important ones ([priorities], same order as the children) are left out until the rest fit. [content] must emit
 * exactly one child per priority.
 */
@Composable
private fun FitChips(priorities: List<Int>, gap: Dp, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content = content, modifier = modifier) { measurables, c ->
        val g = gap.roundToPx()
        val ps = measurables.map { it.measure(Constraints()) }
        val limit = if (c.hasBoundedWidth) c.maxWidth else Int.MAX_VALUE
        val keep = BooleanArray(ps.size) { true }
        fun total(): Int {
            val n = keep.count { it }
            return ps.indices.filter { keep[it] }.sumOf { ps[it].width } + g * (n - 1).coerceAtLeast(0)
        }
        while (total() > limit && keep.count { it } > 1) {
            // Lowest priority first; among equals the later chip goes first.
            val drop = ps.indices.filter { keep[it] }.minByOrNull { priorities.getOrElse(it) { 0 } * 1000 - it } ?: break
            keep[drop] = false
        }
        val h = ps.indices.filter { keep[it] }.maxOfOrNull { ps[it].height } ?: 0
        layout(if (c.hasBoundedWidth) c.maxWidth else total(), h) {
            var x = 0
            for (i in ps.indices) {
                if (!keep[i]) continue
                ps[i].placeRelative(x, (h - ps[i].height) / 2)
                x += ps[i].width + g
            }
        }
    }
}

/**
 * [chips] false is the slim header: the chip row is dropped and Feels moves into the High/Low line. A US weather alert, when there is
 * one, is a colored line under the temperature in both ([AlertLine]); on a very short tile it is left to the full forecast.
 */
@Composable
private fun WeatherHeader(s: AppSettings, w: Weather, c: WeatherTileColors, tight: Boolean, short: Boolean, chips: Boolean, date: LocalDate,
    alerts: List<WeatherAlert>) {
    val desc = w.condText.ifBlank { WeatherRepository.describe(w.code, w.isDay).second }
    val today = w.days.firstOrNull { it.date == date }
    val rainPct = WeatherRepository.rainChanceAhead(w)
    val rainAmt = WeatherRepository.rainAmountAhead(w)
    val showRain = WeatherRepository.rainWorthShowing(rainPct, rainAmt, w.fahrenheit)
    val sunrise = w.sunrise?.takeIf { it.toLocalDate() == date }
    val sunset = w.sunset?.takeIf { it.toLocalDate() == date }
    val highLow = today?.let { "H ${it.max.roundToInt()}\u00B0  L ${it.min.roundToInt()}\u00B0" }
    val detailLine = listOfNotNull(highLow, if (!chips) "Feels ${w.feelsLike.roundToInt()}\u00B0" else null).joinToString("  \u00B7  ")
    Column(Modifier.fillMaxWidth().padding(horizontal = 3.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(if (tight || short) 30.dp else 42.dp).background(c.selected, CircleShape), contentAlignment = Alignment.Center) {
                WeatherGlyph(w.code, w.isDay, Modifier.size(if (tight || short) 20.dp else 29.dp), c.muted,
                    describe = false, celestial = c.sun, precipitation = c.rain)
            }
            Text("${w.temp.roundToInt()}\u00B0", color = c.ink, fontSize = if (tight || short) 26.sp else 39.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
            Column(Modifier.weight(1f)) {
                Text(desc, color = c.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!short && detailLine.isNotEmpty()) Text(detailLine, color = c.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (!short) alerts.firstOrNull()?.let { AlertLine(it, alerts.size, s.use24h) }
        if (chips && !short) {
            // Feels, Rain / Snow / Ice / Hail (only when worth showing), Sunrise, Sunset. Sunrise and Sunset share the lighter chip color.
            val list = buildList {
                add(WeatherChip("Feels ${w.feelsLike.roundToInt()}\u00B0", c.panel, c.ink, 3))
                if (showRain) add(WeatherChip("${WeatherRepository.precipWordAhead(w)} $rainPct%", c.panel, c.rain, 1))
                if (sunrise != null) add(WeatherChip("Sunrise ${hm(sunrise, s.use24h)}", c.selected, c.ink, 2))
                if (sunset != null) add(WeatherChip("Sunset ${hm(sunset, s.use24h)}", c.selected, c.ink, 4))
            }
            FitChips(list.map { it.priority }, 5.dp, Modifier.fillMaxWidth()) {
                list.forEach { WeatherMetric(it.label, it.background, it.ink) }
            }
        }
    }
}

@Composable
private fun WeatherMetric(label: String, background: Color, ink: Color) {
    Text(label, color = ink, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1,
        modifier = Modifier.background(background, CircleShape).padding(horizontal = 8.dp, vertical = 3.dp))
}

@Composable
private fun ForecastBand(label: String?, c: WeatherTileColors, content: @Composable RowScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(c.panel).padding(vertical = if (label != null) 4.dp else 3.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp)) {
        if (label != null) Text(label, color = c.ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 10.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp), content = content)
    }
}

@Composable
private fun ForecastCell(label: String, code: Int, isDay: Boolean, temperature: String, low: String?, rain: String?,
    selected: Boolean, width: Dp, c: WeatherTileColors) {
    Column(Modifier.width(width).clip(MaterialTheme.shapes.medium).background(if (selected) c.selected else Color.Transparent)
        .padding(vertical = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = c.muted, fontSize = 11.sp, maxLines = 1)
        WeatherGlyph(code, isDay, Modifier.size(19.dp), c.muted, celestial = c.sun, precipitation = c.rain)
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(temperature, color = c.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            if (low != null) Text(low, color = c.muted, fontSize = 13.sp, maxLines = 1)
        }
        if (rain != null) Text(rain, color = c.rain, fontSize = 11.sp, maxLines = 1)
    }
}

/** Hourly never has a rain line: that line was reserved on every cell and made the whole band tall even on a dry day. */
@Composable
private fun HourlyRow(s: AppSettings, w: Weather, c: WeatherTileColors, now: LocalDateTime, titled: Boolean) {
    val nowHour = now.withMinute(0).withSecond(0).withNano(0)
    val hours = w.hours.filter { !it.time.isBefore(nowHour) }.take(48)
    if (hours.isEmpty()) return
    val fmt = remember(s.use24h) { DateTimeFormatter.ofPattern(if (s.use24h) "HH" else "ha", Locale.US) }
    val width = 46.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    ForecastBand(if (titled) "Hourly" else null, c) {
        hours.forEachIndexed { i, h ->
            val current = h.time == nowHour
            val label = when {
                current -> "Now"
                i > 0 && h.time.hour == 0 -> h.time.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())
                else -> h.time.format(fmt).lowercase(Locale.US)
            }
            ForecastCell(label, h.code, h.isDay, "${h.temp.roundToInt()}\u00B0", null, null, current, width, c)
        }
    }
}

/**
 * The titled version keeps the rain-chance line; the compact one leaves it to the Rain chip and the full forecast. A day with snow
 * worth mentioning shows its depth there ("3 in") instead of the chance.
 */
@Composable
private fun DailyRow(w: Weather, c: WeatherTileColors, today: LocalDate, titled: Boolean) {
    if (w.days.isEmpty()) return
    val anyLine = titled && w.days.any {
        WeatherRepository.rainWorthShowing(it.precipPct, it.precipAmount, w.fahrenheit) || WeatherRules.snowWorthShowing(it.snow, w.fahrenheit)
    }
    val width = 62.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    ForecastBand(if (titled) "Daily" else null, c) {
        w.days.forEach { d ->
            val current = d.date == today
            val line = when {
                WeatherRules.snowWorthShowing(d.snow, w.fahrenheit) -> WeatherRules.snowText(d.snow, w.fahrenheit)
                WeatherRepository.rainWorthShowing(d.precipPct, d.precipAmount, w.fahrenheit) -> "${d.precipPct}%"
                else -> " "
            }
            ForecastCell(if (current) "Today" else d.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()),
                d.code, true, "${d.max.roundToInt()}\u00B0", "${d.min.roundToInt()}\u00B0",
                if (anyLine) line else null, current, width, c)
        }
    }
}

internal data class MonthCell(val date: LocalDate, val hDay: Int, val hMonth: String, val hMonthHe: String)

internal fun buildCells(ym: YearMonth): List<MonthCell?> {
    val out = ArrayList<MonthCell?>()
    repeat(ym.atDay(1).dayOfWeek.value % 7) { out.add(null) }
    for (d in 1..ym.lengthOfMonth()) {
        val date = ym.atDay(d)
        val p = HebrewDate.partsOf(date)
        out.add(MonthCell(date, p.day, p.monthName, p.monthHe))
    }
    while (out.size % 7 != 0) out.add(null)
    return out
}

private fun calendarClockVisible(s: AppSettings): Boolean {
    val x = ExtraPrefs.current
    return s.showHebrewDate && if (x.homeGrid) homeTiles(s, x).any { it.key == "clock" }
    else s.clockPlacement != ClockPlacement.OFF && s.layout == LayoutMode.SIDE_PANEL
}

@Composable
fun MonthCalendarCard(s: AppSettings, compact: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val today by produceState(LocalDate.now()) {
        while (true) { delay(60_000); value = LocalDate.now() }
    }
    var shown by remember { mutableStateOf(YearMonth.now()) }
    val thisMonth = YearMonth.from(today)
    LaunchedEffect(shown, thisMonth) {
        if (shown != thisMonth) { delay(60_000); shown = thisMonth }
    }
    LaunchedEffect(shown, s.weatherLat, s.weatherLon, s.candleMinutes, today) { HebcalMonth.load(shown, s) }
    val all by HebcalMonth.data.collectAsState()
    var eventDays by remember(shown) { mutableStateOf<Set<LocalDate>>(emptySet()) }
    LaunchedEffect(shown, s.calendarIds, today, s.customEvents) { eventDays = CalendarRepository.eventDays(context, shown, s.calendarIds) }
    val customDays = remember(shown, s.customEvents) { CalendarRepository.customDays(shown, s) }
    val hebrewHeader = remember(shown, s.hebrewDateHebrew) {
        if (s.hebrewDateHebrew) HebrewDate.monthRangeHebrew(shown) else HebrewDate.monthRange(shown)
    }
    var detail by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    val slim = s.monthCompactHeader && calendarClockVisible(s) && shown == thisMonth
    if (detail) CalendarDetailDialog(s) { detail = false }
    if (scanning) InviteScanDialog(today, startWithCamera = true) { scanning = false }
    val threshold = with(LocalDensity.current) { 40.dp.toPx() }
    val swipe = Modifier.pointerInput(threshold) {
        var drag = 0f
        detectHorizontalDragGestures(onDragStart = { drag = 0f }, onDragEnd = {
            if (drag < -threshold) shown = shown.plusMonths(1)
            if (drag > threshold) shown = shown.minusMonths(1)
        }, onDragCancel = { drag = 0f }) { change, amount -> change.consume(); drag += amount }
    }
    @Composable fun Bottom(items: List<HolidayItem>) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) { if (s.monthShowList) HolidayList(items, today, s) }
            if (s.calScanIcon) FilledTonalIconButton(onClick = { scanning = true }, modifier = Modifier.padding(start = 4.dp, top = 4.dp)
                .semantics { contentDescription = "Scan invitation" }) { InviteScanIcon(26.dp) }
        }
    }
    val font = LocalDensity.current.fontScale.coerceAtLeast(1f)
    // The tile (not the dialogs above) uses the colors chosen in Settings \u2192 Colors; everything inside reads them from the theme.
    CalendarTint {
    val colors = MaterialTheme.colorScheme
    PanelCard(modifier.clip(MaterialTheme.shapes.extraLarge).clickable(onClickLabel = "Open full calendar") { detail = true }.then(swipe),
        padding = if (compact) 8.dp else 12.dp) {
        if (!slim) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp)) {
            Column(Modifier.weight(1f)) {
                Text(shown.month.getDisplayName(if (compact) TextStyle.SHORT else TextStyle.FULL, Locale.getDefault()) + " " + shown.year,
                    color = colors.onSurface, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(hebrewHeader, color = colors.tertiary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            NavText("\u2039") { shown = shown.minusMonths(1) }
            if (shown != thisMonth) NavText("Today") { shown = thisMonth }
            NavText("\u203A") { shown = shown.plusMonths(1) }
        }
        // Weekday names sit in a tonal band, like the Hourly and Daily bands on the weather tile.
        Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 3.dp).clip(MaterialTheme.shapes.medium).background(colors.surfaceContainerHigh)) {
            (listOf(DayOfWeek.SUNDAY) + DayOfWeek.entries.filter { it != DayOfWeek.SUNDAY }).forEach { dow ->
                Text(dow.getDisplayName(if (compact) TextStyle.NARROW else TextStyle.SHORT, Locale.getDefault()),
                    color = if (dow == DayOfWeek.SATURDAY) colors.tertiary else colors.onSurfaceVariant, fontSize = 11.sp,
                    fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, maxLines = 1,
                    modifier = Modifier.weight(1f).padding(vertical = 4.dp))
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().then(if (compact) Modifier.weight(1f) else Modifier)) {
            val boxH = maxHeight
            val bounded = constraints.hasBoundedHeight
            AnimatedContent(targetState = shown, transitionSpec = {
                val dir = if (targetState > initialState) 1 else -1
                (slideInHorizontally(tween(260)) { w -> dir * w / 3 } + fadeIn(tween(260))) togetherWith
                    (slideOutHorizontally(tween(200)) { w -> -dir * w / 3 } + fadeOut(tween(200)))
            }, label = "month") { ym ->
                val items = all[ym.toString()].orEmpty()
                val byDate = remember(items) { items.groupBy { it.date } }
                val cells = remember(ym) { buildCells(ym) }
                val weeks = cells.size / 7
                val rowH = if (compact && bounded) maxOf(44.dp * font, boxH / weeks) else 50.dp * font
                Column(Modifier.fillMaxWidth().then(if (compact && bounded) Modifier.fillMaxHeight().verticalScroll(rememberScrollState()) else Modifier)) {
                    cells.chunked(7).forEach { week ->
                        Row(Modifier.fillMaxWidth().height(rowH)) {
                            week.forEachIndexed { col, cell ->
                                DayCell(cell, col == 6, today, cell?.let { byDate[it.date] }, cell?.date in eventDays,
                                    cell?.date in customDays, s.hebrewLetters, Modifier.weight(1f).fillMaxHeight())
                            }
                        }
                    }
                    if (compact) Bottom(items)
                }
            }
        }
        if (!compact) Bottom(all[shown.toString()].orEmpty())
    }
    }
}

/** The month arrows are 48 dp (they were 44, under the usual minimum touch area); "Today" is a text button. */
@Composable
internal fun NavText(label: String, onClick: () -> Unit) {
    when (label) {
        "\u2039", "\u203A" -> FilledTonalIconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
            val previous = label == "\u2039"
            Icon(if (previous) Icons.AutoMirrored.Filled.KeyboardArrowLeft else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                if (previous) "Previous month" else "Next month")
        }
        else -> TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 6.dp)) { Text(label, maxLines = 1) }
    }
}

/** A holiday day that has already passed is drawn at this share of its strength (a little softer than the days to come). It was 55%, which on the theme's accent looked washed out. */
private const val PAST_HOLIDAY_FADE = 0.8f

/**
 * Filled tonal day: today uses its own color ([TintSlot.CAL_TODAY], the primary container by default), holidays the holiday color
 * ([TintSlot.CAL_DAYS], the tertiary container by default) and Shabbos its own ([TintSlot.CAL_SHABBOS], a soft shade of the text color by default).
 * All three can be changed in Settings \u2192 Display \u2192 Colors, color and strength. No outlines.
 * The Hebrew day under the number is 11 sp (it was 10, under the usual minimum for small text).
 */
@Composable
private fun DayCell(cell: MonthCell?, shabbos: Boolean, today: LocalDate, holidays: List<HolidayItem>?, hasEvent: Boolean,
    hasCustom: Boolean, hebrewLetters: Boolean, modifier: Modifier) {
    Box(modifier.padding(1.5.dp)) {
        if (cell != null) {
            val colors = MaterialTheme.colorScheme
            val isToday = cell.date == today
            val past = cell.date.isBefore(today)
            val major = holidays?.any { it.major } == true
            val holiday = holidays?.any { it.category == "holiday" } == true
            val roshChodesh = holidays?.any { it.category == "roshchodesh" } == true
            val shape = MaterialTheme.shapes.small
            val todayColors = blockColors(TintSlot.CAL_TODAY)
            val shabbosColors = blockColors(TintSlot.CAL_SHABBOS)
            val bg = when {
                isToday -> todayColors.fill
                // Multiply, so a holiday color chosen below 100% strength keeps its see-through look.
                major -> colors.tertiaryContainer.let { it.copy(alpha = it.alpha * if (past) PAST_HOLIDAY_FADE else 1f) }
                shabbos -> shabbosColors.fill
                else -> Color.Transparent
            }
            val ink = when {
                isToday -> todayColors.ink
                major -> colors.onTertiaryContainer
                shabbos && tintCustom(TintSlot.CAL_SHABBOS) -> shabbosColors.ink
                past -> colors.onSurfaceVariant
                else -> colors.onSurface
            }
            val heb = when {
                cell.hDay == 1 && hebrewLetters -> cell.hMonthHe
                cell.hDay == 1 -> cell.hMonth.take(5)
                hebrewLetters -> HebrewDate.gematria(cell.hDay)
                else -> "${cell.hDay}"
            }
            Column(Modifier.fillMaxSize().clip(shape).background(bg).padding(vertical = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.clip(CircleShape).background(if (isToday) colors.primary else Color.Transparent)
                    .padding(horizontal = 4.dp, vertical = 2.dp), contentAlignment = Alignment.Center) {
                    Text("${cell.date.dayOfMonth}", color = if (isToday) colors.onPrimary else ink,
                        fontSize = 12.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
                }
                Text(heb, color = ink.copy(alpha = 0.75f), fontSize = 11.sp, lineHeight = 13.sp, maxLines = 1, softWrap = false,
                    overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (holiday) Dot(colors.tertiary)
                    if (roshChodesh) Dot(colors.primary)
                    if (hasEvent) Dot(Palette.Good)
                    if (hasCustom) Dot(colors.error)
                }
            }
        }
    }
}

@Composable
internal fun Dot(color: Color) { Box(Modifier.size(5.dp).background(color, CircleShape)) }

@Composable
private fun HolidayList(items: List<HolidayItem>, today: LocalDate, s: AppSettings) {
    // Theme colors (not Palette), so the list follows a custom calendar tile color.
    val colors = MaterialTheme.colorScheme
    val parshaInClock = s.clockShowParsha && calendarClockVisible(s)
    val groups = mutableListOf<HolGroup>()
    val seen = mutableSetOf<String>()
    for (h in items.sortedBy { it.date }) {
        if (h.date.isBefore(today)) continue
        val take = when (h.category) {
            "candles", "havdalah" -> s.monthListCandles && seen.add(h.category)
            "parashat" -> !parshaInClock && seen.add(h.category)
            "holiday", "roshchodesh" -> true
            else -> false
        }
        if (!take) continue
        val full = if (s.hebrewDateHebrew && h.hebrew.isNotBlank()) h.hebrew else h.title
        val base = if (h.category == "holiday" || h.category == "roshchodesh") full.substringBefore(":").trim().ifBlank { full } else full
        val g = groups.lastOrNull { it.category == h.category && it.base == base && !h.date.isAfter(it.end.plusDays(1)) }
        if (g != null) {
            if (h.date.isAfter(g.end)) g.end = h.date
            g.major = g.major || h.major
            g.days++
        } else {
            if (groups.size >= 7) break
            groups += HolGroup(h.date, h.date, base, full, h.category, h.major)
        }
    }
    if (groups.isEmpty()) return
    Spacer(Modifier.height(6.dp))
    val loc = Locale.getDefault()
    val day = DateTimeFormatter.ofPattern("EEE d", loc)
    val anyRange = groups.any { it.end != it.start }
    groups.forEach { g ->
        val dateText = when {
            g.end == g.start -> g.start.format(day)
            g.end.month == g.start.month -> g.start.format(day) + "\u2013" + g.end.dayOfMonth
            else -> g.start.format(day) + "\u2013" + g.end.format(DateTimeFormatter.ofPattern("MMM d", loc))
        }
        val now = !g.start.isAfter(today) && !g.end.isBefore(today)
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(dateText, color = if (now) colors.primary else colors.onSurfaceVariant, fontSize = 12.sp,
                fontWeight = if (now) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, softWrap = false,
                modifier = Modifier.width(if (anyRange) 78.dp else 52.dp))
            Text(Bidi.ltrLine(if (g.days > 1) g.base else g.full), color = if (g.major) colors.tertiary else colors.onSurface,
                fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
    }
}

private class HolGroup(val start: LocalDate, var end: LocalDate, val base: String, val full: String,
    val category: String, var major: Boolean, var days: Int = 1)

@Composable
fun AgendaCard(compact: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val events by CalendarRepository.events.collectAsState()
    var open by remember { mutableStateOf<CalEvent?>(null) }
    var editing by remember { mutableStateOf<CustomEvent?>(null) }
    open?.let { ev -> EventDetailDialog(ev, ev.startDay(), Prefs.current, onEdit = { c -> open = null; editing = c }) { open = null } }
    editing?.let { c -> EventEditorDialog(c, c.date, { editing = null }) }
    PanelCard(modifier, padding = 12.dp) {
        Text("Coming up", color = Palette.Text, style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(4.dp))
        if (events.isEmpty()) {
            Text(if (CalendarRepository.hasPermission(context)) "Nothing scheduled." else "Nothing added. Allow tablet calendar access in Settings \u2192 Calendar & events.",
                color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
            return@PanelCard
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            var lastHeader = ""
            val today = LocalDate.now()
            events.take(if (compact) 6 else 10).forEach { ev ->
                val day = ev.startDay()
                val header = when {
                    day < today && !ev.allDay -> "Now"
                    day <= today -> "Today"
                    day == today.plusDays(1) -> "Tomorrow"
                    else -> day.format(DateTimeFormatter.ofPattern("EEEE, MMM d", Locale.getDefault()))
                }
                if (header != lastHeader) {
                    Text(header, color = Palette.Accent, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 4.dp))
                    lastHeader = header
                }
                EventRow(ev) { open = ev }
            }
        }
    }
}

/** A row of the Coming-up list: at least 48 dp tall (it was about 36), so it is easy to hit; the list scrolls, so no event is lost. */
@Composable
private fun EventRow(ev: CalEvent, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(onClickLabel = "Open event details", onClick = onClick)
        .heightIn(min = 48.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(4.dp).height(28.dp).background(Color(ev.color or 0xFF000000.toInt()), RoundedCornerShape(2.dp)))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(Bidi.ltrLine(ev.title), color = if (ev.customId.isNotEmpty()) MaterialTheme.colorScheme.error else Palette.Text,
                style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (ev.allDay) "All day" else timeText(ev.startTime(), Prefs.current.use24h), color = Palette.TextDim,
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

class TouchBlockFrame(context: Context) : FrameLayout(context) {
    var blockTouches: Boolean = true
    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = blockTouches || super.onInterceptTouchEvent(ev)
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean = if (blockTouches) false else super.onTouchEvent(event)
}

@Composable
private fun WidgetCard(activity: MainActivity, s: AppSettings, slot: WidgetSlot, compact: Boolean, modifier: Modifier) {
    val viewModifier = if (compact) Modifier.fillMaxSize() else Modifier.fillMaxWidth().height(slot.heightDp.dp)
    val fallbackColor = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
    PanelCard(modifier, padding = 4.dp) {
        AndroidView(factory = { ctx ->
            TouchBlockFrame(ctx).apply {
                val child = activity.widgetHost.createView(ctx, slot.id) ?: TextView(ctx).apply {
                    text = "Widget unavailable. Remove it in Settings."
                }
                addView(child, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
        }, update = { frame ->
            frame.blockTouches = !s.widgetsInteractive
            (frame.getChildAt(0) as? TextView)?.setTextColor(fallbackColor)
        }, modifier = viewModifier)
    }
}
