@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.List
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.camdeck.data.AiKeys
import app.camdeck.data.ExtraPrefs
import app.camdeck.data.Prefs
import app.camdeck.info.TorahBits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate

private fun torahIcon(vort: Boolean) = if (vort) Icons.Filled.List else Icons.Filled.DateRange

/** Keep the existing clock/calendar call sites and replace their emoji labels with compact actions. */
@Composable
fun TorahChip(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val vort = label.contains("vort", ignoreCase = true) || label.contains("\uD83D\uDCDC")
    val colors = MaterialTheme.colorScheme
    IconButton(onClick = onClick, modifier = modifier.size(48.dp)) {
        Surface(shape = CircleShape, color = colors.secondaryContainer, contentColor = colors.onSecondaryContainer) {
            Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                Icon(torahIcon(vort), if (vort) "Friday vort" else "Fact about this Hebrew date", Modifier.size(18.dp))
            }
        }
    }
}

fun isVortDay(today: LocalDate = LocalDate.now()): Boolean =
    today.dayOfWeek == DayOfWeek.FRIDAY || ExtraPrefs.current.vortTestMode

fun vortDate(today: LocalDate = LocalDate.now()): LocalDate {
    var d = today
    while (d.dayOfWeek != DayOfWeek.FRIDAY) d = d.plusDays(1)
    return d
}

@Composable
fun TorahBitDialog(kind: TorahBits.Kind, date: LocalDate, rolledEvening: Boolean, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val tick by TorahBits.tick.collectAsState()
    val vort = kind == TorahBits.Kind.VORT
    val key = if (vort) TorahBits.vortKey(date) else TorahBits.factKey(date)
    var bit by remember(key) { mutableStateOf(TorahBits.saved(key)) }
    var loading by remember(key) { mutableStateOf(false) }
    var error by remember(key) { mutableStateOf("") }
    val left = remember(tick, kind) { TorahBits.left(kind) }
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography

    fun request() {
        if (loading) return
        loading = true
        error = ""
        scope.launch {
            try {
                bit = if (vort) TorahBits.newVort(Prefs.current, date)
                else TorahBits.newFact(Prefs.current, date, rolledEvening)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            } finally {
                loading = false
            }
        }
    }
    LaunchedEffect(key) { if (bit == null && TorahBits.left(kind) > 0) request() }

    ReturnWhenIdle(Prefs.current.homeReturnSec, minSeconds = 180) { onDismiss() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.padding(16.dp).widthIn(max = 600.dp).fillMaxWidth().heightIn(max = 660.dp).trackTouches(),
            shape = MaterialTheme.shapes.extraLarge,
            color = colors.surfaceContainerHigh,
            contentColor = colors.onSurface
        ) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(shape = CircleShape, color = colors.secondaryContainer, contentColor = colors.onSecondaryContainer) {
                        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { Icon(torahIcon(vort), null) }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(if (vort) "Friday vort" else "On this Hebrew date", style = type.titleMedium)
                        bit?.forLabel?.takeIf { it.isNotBlank() }?.let {
                            Text(Bidi.ltrLine(it), color = colors.onSurfaceVariant, style = type.bodySmall)
                        }
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Close") }
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = 12.dp)) {
                    val b = bit
                    when {
                        loading -> Row(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(strokeWidth = 3.dp, modifier = Modifier.size(24.dp))
                            Text(if (vort) "Preparing a vort\u2026" else "Looking up this date\u2026", style = type.bodyMedium)
                        }
                        b != null -> {
                            Text(b.title, style = type.headlineSmall.merge(Bidi.style(b.title)), modifier = Modifier.fillMaxWidth())
                            if (vort && b.extra.isNotBlank()) {
                                Surface(
                                    modifier = Modifier.padding(top = 12.dp).fillMaxWidth(),
                                    shape = MaterialTheme.shapes.medium,
                                    color = colors.secondaryContainer,
                                    contentColor = colors.onSecondaryContainer
                                ) {
                                    Text(b.extra, style = type.bodyLarge.merge(Bidi.style(b.extra)), modifier = Modifier.padding(12.dp))
                                }
                            }
                            Text(b.body, style = type.bodyLarge.merge(Bidi.style(b.body)), modifier = Modifier.padding(top = 12.dp).fillMaxWidth())
                            if (b.takeaway.isNotBlank()) {
                                Text(b.takeaway, color = colors.primary, style = type.titleSmall.merge(Bidi.style(b.takeaway)), modifier = Modifier.padding(top = 12.dp).fillMaxWidth())
                            }
                            val meta = Bidi.join(
                                listOf(if (!vort) b.extra else "", if (b.source.isNotBlank()) "Source: " + Bidi.inLtr(b.source) else "").filter { it.isNotBlank() },
                                "  \u00B7  ", rtl = false
                            )
                            if (meta.isNotBlank()) Text(meta, color = colors.onSurfaceVariant, style = type.bodySmall, modifier = Modifier.padding(top = 12.dp))
                            Text("Written by AI. Check the facts and sources before sharing.", color = colors.onSurfaceVariant, style = type.bodySmall, modifier = Modifier.padding(top = 8.dp))
                        }
                        left <= 0 -> Text(
                            "You've used today's ${TorahBits.DAILY_LIMIT} ${if (vort) "vorts" else "facts"}. More tomorrow, or reset in Settings \u2192 Zmanim.",
                            color = colors.onSurfaceVariant, style = type.bodyMedium, textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp)
                        )
                    }
                    if (error.isNotBlank()) Text(error, color = colors.error, style = type.bodyMedium, modifier = Modifier.padding(top = 12.dp))
                }
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("$left of ${TorahBits.DAILY_LIMIT} left today", color = colors.onSurfaceVariant, style = type.bodySmall, modifier = Modifier.weight(1f))
                    if (bit != null || error.isNotBlank()) {
                        OutlinedButton(onClick = { request() }, enabled = left > 0 && !loading) {
                            Text(if (error.isNotBlank() && bit == null) "Try again" else "Another one")
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                    Button(onClick = onDismiss) { Text("Close") }
                }
            }
        }
    }
}

@Composable
fun TorahBitsSettings() {
    val tick by TorahBits.tick.collectAsState()
    val factLeft = remember(tick) { TorahBits.left(TorahBits.Kind.FACT) }
    val vortLeft = remember(tick) { TorahBits.left(TorahBits.Kind.VORT) }
    val hasKey = AiKeys.hasAny(Prefs.current)
    val x = ExtraPrefs.current
    var testing by remember { mutableStateOf(false) }
    if (testing) TorahBitDialog(TorahBits.Kind.VORT, vortDate(), false) { testing = false }
    SectionHeader("5. Fact of the day & Friday vort", "The calendar icon opens a fact about the Hebrew date. On Fridays, the list icon opens a vort for the Shabbos table.")
    SettingsCard {
        Text("Left today: $factLeft of ${TorahBits.DAILY_LIMIT} facts \u00B7 $vortLeft of ${TorahBits.DAILY_LIMIT} vorts", color = Palette.Text, style = MaterialTheme.typography.bodyLarge)
        Hint("Each is limited to ${TorahBits.DAILY_LIMIT} new requests a day. Reopening a saved answer doesn't count. Manage the provider and backup keys in Settings \u2192 AI & API keys.")
        if (!hasKey) Hint("No AI key set yet. Set one up in AI & API keys.")
        OutlinedButton(onClick = { TorahBits.resetLimits() }, modifier = Modifier.padding(vertical = 6.dp)) { Text("Reset today's limits") }
        ThinDivider()
        SwitchRow("Vort test mode", "Shows the Vort button every day and uses the coming Shabbos's parsha.", x.vortTestMode) { v ->
            ExtraPrefs.update { it.copy(vortTestMode = v) }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { testing = true }) { Text("Try a vort now") }
            Text("Uses one request unless this week's vort is already saved.", color = Palette.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        }
    }
}
