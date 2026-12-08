package app.camdeck.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import app.camdeck.AppState
import kotlinx.coroutines.delay

/**
 * Records every touch in this window as activity, without consuming it. Pop-ups are separate
 * windows, so each pop-up's root uses this too.
 */
fun Modifier.trackTouches(): Modifier = this.pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            awaitPointerEvent(PointerEventPass.Initial)
            AppState.touch()
        }
    }
}

/**
 * Calls [onIdle] once nobody has touched the screen (or changed a setting) for [seconds].
 * 0 = never. [minSeconds] gives screens where people type (Settings) a longer minimum.
 */
@Composable
fun ReturnWhenIdle(seconds: Int, minSeconds: Int = 0, onIdle: () -> Unit) {
    val cb by rememberUpdatedState(onIdle)
    LaunchedEffect(seconds, minSeconds) {
        if (seconds <= 0) return@LaunchedEffect
        val limit = maxOf(seconds, minSeconds) * 1000L
        while (true) {
            delay(2_000)
            // While another app (camera, photo picker) is open for CamDeck, nothing here closes:
            // closing the screen that launched it would lose the photo it sends back.
            if (AppState.isSuppressed()) {
                AppState.touch()
                continue
            }
            if (AppState.idleMs() > limit) {
                cb()
                break
            }
        }
    }
}
