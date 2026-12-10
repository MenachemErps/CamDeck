@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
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
import app.camdeck.zemer.ZemerLock
import app.camdeck.zemer.ZemerPrefs
import kotlinx.coroutines.delay

/**
 * The keypad for the Zemer PIN. It looks like the Settings PIN pad but checks a different PIN (kept only as a salted hash), and its
 * wrong-try counter lives in [ZemerLock], so closing and reopening the screen doesn't give a fresh set of tries.
 */
@Composable
fun ZemerPinDialog(length: Int, onSuccess: () -> Unit, onDismiss: () -> Unit) {
    var entered by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("Enter the Zemer PIN") }
    var tick by remember { mutableIntStateOf(0) }
    val colors = MaterialTheme.colorScheme
    LaunchedEffect(tick) {
        while (ZemerLock.lockout.remainingMs(SystemClock.elapsedRealtime()) > 0) {
            message = "Too many tries. Wait ${ZemerLock.lockout.remainingMs(SystemClock.elapsedRealtime()) / 1000 + 1}s"
            delay(500)
        }
        if (message.startsWith("Too many")) message = "Enter the Zemer PIN"
    }
    fun press(d: String) {
        val now = SystemClock.elapsedRealtime()
        if (ZemerLock.lockout.remainingMs(now) > 0 || entered.length >= 12) return
        entered += d
        if (entered.length >= length) {
            val pin = entered
            entered = ""
            if (ZemerPrefs.checkPin(pin)) {
                ZemerLock.lockout.ok()
                onSuccess()
            } else {
                val wait = ZemerLock.lockout.fail(now)
                message = if (wait > 0) "Too many tries. Wait ${wait / 1000 + 1}s" else "Wrong PIN"
                tick++
            }
        }
    }
    val normal = message == "Enter the Zemer PIN"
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
