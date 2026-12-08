@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

/** The calendar day an event starts on (all-day events are stored at UTC midnight, like Android). */
internal fun CalEvent.startDay(): LocalDate =
    Instant.ofEpochMilli(begin).atZone(if (allDay) ZoneOffset.UTC else ZoneId.systemDefault()).toLocalDate()

internal fun CalEvent.startTime(): LocalDateTime = Instant.ofEpochMilli(begin).atZone(ZoneId.systemDefault()).toLocalDateTime()
internal fun CalEvent.endTime(): LocalDateTime = Instant.ofEpochMilli(end).atZone(ZoneId.systemDefault()).toLocalDateTime()

internal fun timeText(t: LocalDateTime, use24h: Boolean): String =
    t.format(DateTimeFormatter.ofPattern(if (use24h) "HH:mm" else "h:mm a", Locale.US))

/** "Tuesday, December 8 · 7:00 PM – 9:00 PM", or "Tuesday, December 8 · All day". */
internal fun whenText(ev: CalEvent, day: LocalDate, use24h: Boolean): String {
    val d = day.format(DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.getDefault()))
    if (ev.allDay) return "$d \u00B7 All day"
    val st = ev.startTime()
    val en = ev.endTime()
    return if (en.toLocalDate() == st.toLocalDate()) {
        "$d \u00B7 ${timeText(st, use24h)} \u2013 ${timeText(en, use24h)}"
    } else {
        // Runs past midnight: say when it ends.
        "$d \u00B7 ${timeText(st, use24h)} \u2013 " +
            en.format(DateTimeFormatter.ofPattern("EEE MMM d", Locale.getDefault())) + " " + timeText(en, use24h)
    }
}

/** "Now", "In 25 min", "In 3 h", "Tomorrow", "In 5 days", "Ended", "Yesterday", "3 days ago". */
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
private fun InfoRow(icon: String, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.width(40.dp), contentAlignment = Alignment.TopCenter) { Text(icon, fontSize = 18.sp) }
        Column(Modifier.weight(1f)) { content() }
    }
}

/**
 * Tapping an event opens this card, laid out like Google Calendar's event view: the event's
 * colour and title at the top, then one row per detail (when, Hebrew date, place, notes,
 * repeat, calendar) and Edit / Delete for events made in CamDeck. Tablet-calendar events are
 * read-only here; edit those in the tablet's calendar app.
 *
 * [day] is the day the event was tapped on, which matters for repeating events.
 */
@Composable
fun EventDetailDialog(ev: CalEvent, day: LocalDate, s: AppSettings, onEdit: (CustomEvent) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val live by Prefs.settings.collectAsState()
    val custom: CustomEvent? = if (ev.customId.isNotEmpty()) live.customEvents.firstOrNull { it.id == ev.customId } else null
    var confirmDelete by remember { mutableStateOf(false) }
    var showImage by remember { mutableStateOf(false) }
    val color = Color(ev.color or 0xFF000000.toInt())

    ReturnWhenIdle(s.homeReturnSec, minSeconds = 60) { onDismiss() }

    // The event was deleted (here or by its editor): nothing left to show.
    if (ev.customId.isNotEmpty() && custom == null) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .trackTouches()
                .width(540.dp)
                .heightIn(max = 640.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(Palette.Surface)
                .border(1.dp, Palette.Stroke, RoundedCornerShape(28.dp))
                .padding(horizontal = 18.dp, vertical = 12.dp)
        ) {
            // Action bar, like Google Calendar: edit / delete on the right, close at the end.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                if (custom != null) {
                    TextButton(onClick = { onEdit(custom) }) { Text("\u270E Edit", fontSize = 15.sp) }
                    TextButton(onClick = { confirmDelete = true }) { Text("\uD83D\uDDD1 Delete", color = Palette.Bad, fontSize = 15.sp) }
                }
                TextButton(onClick = onDismiss) { Text("\u2715", fontSize = 18.sp) }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.Top) {
                    Box(Modifier.width(40.dp).padding(top = 8.dp), contentAlignment = Alignment.TopCenter) {
                        Box(Modifier.size(18.dp).clip(RoundedCornerShape(5.dp)).background(color))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(ev.title, color = Palette.Text, fontSize = 26.sp, fontWeight = FontWeight.Normal, lineHeight = 32.sp, style = bidiStyle())
                        Text(whenText(ev, day, s.use24h), color = Palette.Text, fontSize = 15.sp, modifier = Modifier.padding(top = 4.dp))
                        val p = HebrewDate.partsOf(day)
                        Text(
                            if (s.hebrewDateHebrew) "${HebrewDate.letters(p.day)} ${p.monthHe} ${HebrewDate.letters(p.year)}" else "${p.day} ${p.monthName} ${p.year}",
                            color = Palette.Accent, fontSize = 14.sp
                        )
                        val rel = relativeText(ev, day)
                        Text(
                            rel, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                            color = if (rel == "Happening now" || rel.startsWith("In ") && rel.endsWith("min")) Palette.Good else Palette.TextDim
                        )
                    }
                }
                Spacer(Modifier.padding(top = 6.dp))
                if (custom != null && custom.repeat != Repeat.NONE) {
                    InfoRow("\uD83D\uDD01") {
                        val since = custom.date.format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault()))
                        Text("${custom.repeat.label}, since $since", color = Palette.Text, fontSize = 15.sp)
                    }
                }
                val place = custom?.location ?: ev.location
                if (place.isNotBlank()) {
                    InfoRow("\uD83D\uDCCD") { Text(place, color = Palette.Text, fontSize = 15.sp, style = bidiStyle()) }
                }
                val notes = custom?.notes ?: ev.description
                if (notes.isNotBlank()) {
                    InfoRow("\u2261") { Text(notes, color = Palette.Text, fontSize = 15.sp, style = bidiStyle()) }
                }
                if (custom != null && custom.hebrewDateRaw.isNotBlank()) {
                    InfoRow("\u05D0") { Text("On the invitation: ${custom.hebrewDateRaw}", color = Palette.TextDim, fontSize = 14.sp, style = bidiStyle()) }
                }
                if (custom != null && custom.showInClock && s.eventsInClock) {
                    InfoRow("\uD83D\uDD14") {
                        Text(
                            if (custom.daysBefore == 0) "Shown in red next to the clock on the day"
                            else "Shown in red next to the clock from ${custom.daysBefore} day${if (custom.daysBefore == 1) "" else "s"} before",
                            color = Palette.Text, fontSize = 15.sp
                        )
                    }
                }
                InfoRow("\uD83D\uDCC5") {
                    Text(ev.calendarName.ifBlank { "Calendar" }, color = Palette.Text, fontSize = 15.sp)
                    if (custom == null) Text("Edit this event in the tablet's calendar app.", color = Palette.TextDim, fontSize = 12.sp)
                }
                if (custom != null && custom.imagePath.isNotBlank()) {
                    InfoRow("\uD83D\uDDBC") {
                        InviteImage(custom.imagePath, Modifier.width(200.dp).heightIn(max = 260.dp)) { showImage = true }
                        Text("Tap to enlarge", color = Palette.TextDim, fontSize = 11.sp)
                    }
                }
            }
            if (confirmDelete && custom != null) {
                Column(
                    Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(12.dp)).background(Palette.Card).padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        "Delete \u201C${custom.title}\u201D" + if (custom.repeat != Repeat.NONE) " and all its repeats?" else "?",
                        color = Palette.Text, fontSize = 15.sp, style = bidiStyle()
                    )
                    Text("The backup copy in the tablet calendar and any invitation photo are removed too.", color = Palette.TextDim, fontSize = 12.sp)
                    Row {
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { confirmDelete = false }) { Text("Keep") }
                        TextButton(onClick = {
                            EventStore.delete(context, custom)
                            onDismiss()
                        }) { Text("Delete", color = Palette.Bad) }
                    }
                }
            }
        }
    }
    if (showImage && custom != null && custom.imagePath.isNotBlank()) InviteImageViewer(custom.imagePath) { showImage = false }
}
