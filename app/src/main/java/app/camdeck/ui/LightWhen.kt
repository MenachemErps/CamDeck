@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Plain-text helpers for the lighting screens (pure, tested in LightWhenTest). */
internal object LightWhen {
    /** Minutes either side of midnight that get the "check the day" warning. */
    const val MIDNIGHT_WINDOW = 30

    private val FULL = DateTimeFormatter.ofPattern("EEEE, MMM d 'at' h:mm a", Locale.US)

    /** "Friday, Dec 18 at 9:30 PM": the day, date and time with AM/PM, never ambiguous. */
    fun text(t: LocalDateTime): String = t.format(FULL)

    fun nearMidnight(minuteOfDay: Int, window: Int = MIDNIGHT_WINDOW): Boolean {
        val m = ((minuteOfDay % 1440) + 1440) % 1440
        return m >= 1440 - window || m < window
    }

    fun nearMidnight(t: LocalDateTime, window: Int = MIDNIGHT_WINDOW): Boolean = nearMidnight(t.hour * 60 + t.minute, window)
}

/** The lighting screen's frame: full screen, inset a little, with the same rounded corners as the other cards and dialogs. */
@Composable
internal fun LightSheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.fillMaxSize().padding(16.dp).trackTouches(),
            shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surface,
        ) { content() }
    }
}

/** A clock-face time picker with large AM / PM buttons. [minutes] is minutes after midnight. */
@Composable
internal fun LightTimePickerDialog(minutes: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val m = ((minutes % 1440) + 1440) % 1440
    val state = rememberTimePickerState(initialHour = m / 60, initialMinute = m % 60, is24Hour = false)
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.trackTouches()) {
            Column(Modifier.padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Pick a time", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                TimePicker(state = state)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Button(onClick = { onPick(state.hour * 60 + state.minute) }) { Text("OK") }
                }
            }
        }
    }
}

/** A calendar date picker, for setting a rule on any date. */
@Composable
internal fun LightDatePickerDialog(date: LocalDate, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val state = rememberDatePickerState(initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                val ms = state.selectedDateMillis
                if (ms != null) onPick(Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()) else onDismiss()
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) { DatePicker(state = state) }
}

/**
 * Where a rule will actually land: the next few times as "Friday, Dec 18 at 9:30 PM", and a warning when one is within
 * [LightWhen.MIDNIGHT_WINDOW] minutes of midnight, where it is easy to set it for the wrong day.
 */
@Composable
internal fun LightWhenPreview(times: List<LocalDateTime>, clockMinutes: Int?) {
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (times.isEmpty()) {
            Text("No time in the next two months.", color = cs.onSurfaceVariant, fontSize = 13.sp)
        } else {
            Text("Next: " + LightWhen.text(times.first()), color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            times.drop(1).forEach { Text("then " + LightWhen.text(it), color = cs.onSurfaceVariant, fontSize = 13.sp) }
        }
        val near = times.any { LightWhen.nearMidnight(it) } || (times.isEmpty() && clockMinutes != null && LightWhen.nearMidnight(clockMinutes))
        if (near) {
            Text(
                "\u26A0 This is close to midnight. Check the date above is the one you mean: after 12:00 AM it is already the next day.",
                color = Palette.Warn, fontSize = 13.sp
            )
        }
    }
}
