package app.camdeck.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.AppState
import app.camdeck.kiosk.KioskHelper
import app.camdeck.util.DebugArea
import app.camdeck.util.DebugConfig
import app.camdeck.util.DebugLog
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The most that Share sends. Android passes the text of a share to the other app in one transaction of about 1 MB shared by everything
 * going on at that moment, and text is two bytes a character, so a long log can make starting the share fail with an exception. 60,000
 * characters (about 120 KB) is the newest few hundred lines, plenty for a problem report.
 */
private const val SHARE_MAX_CHARS = 60_000

/**
 * Settings \u2192 Diagnostics \u2192 More logging: one switch per area, how long each stays on, and a viewer. Everything is off until switched on;
 * see [DebugLog] for what it can and can't do. The card only looks at the clock every few seconds while it is open, and the viewer
 * (closed until asked for) reads a snapshot every two seconds only while it is showing.
 *
 * Dec 16: Clear asks first, like Clear on the Diagnostics log above it: the lines are what gets shared when something goes wrong, and there is
 * no getting them back.
 */
@Composable
fun DebugLogSettings(activity: MainActivity) {
    val cfg by DebugLog.state.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var show by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf<List<String>>(emptyList()) }
    var kept by remember { mutableIntStateOf(DebugLog.size()) }
    var confirmClear by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            kept = DebugLog.size()
            if (show) shown = DebugLog.snapshot(150)
            delay(if (show) 2_000L else 5_000L)
        }
    }
    SectionHeader(
        "More logging",
        "Optional and off by default. Switch on one area to write detailed lines about it while you look into a problem. Each one turns itself off after the time chosen below. It doesn't change how anything works and never records passwords or keys."
    )
    SettingsCard {
        DebugArea.entries.forEachIndexed { i, area ->
            if (i > 0) ThinDivider()
            val on = cfg.isOn(area, now)
            val sub = area.hint + if (on) " On until " + untilText(cfg.untilOf(area)) + "." else ""
            SwitchRow(area.title, sub, on) { v ->
                DebugLog.setOn(area, v)
                AppState.touch()
            }
        }
        ThinDivider()
        ChoiceRow(
            "Turn each one off by itself after",
            DebugConfig.HOUR_CHOICES.map { it to (if (it == 1) "1 hour" else "$it hours") },
            cfg.hours
        ) { v -> DebugLog.setHours(v) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
            OutlinedButton(onClick = { DebugLog.allOff() }, enabled = cfg.anyOn(now)) { Text("Turn all off") }
            OutlinedButton(onClick = {
                show = !show
                if (show) shown = DebugLog.snapshot(150)
            }) { Text(if (show) "Hide the lines" else "Show the lines") }
            OutlinedButton(onClick = {
                val text = DebugLog.text(SHARE_MAX_CHARS)
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text.ifEmpty { "(nothing logged)" })
                KioskHelper.openExternal(activity, Intent.createChooser(send, "Share CamDeck detail log"))
            }) { Text("Share") }
            OutlinedButton(onClick = { confirmClear = true }, enabled = kept > 0) { Text("Clear") }
        }
        Hint(
            "$kept lines kept (the newest 1,500). They are kept in the app's cache, not in backups, and cleared with the Clear button. " +
                "Share sends the newest 60,000 characters. " +
                "At most 120 lines a minute are kept per area; repeated lines are counted. Normal Diagnostics above is separate and unchanged."
        )
    }
    if (show) {
        SettingsCard {
            Text(
                if (shown.isEmpty()) "Nothing logged yet. Switch an area on, then use the app." else shown.asReversed().joinToString("\n"),
                color = Palette.TextDim, fontSize = 12.sp, fontFamily = FontFamily.Monospace, lineHeight = 16.sp
            )
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear the detailed log?") },
            text = { Text("The $kept lines are deleted and can't be brought back. Tap Share first if you want to keep them.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    DebugLog.clear()
                    shown = emptyList()
                    kept = 0
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

private fun untilText(ms: Long): String = SimpleDateFormat("h:mm a", Locale.US).format(Date(ms))
