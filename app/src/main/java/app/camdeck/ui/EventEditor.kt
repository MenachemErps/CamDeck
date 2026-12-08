@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

/**
 * Text that may be Hebrew, English or both: the paragraph direction follows the first strong
 * letter, so "חתונת משה ושרה, 123 Main St" lines up right-to-left and "Bar Mitzvah, אולם X" left-to-right.
 */
@Composable
fun bidiStyle(): TextStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Content)

/**
 * Add or edit an event. Saved in CamDeck right away and backed up to the tablet calendar in the
 * background.
 *  - [initial] = an existing event to edit, or null for a new one on [day].
 *  - [draft] = a new event already filled in (from a scanned invitation). It isn't saved until
 *    the user taps Save; [review] lists what they should check first.
 * New hand-made events start as all-day; turn "All day" off to pick times.
 */
@Composable
fun EventEditorDialog(
    initial: CustomEvent?,
    day: LocalDate,
    onDismiss: () -> Unit,
    draft: CustomEvent? = null,
    review: List<String> = emptyList(),
) {
    val context = LocalContext.current
    val s = Prefs.current
    var e by remember { mutableStateOf(initial ?: draft ?: CustomEvent(date = day)) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showImage by remember { mutableStateOf(false) }
    val isNew = initial == null
    val timeFmt = DateTimeFormatter.ofPattern(if (s.use24h) "HH:mm" else "h:mm a", Locale.US)

    ReturnWhenIdle(s.homeReturnSec, minSeconds = if (draft != null) 300 else 120) { onDismiss() }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .trackTouches()
                .width(if (e.imagePath.isNotBlank()) 720.dp else 520.dp)
                .heightIn(max = 680.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Palette.Surface)
                .border(1.dp, Palette.Stroke, RoundedCornerShape(24.dp))
                .padding(18.dp)
        ) {
            Text(
                when {
                    draft != null -> "Check the scanned event"
                    isNew -> "Add event"
                    else -> "Edit event"
                },
                color = Palette.Text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold
            )
            Row(Modifier.weight(1f, fill = false).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                if (e.imagePath.isNotBlank()) {
                    Column(Modifier.width(190.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        InviteImage(e.imagePath, Modifier.fillMaxWidth().heightIn(max = 300.dp)) { showImage = true }
                        Text("Tap to enlarge", color = Palette.TextDim, fontSize = 11.sp)
                        TextButton(onClick = { e = e.copy(imagePath = "") }) { Text("Remove photo", color = Palette.TextDim, fontSize = 12.sp) }
                    }
                }
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (review.isNotEmpty()) {
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(Palette.Warn.copy(alpha = 0.14f)).padding(10.dp)
                        ) {
                            Text("Please check before saving", color = Palette.Warn, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            review.forEach { Text("\u2022 $it", color = Palette.Text, fontSize = 13.sp, style = bidiStyle()) }
                        }
                    }
                    OutlinedTextField(
                        e.title, { e = e.copy(title = it); AppState.touch() },
                        label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        textStyle = bidiStyle()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            DatePickerDialog(context, { _, y, m, d -> e = e.copy(date = LocalDate.of(y, m + 1, d)) },
                                e.date.year, e.date.monthValue - 1, e.date.dayOfMonth).show()
                        }) { Text(e.date.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.getDefault()))) }
                        val p = HebrewDate.partsOf(e.date)
                        Text(
                            if (s.hebrewDateHebrew) "${HebrewDate.letters(p.day)} ${p.monthHe}" else "${p.day} ${p.monthName}",
                            color = Palette.Accent, fontSize = 14.sp
                        )
                    }
                    if (e.hebrewDateRaw.isNotBlank()) {
                        Text("On the card: ${e.hebrewDateRaw}", color = Palette.TextDim, fontSize = 13.sp, style = bidiStyle())
                    }
                    SwitchRow("All day", null, e.start == null) { allDay ->
                        e = if (allDay) e.copy(start = null, end = null) else e.copy(start = LocalTime.of(9, 0), end = LocalTime.of(10, 0))
                    }
                    val st = e.start
                    if (st != null) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("From", color = Palette.TextDim)
                            OutlinedButton(onClick = {
                                TimePickerDialog(context, { _, h, m ->
                                    val ns = LocalTime.of(h, m)
                                    // keep the same length when the start moves
                                    val len = e.end?.let { Duration.between(st, it) } ?: Duration.ofHours(1)
                                    e = e.copy(start = ns, end = ns.plus(if (len.isNegative || len.isZero) Duration.ofHours(1) else len))
                                }, st.hour, st.minute, s.use24h).show()
                            }) { Text(st.format(timeFmt)) }
                            Text("to", color = Palette.TextDim)
                            val en = e.end ?: st.plusHours(1)
                            OutlinedButton(onClick = {
                                TimePickerDialog(context, { _, h, m -> e = e.copy(end = LocalTime.of(h, m)) }, en.hour, en.minute, s.use24h).show()
                            }) { Text(en.format(timeFmt)) }
                        }
                    }
                    OutlinedTextField(
                        e.location, { e = e.copy(location = it); AppState.touch() },
                        label = { Text("Place (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        textStyle = bidiStyle()
                    )
                    ChoiceRow("Repeats", Repeat.entries.map { it to it.label }, e.repeat) { v -> e = e.copy(repeat = v) }
                    SwitchRow(
                        "Show in red next to the time",
                        "On the clock bar, beside the date. It never covers the zmanim; they share the space.",
                        e.showInClock
                    ) { v -> e = e.copy(showInClock = v) }
                    if (e.showInClock) {
                        SliderRow("Start showing it", e.daysBefore, 0..14, 1, { if (it == 0) "On the day" else "$it day${if (it == 1) "" else "s"} before" }) { v ->
                            e = e.copy(daysBefore = v)
                        }
                    }
                    OutlinedTextField(
                        e.notes, { e = e.copy(notes = it); AppState.touch() },
                        label = { Text("Notes (optional)") }, modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp),
                        textStyle = bidiStyle()
                    )
                    if (!EventStore.canWrite(context)) {
                        Hint("Saved in CamDeck. To also keep a backup copy in the tablet's calendar, allow calendar access in Settings \u2192 Calendar & events.")
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!isNew) {
                    TextButton(onClick = { confirmDelete = true }) { Text("Delete", color = Palette.Bad) }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text(if (draft != null) "Discard" else "Cancel") }
                Spacer(Modifier.width(6.dp))
                Button(enabled = e.title.isNotBlank(), onClick = {
                    // An edit that removed the photo deletes the stored file too.
                    val oldPath = initial?.imagePath.orEmpty()
                    if (oldPath.isNotBlank() && oldPath != e.imagePath) {
                        try { File(oldPath).delete() } catch (_: Exception) {}
                    }
                    // A scanned draft whose photo was removed before saving: delete that file too.
                    val draftPath = draft?.imagePath.orEmpty()
                    if (draftPath.isNotBlank() && draftPath != e.imagePath) {
                        try { File(draftPath).delete() } catch (_: Exception) {}
                    }
                    EventStore.save(context, e)
                    onDismiss()
                }) { Text("Save") }
            }
            if (confirmDelete) {
                Column(
                    Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(12.dp)).background(Palette.Card).padding(10.dp)
                ) {
                    Text(
                        "Delete \u201C${e.title}\u201D" + if (e.repeat != Repeat.NONE) " and all its repeats?" else "?",
                        color = Palette.Text, fontSize = 15.sp, style = bidiStyle()
                    )
                    Text("The backup copy in the tablet calendar and any invitation photo are removed too.", color = Palette.TextDim, fontSize = 12.sp)
                    Row {
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { confirmDelete = false }) { Text("Keep") }
                        TextButton(onClick = {
                            initial?.let { EventStore.delete(context, it) }
                            onDismiss()
                        }) { Text("Delete", color = Palette.Bad) }
                    }
                }
            }
        }
    }
    if (showImage && e.imagePath.isNotBlank()) InviteImageViewer(e.imagePath) { showImage = false }
}
