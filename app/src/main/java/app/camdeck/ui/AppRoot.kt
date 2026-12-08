@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.camdeck.data.Prefs
import kotlinx.coroutines.delay

@Composable
fun AppRoot(activity: MainActivity) {
    val settings by Prefs.settings.collectAsState()
    var screen by rememberSaveable { mutableStateOf("dash") }
    var askPin by remember { mutableStateOf(false) }

    Box(
        Modifier
            .fillMaxSize()
            .background(Palette.Bg)
            .trackTouches()
    ) {
        when (screen) {
            "settings" -> {
                BackHandler { screen = "dash" }
                // Back to the main screen when idle (Settings \u2192 Always on). Settings get at least
                // 2 minutes, since typing on the keyboard doesn't count as touching the screen.
                // With the timer off, 10 minutes is still the safety limit for a wall display.
                ReturnWhenIdle(if (settings.homeReturnSec > 0) settings.homeReturnSec else 600, minSeconds = 120) { screen = "dash" }
                SettingsScreen(activity, settings, onClose = { screen = "dash" })
            }
            else -> Dashboard(
                activity = activity,
                settings = settings,
                onOpenSettings = { if (settings.pin.isBlank()) screen = "settings" else askPin = true }
            )
        }
        if (askPin) {
            ReturnWhenIdle(60) { askPin = false }
            PinDialog(
                expected = settings.pin,
                onSuccess = { askPin = false; screen = "settings" },
                onDismiss = { askPin = false }
            )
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
        Surface(shape = RoundedCornerShape(28.dp), color = Palette.Surface, modifier = Modifier.width(340.dp).trackTouches()) {
            Column(
                Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(message, color = Palette.Text, fontSize = 20.sp, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    repeat(expected.length.coerceAtLeast(4)) { i ->
                        Box(
                            Modifier
                                .size(14.dp)
                                .background(if (i < entered.length) Palette.Accent else Palette.Stroke, CircleShape)
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("\u2715", "0", "\u232B"))
                rows.forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        row.forEach { key ->
                            Surface(
                                onClick = {
                                    when (key) {
                                        "\u2715" -> onDismiss()
                                        "\u232B" -> entered = entered.dropLast(1)
                                        else -> press(key)
                                    }
                                },
                                shape = CircleShape,
                                color = if (key.length == 1 && key[0].isDigit()) Palette.CardHi else Color.Transparent,
                                modifier = Modifier.size(76.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                    Text(key, color = Palette.Text, fontSize = 28.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
