@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.camdeck.data.Prefs
import kotlinx.coroutines.delay

@Composable
fun AppRoot(activity: MainActivity) {
    val settings by Prefs.settings.collectAsState()
    var screen by rememberSaveable { mutableStateOf("dash") }
    var askPin by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(Palette.Bg).trackTouches()) {
        when (screen) {
            "settings" -> {
                BackHandler { screen = "dash" }
                ReturnWhenIdle(if (settings.homeReturnSec > 0) settings.homeReturnSec else 600, minSeconds = 120) { screen = "dash" }
                DeckTextSize(TextArea.SETTINGS) { SettingsScreen(activity, settings, onClose = { screen = "dash" }) }
            }
            else -> DeckTextSize(TextArea.DASHBOARD) {
                Dashboard(activity = activity, settings = settings,
                    onOpenSettings = { if (settings.pin.isBlank()) screen = "settings" else askPin = true })
            }
        }
        if (askPin) {
            ReturnWhenIdle(60) { askPin = false }
            PinDialog(expected = settings.pin, onSuccess = { askPin = false; screen = "settings" }, onDismiss = { askPin = false })
        }
    }
}

/** Big touch-friendly keypad. Locks out for 30 s after 5 wrong tries. */
@Composable
fun PinDialog(expected: String, onSuccess: () -> Unit, onDismiss: () -> Unit) {
    var entered by remember { mutableStateOf("") }
    var wrong by remember { mutableIntStateOf(0) }
    var lockedUntil by remember { mutableLongStateOf(0L) }
    var message by remember { mutableStateOf("Enter PIN") }
    val colors = MaterialTheme.colorScheme

    LaunchedEffect(lockedUntil) {
        while (SystemClock.elapsedRealtime() < lockedUntil) {
            message = "Too many tries. Wait ${((lockedUntil - SystemClock.elapsedRealtime()) / 1000) + 1}s"
            delay(500)
        }
        if (lockedUntil != 0L) message = "Enter PIN"
    }

    fun press(d: String) {
        if (SystemClock.elapsedRealtime() < lockedUntil) return
        if (entered.length >= 12) return
        entered += d
        if (entered.length >= expected.length) {
            if (entered == expected) onSuccess() else {
                wrong++
                entered = ""
                message = "Wrong PIN"
                if (wrong >= 5) {
                    wrong = 0
                    lockedUntil = SystemClock.elapsedRealtime() + 30_000
                }
            }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainerHigh, contentColor = colors.onSurface,
            modifier = Modifier.padding(12.dp).widthIn(max = 340.dp).fillMaxWidth().trackTouches()) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(message, color = if (message == "Enter PIN") colors.onSurface else colors.error,
                    style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    repeat(expected.length.coerceIn(4, 12)) { i ->
                        Box(Modifier.size(10.dp).background(if (i < entered.length) colors.primary else colors.outline, CircleShape))
                    }
                }
                val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("\u2715", "0", "\u232B"))
                rows.forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { key ->
                            val digit = key[0].isDigit()
                            Surface(onClick = {
                                when (key) {
                                    "\u2715" -> onDismiss()
                                    "\u232B" -> entered = entered.dropLast(1)
                                    else -> press(key)
                                }
                            }, shape = MaterialTheme.shapes.large,
                                color = if (digit) colors.secondaryContainer else colors.surfaceContainerHighest,
                                contentColor = if (digit) colors.onSecondaryContainer else colors.onSurface,
                                modifier = Modifier.weight(1f).heightIn(min = 54.dp).semantics {
                                    if (!digit) contentDescription = if (key == "\u2715") "Close PIN keypad" else "Delete last digit"
                                }) {
                                Box(Modifier.padding(6.dp), contentAlignment = Alignment.Center) {
                                    Text(key, style = MaterialTheme.typography.headlineSmall, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
