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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

/** Tall clock tile. Ticks once a minute unless seconds are enabled. */
@Composable
internal fun BigClockTile(s: AppSettings, updateReady: Boolean, setupIncomplete: Boolean, onOpenSettings: () -> Unit, modifier: Modifier) {
    val now by produceState(System.currentTimeMillis(), s.showSeconds) {
        val step = if (s.showSeconds) 1_000L else 60_000L
        while (true) {
            value = System.currentTimeMillis()
            delay(step - (value % step) + 5)
        }
    }
    val colors = MaterialTheme.colorScheme
    val zst by DailyZmanim.state.collectAsState()
    val months by HebcalMonth.data.collectAsState()
    val minute = now / 60_000
    val today = remember(minute) { LocalDate.now() }
    val rolled = remember(minute, zst, s.hebChange, s.weatherLat, s.weatherLon) { hebRolled(s, DailyZmanim.current(zst)) }
    val hebDate = remember(minute, rolled, s.hebrewDateHebrew, s.hebNightLabel) {
        HebrewDate.clockText(now, rolled, s.hebrewDateHebrew, s.hebNightLabel)
    }
    val extras = remember(months, today, s.hebrewDateHebrew) { bigExtras(months, today, s.hebrewDateHebrew) }
    val events = remember(minute, s.customEvents, s.eventsInClock) { EventStore.clockItems(s) }
    val hasZmanim = remember(minute, zst, months, s.zFields) { bigZmanimShowing(s, DailyZmanim.current(zst, today), months) }
    val pattern = when {
        s.use24h && s.showSeconds -> "HH:mm:ss"
        s.use24h -> "HH:mm"
        s.showSeconds -> "h:mm:ss"
        else -> "h:mm"
    }
    val timeFmt = remember(pattern) { SimpleDateFormat(pattern, Locale.getDefault()) }
    val dateFmt = remember { SimpleDateFormat("EEEE, MMMM d", Locale.getDefault()) }
    val ampmFmt = remember { SimpleDateFormat("a", Locale.US) }
    val date = Date(now)
    var torah by remember { mutableStateOf<TorahBits.Kind?>(null) }
    torah?.let { kind ->
        val forDate = if (kind == TorahBits.Kind.VORT) vortDate(today) else if (rolled) today.plusDays(1) else today
        TorahBitDialog(kind, forDate, rolled) { torah = null }
    }
    val shape = MaterialTheme.shapes.extraLarge
    BoxWithConstraints(modifier.clip(shape).background(Brush.linearGradient(listOf(colors.surfaceContainerHigh, colors.surfaceContainer)))
        .border(1.dp, colors.outlineVariant.copy(alpha = 0.55f), shape)) {
        val density = LocalDensity.current
        val sizes = ExtraPrefs.current.textSizes
        val timeScale = ((sizes["DASHBOARD"] ?: 100) * (sizes["tile:clock"] ?: 100) / 10_000f).coerceIn(0.8f, 1.15f)
        val bigDp = minOf(maxHeight * (if (hasZmanim) 0.29f else 0.36f), maxWidth * (if (s.showSeconds) 0.14f else 0.18f)) * timeScale
        val big = with(density) { bigDp.toSp() }
        val inset = if (maxWidth < 220.dp) 12.dp else 22.dp
        Column(Modifier.fillMaxSize().padding(horizontal = inset, vertical = 10.dp), verticalArrangement = Arrangement.Center) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(timeFmt.format(date), color = colors.onSurface, fontSize = big, lineHeight = big, fontWeight = FontWeight.Light,
                    maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (!s.use24h) Text(ampmFmt.format(date).lowercase(), color = colors.onSurfaceVariant, fontSize = 14.sp, maxLines = 1,
                    modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
            }
            Text(dateFmt.format(date), color = colors.onSurfaceVariant, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (s.showHebrewDate) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(hebDate, color = colors.primary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, style = Bidi.style(hebDate), modifier = Modifier.weight(1f))
                    BigClockTorahAction(isVortDay(today)) { torah = it }
                }
                if (s.clockShowParsha && extras.isNotEmpty()) {
                    Text(Bidi.join(extras, "  \u00B7  ", rtl = s.hebrewDateHebrew), color = colors.onSurfaceVariant, fontSize = 14.sp,
                        textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
                }
            }
            events.firstOrNull()?.let { (day, ev) ->
                val more = if (events.size > 1) "  +${events.size - 1}" else ""
                Text(bigEventLine(day, ev, s.use24h) + more, color = colors.error, fontSize = 15.sp,
                    fontWeight = if (day == today) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            }
            if (hasZmanim) {
                Spacer(Modifier.height(6.dp))
                ZmanimClockItems(s, Modifier.fillMaxWidth())
            }
        }
        GearButton(setupIncomplete, onOpenSettings, Modifier.align(Alignment.TopEnd).alpha(0.85f))
        if (updateReady) {
            Surface(onClick = onOpenSettings, color = colors.tertiaryContainer, contentColor = colors.onTertiaryContainer,
                shape = RoundedCornerShape(50), modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)) {
                Text("Update", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
            }
        }
    }
}

@Composable
private fun BigClockTorahAction(showVort: Boolean, onPick: (TorahBits.Kind) -> Unit) {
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

private fun bigZmanimShowing(s: AppSettings, day: DailyZmanim.Day?, months: Map<String, List<HolidayItem>>): Boolean {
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

private fun bigExtras(all: Map<String, List<HolidayItem>>, today: LocalDate, hebrew: Boolean): List<String> {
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

private fun bigEventLine(day: LocalDate, ev: CustomEvent, use24h: Boolean): String {
    val today = LocalDate.now()
    val d = when (day) {
        today -> ""
        today.plusDays(1) -> "Tomorrow "
        else -> day.format(DateTimeFormatter.ofPattern("EEE ", Locale.getDefault()))
    }
    val t = ev.start?.format(DateTimeFormatter.ofPattern(if (use24h) "HH:mm " else "h:mma ", Locale.US))?.lowercase() ?: ""
    return Bidi.LRM + d + t + Bidi.inLtr(ev.title)
}
