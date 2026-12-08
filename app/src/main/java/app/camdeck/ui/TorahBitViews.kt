@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.camdeck.data.AiKeys
import app.camdeck.data.ExtraPrefs
import app.camdeck.data.Prefs
import app.camdeck.info.TorahBits
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate

/** Gold, used for the two Torah buttons so they read as one family. */
private val Gold = Color(0xFFE0B45A)

/**
 * Small round-cornered button for the clock bar and calendar: a light bulb for a fact about the
 * Hebrew date, a scroll + "Vort" (Fridays, or every day in test mode) for a vort on the parsha.
 */
@Composable
fun TorahChip(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Text(
        label, color = Gold, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(Gold.copy(alpha = 0.14f))
            .clickable { onClick() }
            .padding(horizontal = 7.dp, vertical = 2.dp)
    )
}

/** True when the vort button shows: Fridays, or every day while the vort test mode is on. */
fun isVortDay(today: LocalDate = LocalDate.now()): Boolean =
    today.dayOfWeek == DayOfWeek.FRIDAY || ExtraPrefs.current.vortTestMode

/**
 * The Friday a vort is for: today on Friday, otherwise the coming Friday. Used by the test mode so
 * a test on Sunday asks for the coming Shabbos's parsha instead of showing last week's saved vort.
 */
fun vortDate(today: LocalDate = LocalDate.now()): LocalDate {
    var d = today
    while (d.dayOfWeek != DayOfWeek.FRIDAY) d = d.plusDays(1)
    return d
}

/**
 * The fact / vort card. Shows the saved answer for this date (or this week) if there is one, so
 * reopening costs nothing; otherwise asks for one automatically, if any requests are left today.
 * "Another one" asks again and uses one of today's requests.
 *
 * Text direction: each block is laid out by what most of it is written in (see [Bidi.style]), so
 * an English fact that starts with a Hebrew date no longer comes out right to left and scrambled.
 */
@Composable
fun TorahBitDialog(kind: TorahBits.Kind, date: LocalDate, rolledEvening: Boolean, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val tick by TorahBits.tick.collectAsState()
    val key = if (kind == TorahBits.Kind.FACT) TorahBits.factKey(date) else TorahBits.vortKey(date)
    var bit by remember(key) { mutableStateOf(TorahBits.saved(key)) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val left = remember(tick) { TorahBits.left(kind) }

    fun request() {
        if (loading) return
        loading = true
        error = ""
        scope.launch {
            try {
                bit = if (kind == TorahBits.Kind.FACT) TorahBits.newFact(Prefs.current, date, rolledEvening)
                else TorahBits.newVort(Prefs.current, date)
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            }
            loading = false
        }
    }
    // Nothing saved yet: ask straight away (when allowed).
    LaunchedEffect(key) { if (bit == null && TorahBits.left(kind) > 0) request() }

    ReturnWhenIdle(Prefs.current.homeReturnSec, minSeconds = 180) { onDismiss() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .trackTouches()
                .width(600.dp)
                .heightIn(max = 660.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(Palette.Surface)
                .border(1.dp, Gold.copy(alpha = 0.5f), RoundedCornerShape(26.dp))
                .padding(horizontal = 20.dp, vertical = 14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (kind == TorahBits.Kind.FACT) "\uD83D\uDCA1" else "\uD83D\uDCDC", fontSize = 22.sp)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (kind == TorahBits.Kind.FACT) "On this Hebrew date" else "A vort for the Shabbos table",
                        color = Gold, fontSize = 14.sp, fontWeight = FontWeight.SemiBold
                    )
                    bit?.forLabel?.takeIf { it.isNotBlank() }?.let { Text(Bidi.ltrLine(it), color = Palette.TextDim, fontSize = 12.sp) }
                }
                TextButton(onClick = onDismiss) { Text("\u2715", fontSize = 18.sp) }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = 6.dp)) {
                val b = bit
                when {
                    loading -> Row(Modifier.fillMaxWidth().padding(vertical = 30.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(color = Gold, strokeWidth = 3.dp, modifier = Modifier.size(28.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(if (kind == TorahBits.Kind.FACT) "Looking for something interesting\u2026" else "Preparing a vort\u2026", color = Palette.TextDim, fontSize = 15.sp)
                    }
                    b != null -> {
                        Text(
                            b.title, color = Palette.Text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, lineHeight = 30.sp,
                            style = Bidi.style(b.title), modifier = Modifier.fillMaxWidth()
                        )
                        if (kind == TorahBits.Kind.VORT && b.extra.isNotBlank()) {
                            Text(
                                b.extra, color = Gold, fontSize = 16.sp, lineHeight = 24.sp, style = Bidi.style(b.extra),
                                modifier = Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                    .background(Gold.copy(alpha = 0.10f)).padding(12.dp)
                            )
                        }
                        Text(
                            b.body, color = Palette.Text, fontSize = 17.sp, lineHeight = 26.sp, style = Bidi.style(b.body),
                            modifier = Modifier.padding(top = 10.dp).fillMaxWidth()
                        )
                        if (b.takeaway.isNotBlank()) {
                            val arrow = if (Bidi.isRtl(b.takeaway)) "\u2190 " else "\u2192 "
                            Text(
                                arrow + b.takeaway, color = Palette.Accent, fontSize = 16.sp, fontWeight = FontWeight.Medium, lineHeight = 24.sp,
                                style = Bidi.style(b.takeaway), modifier = Modifier.padding(top = 10.dp).fillMaxWidth()
                            )
                        }
                        val meta = Bidi.join(
                            listOf(
                                if (kind == TorahBits.Kind.FACT) b.extra else "",
                                if (b.source.isNotBlank()) "Source: " + Bidi.inLtr(b.source) else "",
                            ).filter { it.isNotBlank() },
                            "  \u00B7  ", rtl = false
                        )
                        if (meta.isNotBlank()) Text(meta, color = Palette.TextDim, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
                        Text(
                            "Written by AI. It's asked to stick to well-documented facts and real sources, but check before repeating it as fact.",
                            color = Palette.TextDim, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                    left <= 0 -> Text(
                        "You've used today's ${TorahBits.DAILY_LIMIT} ${if (kind == TorahBits.Kind.FACT) "facts" else "vorts"}. " +
                            "More tomorrow, or reset in Settings \u2192 Zmanim.",
                        color = Palette.TextDim, fontSize = 15.sp, textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp)
                    )
                }
                if (error.isNotBlank()) Text(error, color = Palette.Warn, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp))
            }
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "$left of ${TorahBits.DAILY_LIMIT} left today",
                    color = if (left > 0) Palette.TextDim else Palette.Warn, fontSize = 12.sp, modifier = Modifier.weight(1f)
                )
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

/** Settings → Zmanim: what the two buttons do, today's use, the reset button and the vort test mode. */
@Composable
fun TorahBitsSettings() {
    val tick by TorahBits.tick.collectAsState()
    val factLeft = remember(tick) { TorahBits.left(TorahBits.Kind.FACT) }
    val vortLeft = remember(tick) { TorahBits.left(TorahBits.Kind.VORT) }
    val hasKey = AiKeys.hasAny(Prefs.current)
    val x = ExtraPrefs.current
    var testing by remember { mutableStateOf(false) }
    if (testing) TorahBitDialog(TorahBits.Kind.VORT, vortDate(), false) { testing = false }
    SectionHeader(
        "5. Fact of the day & Friday vort",
        "\uD83D\uDCA1 next to the Hebrew date: an interesting fact about that date. \uD83D\uDCDC Vort (Fridays only): a vort on the parsha for the Shabbos table."
    )
    SettingsCard {
        Text("Left today: $factLeft of ${TorahBits.DAILY_LIMIT} facts \u00B7 $vortLeft of ${TorahBits.DAILY_LIMIT} vorts", color = Palette.Text, fontSize = 15.sp)
        Hint(
            "Each is limited to ${TorahBits.DAILY_LIMIT} new requests a day; the count starts again at midnight. Reopening a date's fact or this week's vort shows the saved one and doesn't count. " +
                "They use the AI service and keys from Settings \u2192 AI & API keys (with backups)."
        )
        if (!hasKey) Hint("No AI key set yet, so the buttons will say how to set it up.")
        OutlinedButton(onClick = { TorahBits.resetLimits() }, modifier = Modifier.padding(vertical = 6.dp)) {
            Text("Reset today's limits")
        }
        ThinDivider()
        SwitchRow(
            "Vort test mode",
            "Shows the \uD83D\uDCDC Vort button every day, not only on Fridays, so you can try it. It asks for the coming Shabbos's parsha. Turn off when you're done.",
            x.vortTestMode
        ) { v -> ExtraPrefs.update { it.copy(vortTestMode = v) } }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { testing = true }) { Text("Try a vort now") }
            Text("Uses one of today's vorts unless one is already saved for this week.", color = Palette.TextDim, fontSize = 12.sp, modifier = Modifier.weight(1f))
        }
    }
}
