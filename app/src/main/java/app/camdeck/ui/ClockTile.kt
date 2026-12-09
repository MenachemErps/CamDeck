package app.camdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.data.AppSettings
import app.camdeck.data.ExtraPrefs
import app.camdeck.info.WeatherRepository
import kotlin.math.roundToInt

@Composable
internal fun ClockTileBar(s: AppSettings, updateReady: Boolean, setupIncomplete: Boolean, onOpenSettings: () -> Unit, modifier: Modifier) {
    val weather by WeatherRepository.state.collectAsState()
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.extraLarge
    val x = ExtraPrefs.current
    val weatherOnGrid = remember(s, x.homeTiles, x.cardOrder, x.musicPlacement, x.immichPlacement) { homeTiles(s, x).any { it.key == "weather" } }
    BoxWithConstraints(modifier.clip(shape).background(Brush.linearGradient(listOf(colors.surfaceContainerHigh, colors.surfaceContainer)))
        .border(1.dp, colors.outlineVariant.copy(alpha = 0.55f), shape)) {
        val k = minOf(maxHeight / 100.dp, maxWidth / 820.dp).coerceIn(0.65f, 1.3f)
        fun f(v: Float, line: ClockText? = null): TextUnit = (v * k * (line?.scale(x.textSizes) ?: 1f)).sp
        fun d(v: Float): Dp = (v * k).dp
        val narrow = maxWidth < 560.dp
        val clock = rememberGridClockContent(s, if (narrow) "EEE, MMM d" else "EEEE, MMM d")
        val eventLines = if (maxHeight / k < 70.dp || ClockText.EVENTS.scale(x.textSizes) > 1f) 2 else 3
        val zmanimMax = maxWidth * (if (narrow) 0.30f else 0.40f)
        val timeMax = maxWidth * (if (narrow) 0.34f else 0.36f)
        val events = clock.events
        val eventsBeside = events.isNotEmpty() && (!s.showHebrewDate || (!clock.hasZmanim && !narrow))

        @Composable
        fun Bar() {
            Box(Modifier.padding(horizontal = d(if (narrow) 6f else 12f)).width(1.dp).fillMaxHeight(0.5f).background(colors.outlineVariant))
        }

        Row(Modifier.fillMaxSize().padding(start = d(4f), end = d(8f)), verticalAlignment = Alignment.CenterVertically) {
            GearButton(setupIncomplete, onOpenSettings)
            Column(Modifier.widthIn(max = timeMax).padding(start = 2.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(clock.time, color = colors.onSurface, fontSize = f(38f, ClockText.TIME), lineHeight = f(40f, ClockText.TIME),
                        fontWeight = FontWeight.Light, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (clock.ampm.isNotEmpty()) Text(clock.ampm, color = colors.onSurfaceVariant, fontSize = f(14f, ClockText.TIME), maxLines = 1,
                        modifier = Modifier.padding(start = d(4f), bottom = d(5f)))
                }
                Text(clock.date, color = colors.onSurfaceVariant, fontSize = f(15f, ClockText.DATE), lineHeight = f(18f, ClockText.DATE), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (s.showHebrewDate) {
                Bar()
                Column(Modifier.weight(if (eventsBeside) 1.45f else 1f), horizontalAlignment = Alignment.End) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        GridClockTorahAction(clock)
                        Text(clock.hebrew, color = colors.primary, fontSize = f(if (clock.hasZmanim) 20f else 23f, ClockText.HEBREW), lineHeight = f(25f, ClockText.HEBREW),
                            fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = Bidi.style(clock.hebrew), modifier = Modifier.weight(1f).padding(start = d(5f)))
                    }
                    if (s.clockShowParsha && clock.extras.isNotEmpty()) {
                        Text(Bidi.join(clock.extras, "  \u00B7  ", rtl = s.hebrewDateHebrew), color = colors.onSurfaceVariant, fontSize = f(15f, ClockText.PARSHA),
                            lineHeight = f(18f, ClockText.PARSHA), textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
                    }
                    if (!eventsBeside && events.isNotEmpty()) {
                        val (day, ev) = events.first()
                        val more = if (events.size > 1) "  +${events.size - 1}" else ""
                        Text(gridClockEventLine(day, ev, s.use24h, clock.today) + more, color = colors.error, fontSize = f(14f, ClockText.EVENTS), lineHeight = f(17f, ClockText.EVENTS),
                            textAlign = TextAlign.End, fontWeight = if (day == clock.today) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            if (eventsBeside) {
                Bar()
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    val shown = events.take(eventLines)
                    shown.forEachIndexed { i, (day, ev) ->
                        val more = if (i == shown.lastIndex && events.size > eventLines) "  +${events.size - eventLines}" else ""
                        Text(gridClockEventLine(day, ev, s.use24h, clock.today) + more, color = colors.error,
                            fontSize = f(if (shown.size == 1) 17f else 14f, ClockText.EVENTS), lineHeight = f(if (shown.size == 1) 21f else 18f, ClockText.EVENTS),
                            fontWeight = if (day == clock.today) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (clock.hasZmanim) {
                Bar()
                ClockLineTextSize(ClockText.ZMANIM) { ZmanimClockItems(s, Modifier.widthIn(max = zmanimMax).width(IntrinsicSize.Max)) }
            } else if (!s.showHebrewDate && events.isEmpty()) Spacer(Modifier.weight(1f))
            val w = weather
            if (!weatherOnGrid && w != null && !narrow) {
                Row(Modifier.padding(start = d(8f)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    WeatherGlyph(w.code, w.isDay, Modifier.size(d(20f)), colors.onSurface)
                    Text("${w.temp.roundToInt()}\u00B0", color = colors.onSurface, fontSize = f(20f), maxLines = 1)
                }
            }
            if (updateReady) Surface(onClick = onOpenSettings, shape = RoundedCornerShape(50), color = colors.tertiaryContainer,
                contentColor = colors.onTertiaryContainer, modifier = Modifier.padding(start = d(6f))) {
                Text("Update", fontSize = f(12f), fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.padding(horizontal = d(8f), vertical = d(4f)))
            }
        }
    }
}
