package app.camdeck.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.camdeck.AppState
import app.camdeck.data.CustomEvent
import app.camdeck.data.Prefs
import app.camdeck.data.Repeat
import app.camdeck.info.EventStore
import app.camdeck.info.HebrewDate
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Let the first strong character set the paragraph direction for mixed Hebrew and English. */
@Composable
fun bidiStyle(): TextStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Content)

@Composable
fun EventEditorDialog(
    initial: CustomEvent?,
    day: LocalDate,
    onDismiss: () -> Unit,
    draft: CustomEvent? = null,
    review: List<String> = emptyList(),
) {
    DeckTextSize(TextArea.EVENT_EDITOR) { EventEditorContent(initial, day, onDismiss, draft, review) }
}

/**
 * Dec 16: when the end time picked is not after the start time, a warning line says so under the time buttons. Saving is still allowed (an event
 * that runs past midnight may be meant), but it no longer goes through without a word.
 */
@Composable
private fun EventEditorContent(initial: CustomEvent?, day: LocalDate, onDismiss: () -> Unit,
    draft: CustomEvent?, review: List<String>) {
    val context = LocalContext.current
    val s = Prefs.current
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val pickerTheme = if (colors.background.luminance() > 0.5f) android.R.style.Theme_Material_Light_Dialog_Alert
        else android.R.style.Theme_Material_Dialog_Alert
    var e by remember(initial, draft, day) { mutableStateOf(initial ?: draft ?: CustomEvent(date = day)) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showImage by remember { mutableStateOf(false) }
    val timeFmt = remember(s.use24h) { DateTimeFormatter.ofPattern(if (s.use24h) "HH:mm" else "h:mm a", Locale.US) }

    ReturnWhenIdle(s.homeReturnSec, minSeconds = if (draft != null) 300 else 120) { onDismiss() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.padding(12.dp)) {
            val widePhoto = e.imagePath.isNotBlank() && maxWidth >= 620.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            @Composable fun Photo() {
                Column(Modifier.widthIn(max = 190.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    InviteImage(e.imagePath, Modifier.fillMaxWidth().heightIn(max = if (widePhoto) 300.dp else 140.dp)) { showImage = true }
                    Text("Tap to enlarge", color = colors.onSurfaceVariant, style = type.labelSmall)
                    TextButton(onClick = { e = e.copy(imagePath = "") }) { Text("Remove photo") }
                }
            }
            Surface(Modifier.widthIn(max = if (widePhoto) 720.dp else 520.dp).fillMaxWidth().heightIn(max = 680.dp).trackTouches(),
                shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainerHigh, contentColor = colors.onSurface) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(when { draft != null -> "Check the scanned event"; initial == null -> "Add event"; else -> "Edit event" },
                            style = type.titleLarge, modifier = Modifier.weight(1f))
                        IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Close event editor") }
                    }
                    Row(Modifier.weight(1f, fill = false), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        if (widePhoto) Photo()
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!widePhoto && e.imagePath.isNotBlank()) Photo()
                            if (review.isNotEmpty()) Surface(shape = MaterialTheme.shapes.medium, color = colors.tertiaryContainer,
                                contentColor = colors.onTertiaryContainer, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("Please check before saving", style = type.titleSmall)
                                    review.forEach { Text(it, style = type.bodySmall.merge(bidiStyle())) }
                                }
                            }
                            OutlinedTextField(e.title, { e = e.copy(title = it); AppState.touch() }, label = { Text("Title") },
                                singleLine = true, modifier = Modifier.fillMaxWidth(), textStyle = bidiStyle())
                            val p = HebrewDate.partsOf(e.date)
                            FlowRowSimple(listOf<@Composable () -> Unit>(
                                { OutlinedButton(onClick = {
                                    DatePickerDialog(context, pickerTheme, { _, y, m, d -> e = e.copy(date = LocalDate.of(y, m + 1, d)) },
                                        e.date.year, e.date.monthValue - 1, e.date.dayOfMonth).show()
                                }) { Text(e.date.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.getDefault()))) } },
                                { Text(if (s.hebrewDateHebrew) "${HebrewDate.letters(p.day)} ${p.monthHe}" else "${p.day} ${p.monthName}",
                                    color = colors.primary, style = type.bodyMedium.merge(bidiStyle()), modifier = Modifier.padding(vertical = 12.dp)) }
                            ))
                            if (e.hebrewDateRaw.isNotBlank()) Text("On the card: ${e.hebrewDateRaw}", color = colors.onSurfaceVariant, style = type.bodySmall.merge(bidiStyle()))
                            SwitchRow("All day", null, e.start == null) { allDay ->
                                e = if (allDay) e.copy(start = null, end = null) else e.copy(start = LocalTime.of(9, 0), end = LocalTime.of(10, 0))
                            }
                            val st = e.start
                            if (st != null) {
                                val en = e.end ?: st.plusHours(1)
                                FlowRowSimple(listOf<@Composable () -> Unit>(
                                    { OutlinedButton(onClick = {
                                        TimePickerDialog(context, pickerTheme, { _, h, m ->
                                            val ns = LocalTime.of(h, m)
                                            val len = e.end?.let { Duration.between(st, it) } ?: Duration.ofHours(1)
                                            e = e.copy(start = ns, end = ns.plus(if (len.isNegative || len.isZero) Duration.ofHours(1) else len))
                                        }, st.hour, st.minute, s.use24h).show()
                                    }) { Text("From ${st.format(timeFmt)}") } },
                                    { OutlinedButton(onClick = {
                                        TimePickerDialog(context, pickerTheme, { _, h, m -> e = e.copy(end = LocalTime.of(h, m)) }, en.hour, en.minute, s.use24h).show()
                                    }) { Text("To ${en.format(timeFmt)}") } }
                                ))
                                // An end that is not after the start is allowed (it may be meant to run past midnight) but is said out loud.
                                if (!en.isAfter(st)) Text(
                                    "The end time isn't after the start time. Check it before saving.",
                                    color = Palette.Warn, style = type.bodySmall
                                )
                            }
                            OutlinedTextField(e.location, { e = e.copy(location = it); AppState.touch() }, label = { Text("Place (optional)") },
                                singleLine = true, modifier = Modifier.fillMaxWidth(), textStyle = bidiStyle())
                            ChoiceRow("Repeats", Repeat.entries.map { it to it.label }, e.repeat) { e = e.copy(repeat = it) }
                            SwitchRow("Show in red next to the time", "Adds the event to the clock when event reminders are enabled.", e.showInClock) { e = e.copy(showInClock = it) }
                            if (e.showInClock) SliderRow("Start showing it", e.daysBefore, 0..14, 1,
                                { if (it == 0) "On the day" else "$it day${if (it == 1) "" else "s"} before" }) { e = e.copy(daysBefore = it) }
                            OutlinedTextField(e.notes, { e = e.copy(notes = it); AppState.touch() }, label = { Text("Notes (optional)") },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp), textStyle = bidiStyle())
                            if (!EventStore.canWrite(context)) Hint("Saved in CamDeck. To keep a backup copy in the tablet calendar, allow calendar access in Settings > Calendar & events.")
                        }
                    }
                    HorizontalDivider(Modifier.padding(top = 8.dp), color = colors.outlineVariant)
                    FlowRowSimple(listOf<@Composable () -> Unit>(
                        { if (initial != null) TextButton(onClick = { confirmDelete = true }) { Text("Delete", color = colors.error) } },
                        { TextButton(onClick = onDismiss) { Text(if (draft != null) "Discard" else "Cancel") } },
                        { Button(enabled = e.title.isNotBlank(), onClick = {
                            listOf(initial?.imagePath.orEmpty(), draft?.imagePath.orEmpty()).distinct()
                                .filter { it.isNotBlank() && it != e.imagePath }.forEach { path ->
                                    try { File(path).delete() } catch (_: Exception) {}
                                }
                            EventStore.save(context, e)
                            onDismiss()
                        }) { Text("Save") } }
                    ))
                }
            }
        }
    }
    if (confirmDelete && initial != null) AlertDialog(onDismissRequest = { confirmDelete = false },
        title = { Text(if (e.repeat != Repeat.NONE) "Delete event and all repeats?" else "Delete event?") },
        text = { Text("The backup copy in the tablet calendar and any invitation photo are removed too.") },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Keep") } },
        confirmButton = { TextButton(onClick = { EventStore.delete(context, initial); onDismiss() }, ) { Text("Delete", color = colors.error) } })
    if (showImage && e.imagePath.isNotBlank()) InviteImageViewer(e.imagePath) { showImage = false }
}
