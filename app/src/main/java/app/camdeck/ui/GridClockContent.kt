package app.camdeck.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.camdeck.data.AppSettings
import app.camdeck.data.CustomEvent
import app.camdeck.data.ZSpot
import app.camdeck.info.DailyZmanim
import app.camdeck.info.EventStore
import app.camdeck.info.HebcalMonth
import app.camdeck.info.HebrewDate
import app.camdeck.info.TorahBits
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

internal data class GridClockContent(
    val time: String,
    val ampm: String,
    val date: String,
    val hebrew: String,
    val extras: List<String>,
    val events: List<Pair<LocalDate, CustomEvent>>,
    val hasZmanim: Boolean,
    val today: LocalDate,
    val rolled: Boolean,
)

@Composable
internal fun rememberGridClockContent(s: AppSettings, datePattern: String): GridClockContent {
    val now by produceState(System.currentTimeMillis(), s.showSeconds) {
        val step = if (s.showSeconds) 1_000L else 60_000L
        while (true) {
            value = System.currentTimeMillis()
            delay(step - value % step + 5)
        }
    }
    val zst by DailyZmanim.state.collectAsState()
    val months by HebcalMonth.data.collectAsState()
    val minute = now / 60_000L
    val local = remember(minute) { Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDateTime() }
    val today = local.toLocalDate()
    val rolled = remember(minute, zst, s.hebChange, s.weatherLat, s.weatherLon) { hebRolled(s, DailyZmanim.current(zst)) }
    val hebrew = remember(minute, rolled, s.hebrewDateHebrew, s.hebNightLabel) { HebrewDate.clockText(now, rolled, s.hebrewDateHebrew, s.hebNightLabel) }
    val extras = remember(months, today, s.hebrewDateHebrew) {
        val ym = YearMonth.from(today)
        val items = months[ym.toString()].orEmpty() + months[ym.plusMonths(1).toString()].orEmpty()
        buildList {
            items.filter { it.date == today && (it.category == "holiday" || it.category == "roshchodesh") }.forEach {
                add(if (s.hebrewDateHebrew && it.hebrew.isNotBlank()) it.hebrew else it.title)
            }
            items.firstOrNull { it.category == "parashat" && !it.date.isBefore(today) && it.date.isBefore(today.plusDays(7)) }?.let {
                add(if (s.hebrewDateHebrew && it.hebrew.isNotBlank()) it.hebrew else "Parshas " + it.title.removePrefix("Parashat "))
            }
        }.distinct()
    }
    val events = remember(minute, s.customEvents, s.eventsInClock) { EventStore.clockItems(s) }
    val hasZmanim = remember(minute, zst, months, s.zFields) {
        val fields = s.zFields.filter { it.spot == ZSpot.CLOCK }
        if (fields.isEmpty()) false else {
            val day = DailyZmanim.current(zst, today)
            val weekly = upcomingTimes(months, local)
            val weeklyOn = weeklyVisible(weekly, today)
            fields.any { f ->
                val key = DailyZmanim.canonicalKey(f.key)
                if (key in DailyZmanim.WEEKLY_KEYS) weeklyOn && weekly[key] != null else day == null || day.entries.any { it.key == key }
            }
        }
    }
    val pattern = (if (s.use24h) "HH:mm" else "h:mm") + if (s.showSeconds) ":ss" else ""
    val locale = Locale.getDefault()
    val timeFmt = remember(pattern, locale) { SimpleDateFormat(pattern, locale) }
    val dateFmt = remember(datePattern, locale) { SimpleDateFormat(datePattern, locale) }
    val ampmFmt = remember { SimpleDateFormat("a", Locale.US) }
    val instant = Date(now)
    return GridClockContent(timeFmt.format(instant), if (s.use24h) "" else ampmFmt.format(instant).lowercase(Locale.US),
        dateFmt.format(instant), hebrew, extras, events, hasZmanim, today, rolled)
}

internal fun gridClockEventLine(day: LocalDate, ev: CustomEvent, use24h: Boolean, today: LocalDate): String {
    val prefix = when (day) {
        today -> ""
        today.plusDays(1) -> "Tomorrow "
        else -> day.format(DateTimeFormatter.ofPattern("EEE ", Locale.getDefault()))
    }
    val time = ev.start?.format(DateTimeFormatter.ofPattern(if (use24h) "HH:mm " else "h:mma ", Locale.US))?.lowercase(Locale.US).orEmpty()
    return Bidi.LRM + prefix + time + Bidi.inLtr(ev.title)
}

/**
 * The shortcuts beside the Hebrew date: the fact icon, and on Fridays (or in vort test mode) the vort icon too.
 * [stacked] puts them one above the other at the end of the Hebrew date block; otherwise they sit side by side.
 */
@Composable
internal fun GridClockTorahAction(clock: GridClockContent, stacked: Boolean = false) {
    var request by remember { mutableStateOf<Triple<TorahBits.Kind, LocalDate, Boolean>?>(null) }
    val showVort = isVortDay(clock.today)
    fun open(kind: TorahBits.Kind) {
        val date = if (kind == TorahBits.Kind.VORT) vortDate(clock.today) else if (clock.rolled) clock.today.plusDays(1) else clock.today
        request = Triple(kind, date, clock.rolled)
    }
    val both = showVort
    val fact: @Composable () -> Unit = {
        IconButton(onClick = { open(TorahBits.Kind.FACT) }, modifier = Modifier.size(if (both && stacked) 28.dp else 36.dp)) {
            FactIcon(if (both && stacked) 22.dp else 28.dp, description = "Fact about this Hebrew date")
        }
    }
    val vort: @Composable () -> Unit = {
        if (showVort) IconButton(onClick = { open(TorahBits.Kind.VORT) }, modifier = Modifier.size(if (stacked) 28.dp else 36.dp)) {
            VortIcon(if (stacked) 22.dp else 28.dp, description = "Friday vort")
        }
    }
    if (stacked) Column(Modifier.fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly) {
        fact()
        vort()
    } else Row(verticalAlignment = Alignment.CenterVertically) {
        fact()
        vort()
    }
    request?.let { (kind, date, rolled) -> TorahBitDialog(kind, date, rolled) { request = null } }
}
