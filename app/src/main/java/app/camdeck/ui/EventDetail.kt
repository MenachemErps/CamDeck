package app.camdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.camdeck.data.AppSettings
import app.camdeck.data.CustomEvent
import app.camdeck.data.Prefs
import app.camdeck.data.Repeat
import app.camdeck.info.CalEvent
import app.camdeck.info.EventStore
import app.camdeck.info.HebrewDate
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

internal fun CalEvent.startDay(): LocalDate =
    Instant.ofEpochMilli(begin).atZone(if (allDay) ZoneOffset.UTC else ZoneId.systemDefault()).toLocalDate()

internal fun CalEvent.startTime(): LocalDateTime = Instant.ofEpochMilli(begin).atZone(ZoneId.systemDefault()).toLocalDateTime()
internal fun CalEvent.endTime(): LocalDateTime = Instant.ofEpochMilli(end).atZone(ZoneId.systemDefault()).toLocalDateTime()

internal fun timeText(t: LocalDateTime, use24h: Boolean): String =
    t.format(DateTimeFormatter.ofPattern(if (use24h) "HH:mm" else "h:mm a", Locale.US))

internal fun whenText(ev: CalEvent, day: LocalDate, use24h: Boolean): String {
    val d = day.format(DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.getDefault()))
    if (ev.allDay) return "$d \u00B7 All day"
    val st = ev.startTime()
    val en = ev.endTime()
    return if (en.toLocalDate() == st.toLocalDate()) {
        "$d \u00B7 ${timeText(st, use24h)} \u2013 ${timeText(en, use24h)}"
    } else {
        "$d \u00B7 ${timeText(st, use24h)} \u2013 " +
            en.format(DateTimeFormatter.ofPattern("EEE MMM d", Locale.getDefault())) + " " + timeText(en, use24h)
    }
}

internal fun relativeText(ev: CalEvent, day: LocalDate, now: LocalDateTime = LocalDateTime.now()): String {
    val today = now.toLocalDate()
    if (ev.allDay) {
        val dd = ChronoUnit.DAYS.between(today, day)
        return when {
            dd == 0L -> "Today"
            dd == 1L -> "Tomorrow"
            dd == -1L -> "Yesterday"
            dd > 1 -> "In $dd days"
            else -> "${-dd} days ago"
        }
    }
    val st = day.atTime(ev.startTime().toLocalTime())
    val en = st.plus(Duration.ofMillis((ev.end - ev.begin).coerceAtLeast(0)))
    return when {
        !now.isBefore(st) && now.isBefore(en) -> "Happening now"
        now.isBefore(st) -> {
            val m = Duration.between(now, st).toMinutes()
            val dd = ChronoUnit.DAYS.between(today, st.toLocalDate())
            when {
                m < 60 -> "In $m min"
                dd == 0L -> "In ${m / 60} h ${m % 60} min"
                dd == 1L -> "Tomorrow"
                else -> "In $dd days"
            }
        }
        st.toLocalDate() == today -> "Ended"
        else -> {
            val dd = ChronoUnit.DAYS.between(st.toLocalDate(), today)
            if (dd == 1L) "Yesterday" else "$dd days ago"
        }
    }
}

@Composable
private fun EventInfo(icon: ImageVector, label: String, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, Modifier.size(22.dp), tint = colors.onSurfaceVariant)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            content()
        }
    }
}

@Composable
fun EventDetailDialog(ev: CalEvent, day: LocalDate, s: AppSettings, onEdit: (CustomEvent) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val live by Prefs.settings.collectAsState()
    val custom = live.customEvents.firstOrNull { ev.customId.isNotEmpty() && it.id == ev.customId }
    var confirmDelete by remember(ev.customId) { mutableStateOf(false) }
    var showImage by remember(ev.customId) { mutableStateOf(false) }
    ReturnWhenIdle(s.homeReturnSec, minSeconds = 60) { onDismiss() }
    if (ev.customId.isNotEmpty() && custom == null) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }

    DeckTextSize(TextArea.EVENT_DETAILS) {
        val colors = MaterialTheme.colorScheme
        val type = MaterialTheme.typography
        Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.padding(16.dp).widthIn(max = 540.dp).fillMaxWidth().heightIn(max = 640.dp).trackTouches(),
                shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainerHigh, contentColor = colors.onSurface) {
                Column(Modifier.padding(horizontal = 18.dp, vertical = 10.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Event details", style = type.titleMedium, modifier = Modifier.weight(1f))
                        if (custom != null) {
                            IconButton(onClick = { onEdit(custom) }) { Icon(Icons.Filled.Edit, "Edit event") }
                            IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Delete event", tint = colors.error) }
                        }
                        IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Close event details") }
                    }
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = 8.dp)) {
                        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.padding(top = 8.dp).size(12.dp).background(Color(ev.color or 0xFF000000.toInt()), CircleShape))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(ev.title, style = type.headlineSmall.merge(bidiStyle()))
                                Text(whenText(ev, day, s.use24h), style = type.bodyLarge)
                                val p = HebrewDate.partsOf(day)
                                val heb = if (s.hebrewDateHebrew) "${HebrewDate.letters(p.day)} ${p.monthHe} ${HebrewDate.letters(p.year)}" else "${p.day} ${p.monthName} ${p.year}"
                                Text(heb, style = type.bodyMedium.merge(bidiStyle()), color = colors.primary)
                                val rel = relativeText(ev, day)
                                Text(rel, style = type.labelLarge, color = if (rel == "Happening now" || rel.startsWith("In ") && rel.endsWith("min")) Palette.Good else colors.onSurfaceVariant)
                            }
                        }
                        if (custom != null && custom.repeat != Repeat.NONE) EventInfo(Icons.Filled.Refresh, "Repeats") {
                            val since = custom.date.format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault()))
                            Text("${custom.repeat.label}, since $since", style = type.bodyMedium)
                        }
                        val place = custom?.location ?: ev.location
                        if (place.isNotBlank()) EventInfo(Icons.Filled.LocationOn, "Location") { Text(place, style = type.bodyMedium.merge(bidiStyle())) }
                        val notes = custom?.notes ?: ev.description
                        if (notes.isNotBlank()) EventInfo(Icons.Filled.List, "Notes") { Text(notes, style = type.bodyMedium.merge(bidiStyle())) }
                        if (custom != null && custom.hebrewDateRaw.isNotBlank()) EventInfo(Icons.Filled.DateRange, "Date on the invitation") {
                            Text(custom.hebrewDateRaw, style = type.bodyMedium.merge(bidiStyle()))
                        }
                        if (custom != null && custom.showInClock && s.eventsInClock) EventInfo(Icons.Filled.Notifications, "Clock reminder") {
                            Text(if (custom.daysBefore == 0) "Shown in red next to the clock on the day" else "Shown in red next to the clock from ${custom.daysBefore} day${if (custom.daysBefore == 1) "" else "s"} before", style = type.bodyMedium)
                        }
                        EventInfo(Icons.Filled.DateRange, "Calendar") {
                            Text(ev.calendarName.ifBlank { "Calendar" }, style = type.bodyMedium)
                            if (custom == null) Text("Edit this event in the tablet's calendar app.", style = type.bodySmall, color = colors.onSurfaceVariant)
                        }
                        if (custom != null && custom.imagePath.isNotBlank()) EventInfo(Icons.Filled.Info, "Invitation photo") {
                            InviteImage(custom.imagePath, Modifier.widthIn(max = 200.dp).fillMaxWidth().heightIn(max = 260.dp)) { showImage = true }
                            Text("Tap to enlarge", style = type.bodySmall, color = colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        if (confirmDelete && custom != null) AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(if (custom.repeat != Repeat.NONE) "Delete event and all repeats?" else "Delete event?") },
            text = { Text("The backup copy in the tablet calendar and any invitation photo are removed too.") },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Keep") } },
            confirmButton = { TextButton(onClick = { EventStore.delete(context, custom); onDismiss() }) { Text("Delete", color = colors.error) } },
        )
        if (showImage && custom != null && custom.imagePath.isNotBlank()) InviteImageViewer(custom.imagePath) { showImage = false }
    }
}
