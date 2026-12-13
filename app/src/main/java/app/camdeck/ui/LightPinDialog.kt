@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import app.camdeck.lights.LightPin
import kotlinx.coroutines.delay

private const val LIGHT_PIN_PROMPT = "Enter the lighting PIN"

/**
 * The keypad for the lighting PIN. It looks like the Settings and Zemer pads but checks the lighting PIN (kept only as a salted hash),
 * and its wrong-try counter lives in [LightPin], so closing and reopening it doesn't give a fresh set of tries.
 */
@Composable
fun LightPinDialog(length: Int, onSuccess: () -> Unit, onDismiss: () -> Unit) {
    var entered by remember { mutableStateOf("") }
    var message by remember { mutableStateOf(LIGHT_PIN_PROMPT) }
    var tick by remember { mutableIntStateOf(0) }
    val colors = MaterialTheme.colorScheme
    LaunchedEffect(tick) {
        while (LightPin.lockout.remainingMs(SystemClock.elapsedRealtime()) > 0) {
            message = "Too many tries. Wait ${LightPin.lockout.remainingMs(SystemClock.elapsedRealtime()) / 1000 + 1}s"
            delay(500)
        }
        if (message.startsWith("Too many")) message = LIGHT_PIN_PROMPT
    }
    fun press(d: String) {
        val now = SystemClock.elapsedRealtime()
        if (LightPin.lockout.remainingMs(now) > 0 || entered.length >= 12) return
        entered += d
        if (entered.length >= length) {
            val pin = entered
            entered = ""
            if (LightPin.check(pin)) {
                LightPin.lockout.ok()
                onSuccess()
            } else {
                val wait = LightPin.lockout.fail(now)
                message = if (wait > 0) "Too many tries. Wait ${wait / 1000 + 1}s" else "Wrong PIN"
                tick++
            }
        }
    }
    val normal = message == LIGHT_PIN_PROMPT
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainerHigh, contentColor = colors.onSurface,
            modifier = Modifier.padding(12.dp).widthIn(max = 340.dp).fillMaxWidth().trackTouches()
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    message, color = if (normal) colors.onSurface else colors.error, style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    repeat(length.coerceIn(4, 8)) { i ->
                        Box(Modifier.size(10.dp).background(if (i < entered.length) colors.primary else colors.outline, CircleShape))
                    }
                }
                BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val diameter = ((maxWidth - 20.dp) / 3).coerceIn(48.dp, 72.dp)
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf("123", "456", "789", "\u27150\u232B").forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                row.forEach { key ->
                                    val digit = key.isDigit()
                                    Surface(
                                        onClick = {
                                            when (key) {
                                                '\u2715' -> onDismiss()
                                                '\u232B' -> entered = entered.dropLast(1)
                                                else -> press(key.toString())
                                            }
                                        },
                                        shape = CircleShape,
                                        color = if (digit) colors.primaryContainer else colors.tertiaryContainer,
                                        contentColor = if (digit) colors.onPrimaryContainer else colors.onTertiaryContainer,
                                        modifier = Modifier.size(diameter).semantics {
                                            if (!digit) contentDescription = if (key == '\u2715') "Close PIN keypad" else "Delete last digit"
                                        }
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(key.toString(), style = MaterialTheme.typography.headlineSmall, maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
