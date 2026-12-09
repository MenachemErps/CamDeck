package app.camdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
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
import app.camdeck.data.CustomEvent
import app.camdeck.data.ExtraPrefs
import app.camdeck.data.ZSpot
import app.camdeck.info.DailyZmanim
import app.camdeck.info.EventStore
import app.camdeck.info.HebcalMonth
import app.camdeck.info.HebrewDate
import app.camdeck.info.HolidayItem
import app.camdeck.info.TorahBits
import app.camdeck.info.WeatherRepository
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Wide clock tile, with a single small Torah action and a right-aligned Hebrew date. */
@Composable
internal fun ClockTileBar(s: AppSettings, updateReady: Boolean, setupIncomplete: Boolean, onOpenSettings: () -> Unit, modifier: Modifier) {
    val now by produceState(System.currentTimeMillis(), s.showSeconds) {
        val step = if (s.showSeconds) 1_000L else 60_000L
        while (true) {
            value = System.currentTimeMillis()
            delay(step - (value % step) + 5)
        }
    }
    val date = Date(now)
    val weather by WeatherRepository.state.collectAsState()
    val months by HebcalMonth.data.collectAsState()
    val zst by DailyZmanim.state.collectAsState()
    val minute = now / 60_000
    val today = remember(minute) { LocalDate.now() }
    val rolled = remember(minute, zst, s.hebChange, s.weatherLat, s.weatherLon) { hebRolled(s, DailyZmanim.current(zst)) }
    val hebDate = remember(minute, rolled, s.hebrewDateHebrew, s.hebNightLabel) { HebrewDate.clockText(now, rolled, s.hebrewDateHebrew, s.hebNightLabel) }
    val extras = remember(months, today, s.hebrewDateHebrew) { tileExtras(months, today, s.hebrewDateHebrew) }
    val events = remember(minute, s.customEvents, s.eventsInClock) { EventStore.clockItems(s) }
    val hasZmanim = remember(minute, zst, months, s.zFields) { clockZmanimShowing(s, DailyZmanim.current(zst, today), months) }
    val pattern = when {
        s.use24h && s.showSeconds -> "HH:mm:ss"
        s.use24h -> "HH:mm"
        s.showSeconds -> "h:mm:ss"
        else -> "h:mm"
    }
    val timeFmt = remember(pattern) { SimpleDateFormat(pattern, Locale.getDefault()) }
    val ampmFmt = remember { SimpleDateFormat("a", Locale.US) }
    var torah by remember { mutableStateOf<TorahBits.Kind?>(null) }
    torah?.let { k ->
        val d = if (k == TorahBits.Kind.VORT) vortDate(today) else if (rolled) today.plusDays(1) else today
        TorahBitDialog(k, d, rolled) { torah = null }
    }
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.extraLarge
    val x = ExtraPrefs.current
    val weatherOnGrid = remember(s, x.homeTiles, x.cardOrder, x.musicPlacement, x.immichPlacement) { homeTiles(s, x).any { it.key == "weather" } }
    BoxWithConstraints(modifier.clip(shape).background(Brush.linearGradient(listOf(colors.surfaceContainerHigh, colors.surfaceContainer)))
        .border(1.dp, colors.outlineVariant.copy(alpha = 0.55f), shape)) {
        val k = minOf(maxHeight / 100.dp, maxWidth / 820.dp).coerceIn(0.65f, 1.3f)
        fun f(v: Float): TextUnit = (v * k).sp
        fun d(v: Float): Dp = (v * k).dp
        val narrow = maxWidth < 560.dp
        val eventLines = if (maxHeight / k < 70.dp) 2 else 3
        val zmanimMax = maxWidth * (if (narrow) 0.30f else 0.40f)
        val timeMax = maxWidth * (if (narrow) 0.34f else 0.36f)
        val datePattern = if (narrow) "EEE, MMM d" else "EEEE, MMM d"
        val dateFmt = remember(datePattern) { SimpleDateFormat(datePattern, Locale.getDefault()) }
        val eventsBeside = events.isNotEmpty() && (!s.showHebrewDate || (!hasZmanim && !narrow))

        @Composable
        fun Bar() {
            Box(Modifier.padding(horizontal = d(if (narrow) 6f else 12f)).width(1.dp).fillMaxHeight(0.5f).background(colors.outlineVariant))
        }

        Row(Modifier.fillMaxSize().padding(start = d(4f), end = d(8f)), verticalAlignment = Alignment.CenterVertically) {
            GearButton(setupIncomplete, onOpenSettings)
            Column(Modifier.widthIn(max = timeMax).padding(start = 2.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(timeFmt.format(date), color = colors.onSurface, fontSize = f(38f), lineHeight = f(40f),
                        fontWeight = FontWeight.Light, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (!s.use24h) Text(ampmFmt.format(date).lowercase(), color = colors.onSurfaceVariant, fontSize = f(14f), maxLines = 1,
                        modifier = Modifier.padding(start = d(4f), bottom = d(5f)))
                }
                Text(dateFmt.format(date), color = colors.onSurfaceVariant, fontSize = f(15f), lineHeight = f(18f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (s.showHebrewDate) {
                Bar()
                Column(Modifier.weight(if (eventsBeside) 1.45f else 1f), horizontalAlignment = Alignment.End) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        ClockTorahAction(isVortDay(today)) { torah = it }
                        Text(hebDate, color = colors.primary, fontSize = f(if (hasZmanim) 20f else 23f), lineHeight = f(25f),
                            fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = Bidi.style(hebDate), modifier = Modifier.weight(1f).padding(start = d(5f)))
                    }
                    if (s.clockShowParsha && extras.isNotEmpty()) {
                        Text(Bidi.join(extras, "  \u00B7  ", rtl = s.hebrewDateHebrew), color = colors.onSurfaceVariant, fontSize = f(15f),
                            lineHeight = f(18f), textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
                    }
                    if (!eventsBeside && events.isNotEmpty()) {
                        val (day, ev) = events.first()
                        val more = if (events.size > 1) "  +${events.size - 1}" else ""
                        Text(tileEventLine(day, ev, s.use24h) + more, color = colors.error, fontSize = f(14f), lineHeight = f(17f),
                            textAlign = TextAlign.End, fontWeight = if (day == today) FontWeight.SemiBold else FontWeight.Medium,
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
                        Text(tileEventLine(day, ev, s.use24h) + more, color = colors.error,
                            fontSize = f(if (shown.size == 1) 17f else 14f), lineHeight = f(if (shown.size == 1) 21f else 18f),
                            fontWeight = if (day == today) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (hasZmanim) {
                Bar()
                ZmanimClockItems(s, Modifier.widthIn(max = zmanimMax).width(IntrinsicSize.Max))
            } else if (!s.showHebrewDate && events.isEmpty()) Spacer(Modifier.weight(1f))
            val w = weather
            if (!weatherOnGrid && w != null && !narrow) {
                Text("${WeatherRepository.describe(w.code, w.isDay).first} ${w.temp.roundToInt()}\u00B0", color = colors.onSurface,
                    fontSize = f(20f), maxLines = 1, modifier = Modifier.padding(start = d(8f)))
            }
            if (updateReady) {
                Surface(onClick = onOpenSettings, shape = RoundedCornerShape(50), color = colors.tertiaryContainer,
                    contentColor = colors.onTertiaryContainer, modifier = Modifier.padding(start = d(6f))) {
                    Text("Update", fontSize = f(12f), fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.padding(horizontal = d(8f), vertical = d(4f)))
                }
            }
        }
    }
}

@Composable
private fun ClockTorahAction(showVort: Boolean, onPick: (TorahBits.Kind) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Box {
        IconButton(onClick = { if (showVort) menu = true else onPick(TorahBits.Kind.FACT) }, modifier = Modifier.size(36.dp)) {
            Surface(shape = CircleShape, color = colors.secondaryContainer, contentColor = colors.onSecondaryContainer) {
                Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Star, if (showVort) "Daily fact and Friday vort" else "Fact about this Hebrew date", Modifier.size(16.dp))
                }
            }
        }
        DropdownMenu(expanded = menu && showVort, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("Fact about this Hebrew date") }, onClick = { menu = false; onPick(TorahBits.Kind.FACT) })
            DropdownMenuItem(text = { Text("Friday vort") }, onClick = { menu = false; onPick(TorahBits.Kind.VORT) })
        }
    }
}

private fun clockZmanimShowing(s: AppSettings, day: DailyZmanim.Day?, months: Map<String, List<HolidayItem>>): Boolean {
    val fields = s.zFields.filter { it.spot == ZSpot.CLOCK }
    if (fields.isEmpty()) return false
    val now = LocalDateTime.now()
    val weekly = upcomingTimes(months, now)
    val weeklyOn = weeklyVisible(weekly, now.toLocalDate())
    return fields.any { f ->
        val key = DailyZmanim.canonicalKey(f.key)
        if (key in DailyZmanim.WEEKLY_KEYS) weeklyOn && weekly[key] != null else day == null || day.entries.any { it.key == key }
    }
}

private fun tileExtras(all: Map<String, List<HolidayItem>>, today: LocalDate, hebrew: Boolean): List<String> {
    val ym = YearMonth.from(today)
    val items = all[ym.toString()].orEmpty() + all[ym.plusMonths(1).toString()].orEmpty()
    val out = mutableListOf<String>()
    items.filter { it.date == today && (it.category == "holiday" || it.category == "roshchodesh") }.forEach {
        out += if (hebrew && it.hebrew.isNotBlank()) it.hebrew else it.title
    }
    items.firstOrNull { it.category == "parashat" && !it.date.isBefore(today) && it.date.isBefore(today.plusDays(7)) }?.let { p ->
        out += if (hebrew && p.hebrew.isNotBlank()) p.hebrew else "Parshas " + p.title.removePrefix("Parashat ")
    }
    return out.distinct()
}

private fun tileEventLine(day: LocalDate, ev: CustomEvent, use24h: Boolean): String {
    val today = LocalDate.now()
    val d = when (day) {
        today -> ""
        today.plusDays(1) -> "Tomorrow "
        else -> day.format(DateTimeFormatter.ofPattern("EEE ", Locale.getDefault()))
    }
    val t = ev.start?.format(DateTimeFormatter.ofPattern(if (use24h) "HH:mm " else "h:mma ", Locale.US))?.lowercase() ?: ""
    return Bidi.LRM + d + t + Bidi.inLtr(ev.title)
}
