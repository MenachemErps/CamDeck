@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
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

/** Compact direct action used by the classic clock and calendar. With "Material 3 style buttons" on it is a [TorahM3Button] of the same size. */
@Composable
fun TorahChip(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val vort = label.contains("vort", ignoreCase = true) || label.contains("\uD83D\uDCDC")
    val kids = label.contains("kid", ignoreCase = true)
    if (torahM3Style()) {
        val kind = when { kids -> TorahBits.Kind.KIDS; vort -> TorahBits.Kind.VORT; else -> TorahBits.Kind.FACT }
        val description = when (kind) {
            TorahBits.Kind.KIDS -> "Fact for the children"
            TorahBits.Kind.VORT -> "Friday vort"
            TorahBits.Kind.FACT -> "Fact about this Hebrew date"
        }
        TorahM3Button(36.dp, kind, description, onClick, modifier)
        return
    }
    IconButton(onClick = onClick, modifier = modifier.size(36.dp)) {
        when {
            kids -> KidsIcon(28.dp, description = "Fact for the children")
            vort -> VortIcon(28.dp, description = "Friday vort")
            else -> FactIcon(28.dp, description = "Fact about this Hebrew date")
        }
    }
}

/** Icon for the kids' fact: a star, tinted like the other Torah icons' container content. */
@Composable
fun KidsIcon(size: Dp, description: String? = null) {
    Icon(Icons.Filled.Star, contentDescription = description, modifier = Modifier.size(size), tint = Palette.Accent)
}

fun isVortDay(today: LocalDate = LocalDate.now()): Boolean = today.dayOfWeek == DayOfWeek.FRIDAY || ExtraPrefs.current.vortTestMode

fun vortDate(today: LocalDate = LocalDate.now()): LocalDate {
    var d = today
    while (d.dayOfWeek != DayOfWeek.FRIDAY) d = d.plusDays(1)
    return d
}

@Composable
fun TorahBitDialog(kind: TorahBits.Kind, date: LocalDate, rolledEvening: Boolean, onDismiss: () -> Unit) {
    DeckTextSize(if (kind == TorahBits.Kind.VORT) TextArea.VORT else TextArea.FACT) {
        TorahBitDialogContent(kind, date, rolledEvening, onDismiss)
    }
}

@Composable
private fun TorahBitDialogContent(kind: TorahBits.Kind, date: LocalDate, rolledEvening: Boolean, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val tick by TorahBits.tick.collectAsState()
    val vort = kind == TorahBits.Kind.VORT
    val kids = kind == TorahBits.Kind.KIDS
    val key = TorahBits.keyFor(kind, date)
    val limit = TorahBits.limit(kind)
    var bit by remember(key) { mutableStateOf(TorahBits.saved(key)) }
    var loading by remember(key) { mutableStateOf(false) }
    var error by remember(key) { mutableStateOf("") }
    val left = remember(tick, kind) { TorahBits.left(kind) }
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val noun = when (kind) { TorahBits.Kind.VORT -> "vorts"; TorahBits.Kind.KIDS -> "kids' facts"; else -> "facts" }

    fun request() {
        if (loading) return
        loading = true
        error = ""
        scope.launch {
            try {
                bit = when (kind) {
                    TorahBits.Kind.VORT -> TorahBits.newVort(Prefs.current, date)
                    TorahBits.Kind.KIDS -> TorahBits.newKids(Prefs.current, date)
                    TorahBits.Kind.FACT -> TorahBits.newFact(Prefs.current, date, rolledEvening)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            } finally { loading = false }
        }
    }
    LaunchedEffect(key) { if (bit == null && TorahBits.left(kind) > 0) request() }
    ReturnWhenIdle(Prefs.current.homeReturnSec, minSeconds = 180) { onDismiss() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.padding(16.dp).widthIn(max = 600.dp).fillMaxWidth().heightIn(max = 660.dp).trackTouches(),
            shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainerHigh, contentColor = colors.onSurface) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(shape = CircleShape, color = colors.secondaryContainer, contentColor = colors.onSecondaryContainer) {
                        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                            // The Material 3 style uses the same one-color icon as its buttons, in the container's on-color.
                            if (torahM3Style()) Icon(torahGlyph(kind), contentDescription = null, modifier = Modifier.size(24.dp))
                            else when (kind) {
                                TorahBits.Kind.VORT -> VortIcon(28.dp)
                                TorahBits.Kind.KIDS -> KidsIcon(28.dp)
                                TorahBits.Kind.FACT -> FactIcon(28.dp)
                            }
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(when (kind) { TorahBits.Kind.VORT -> "Friday vort"; TorahBits.Kind.KIDS -> "For the children"; else -> "On this Hebrew date" }, style = type.titleMedium)
                        bit?.forLabel?.takeIf { it.isNotBlank() && !kids }?.let { Text(Bidi.ltrLine(it), color = colors.onSurfaceVariant, style = type.bodySmall) }
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Close") }
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = 12.dp)) {
                    val b = bit
                    when {
                        loading -> Row(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(strokeWidth = 3.dp, modifier = Modifier.size(24.dp))
                            Text(when (kind) { TorahBits.Kind.VORT -> "Preparing a vort\u2026"; TorahBits.Kind.KIDS -> "Finding something fun\u2026"; else -> "Looking up this date\u2026" }, style = type.bodyMedium)
                        }
                        b != null -> {
                            Text(b.title, style = type.headlineSmall.merge(Bidi.style(b.title)), modifier = Modifier.fillMaxWidth())
                            if (vort && b.extra.isNotBlank()) {
                                Surface(modifier = Modifier.padding(top = 12.dp).fillMaxWidth(), shape = MaterialTheme.shapes.medium,
                                    color = colors.secondaryContainer, contentColor = colors.onSecondaryContainer) {
                                    Text(b.extra, style = type.bodyLarge.merge(Bidi.style(b.extra)), modifier = Modifier.padding(12.dp))
                                }
                            }
                            Text(b.body, style = type.bodyLarge.merge(Bidi.style(b.body)), modifier = Modifier.padding(top = 12.dp).fillMaxWidth())
                            if (b.takeaway.isNotBlank()) {
                                if (kids) {
                                    Surface(modifier = Modifier.padding(top = 12.dp).fillMaxWidth(), shape = MaterialTheme.shapes.medium,
                                        color = colors.secondaryContainer, contentColor = colors.onSecondaryContainer) {
                                        Column(Modifier.padding(12.dp)) {
                                            Text("Ask the children", style = type.labelMedium)
                                            Text(b.takeaway, style = type.titleSmall.merge(Bidi.style(b.takeaway)))
                                        }
                                    }
                                } else {
                                    Text(b.takeaway, color = colors.primary, style = type.titleSmall.merge(Bidi.style(b.takeaway)), modifier = Modifier.padding(top = 12.dp).fillMaxWidth())
                                }
                            }
                            val meta = Bidi.join(listOf(if (kind == TorahBits.Kind.FACT) b.extra else "", if (b.source.isNotBlank()) "Source: " + Bidi.inLtr(b.source) else "").filter { it.isNotBlank() }, "  \u00B7  ", rtl = false)
                            if (meta.isNotBlank()) Text(meta, color = colors.onSurfaceVariant, style = type.bodySmall, modifier = Modifier.padding(top = 12.dp))
                            Text("Written by AI. Check the facts and sources before sharing.", color = colors.onSurfaceVariant, style = type.bodySmall, modifier = Modifier.padding(top = 8.dp))
                        }
                        left <= 0 -> Text("You've used today's $limit $noun. More tomorrow, or reset in Settings \u2192 Zmanim.",
                            color = colors.onSurfaceVariant, style = type.bodyMedium, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp))
                    }
                    if (error.isNotBlank()) Text(error, color = colors.error, style = type.bodyMedium, modifier = Modifier.padding(top = 12.dp))
                }
                Text("$left of $limit left today", color = colors.onSurfaceVariant, style = type.bodySmall, modifier = Modifier.padding(top = 12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                    if (bit != null || error.isNotBlank()) {
                        OutlinedButton(onClick = { request() }, enabled = left > 0 && !loading) { Text(if (error.isNotBlank() && bit == null) "Try again" else "Another one") }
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
    val kidsLeft = remember(tick) { TorahBits.left(TorahBits.Kind.KIDS) }
    val kidsOn by TorahBits.kidsButton.collectAsState()
    val hasKey = AiKeys.hasAny(Prefs.current)
    val x = ExtraPrefs.current
    var testing by remember { mutableStateOf(false) }
    var testingKids by remember { mutableStateOf(false) }
    if (testing) TorahBitDialog(TorahBits.Kind.VORT, vortDate(), false) { testing = false }
    if (testingKids) TorahBitDialog(TorahBits.Kind.KIDS, LocalDate.now(), false) { testingKids = false }
    SectionHeader("5. Fact of the day, Friday vort & kids' fact", "Tap the fact icon beside the Hebrew date. On Fridays or in test mode the vort icon appears under it. The kids' star shows when turned on below.")
    SettingsCard {
        Text("Left today: $factLeft of ${TorahBits.DAILY_LIMIT} facts \u00B7 $vortLeft of ${TorahBits.DAILY_LIMIT} vorts \u00B7 $kidsLeft of ${TorahBits.KIDS_LIMIT} kids' facts", color = Palette.Text, style = MaterialTheme.typography.bodyLarge)
        Hint("Facts and vorts are limited to ${TorahBits.DAILY_LIMIT} new requests a day, kids' facts to ${TorahBits.KIDS_LIMIT}. Reopening a saved answer doesn't count. Manage provider and backup keys in Settings \u2192 AI & API keys.")
        if (!hasKey) Hint("No AI key set yet. Set one up in AI & API keys.")
        OutlinedButton(onClick = { TorahBits.resetLimits() }, modifier = Modifier.padding(vertical = 6.dp)) { Text("Reset today's limits") }
        ThinDivider()
        if (expressive) Hint("Material 3 Expressive enables tonal buttons. Your usual button choice returns when you turn it off.")
        else SwitchRow("Material 3 style buttons", "Shows the fact, vort and kids' buttons as Material 3 tonal buttons with one-color icons, in the theme's colors. Off uses the original icons.", x.torahM3Buttons) { v -> ExtraPrefs.update { it.copy(torahM3Buttons = v) } }
        ThinDivider()
        SwitchRow("Vort test mode", "Makes Vort available every day and uses the coming Shabbos's parsha.", x.vortTestMode) { v -> ExtraPrefs.update { it.copy(vortTestMode = v) } }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { testing = true }) { Text("Try a vort now") }
            Text("Uses one request unless this week's vort is already saved.", color = Palette.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        }
        ThinDivider()
        SwitchRow("Kids' fact button", "A star on the clock with a short, fun fact for children: Torah stories, mitzvos, Yamim Tovim, the Aleph-Beis, or a wonder of Hashem's world. Written to fit a Torah outlook; topics like the age of the world, other religions or pop culture are left out.", kidsOn) { v -> TorahBits.setKidsButton(v) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { testingKids = true }) { Text("Try a kids' fact") }
            Text("Uses one request unless today's is already saved.", color = Palette.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        }
    }
}
