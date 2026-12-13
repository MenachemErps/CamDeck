package app.camdeck.ui

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.camdeck.data.AppSettings
import app.camdeck.data.CameraConfig
import app.camdeck.motion.FrameGrabber
import app.camdeck.motion.LocalMotion
import app.camdeck.motion.PictureGrabRules
import app.camdeck.player.CameraSession
import app.camdeck.player.StreamState
import app.camdeck.util.EventLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Which camera is being opened for a picture right now ("" = none), so Settings only ever opens one at a time: the buttons of the
 * other cameras are switched off while one is working.
 */
object PictureGrab {
    private val _active = MutableStateFlow("")
    val active: StateFlow<String> = _active

    internal fun set(cameraId: String) {
        _active.value = cameraId
    }

    internal fun clear(cameraId: String) {
        if (_active.value == cameraId) _active.value = ""
    }
}

private const val TAG = "Motion"

/**
 * "Get a picture now" for the zone and line editor. Settings replaces the home screen, so no camera is playing while it is open and
 * the detector (which only runs on the home screen) has no picture to give. This opens a short-lived player of its own for ONE
 * camera inside the settings card, waits until pictures are arriving, takes one with the same [FrameGrabber] the detector uses, saves
 * it where the editor looks for it ([LocalMotion.previewFile]) and closes the player again.
 *
 * Built on the small second camera's player ([PipVideo]'s recipe: its own [CameraSession], overlay mode, no sound, no periodic
 * restart), so it behaves the same way on libVLC and ExoPlayer. It cannot hurt anything else:
 *  - it exists only while the button's attempt is running, in Settings, where no other player of that camera is running;
 *  - it opens the camera's low-res stream when it has one (a picture for drawing doesn't need more);
 *  - it gives up after [PictureGrabRules.TOTAL_MS] and says why in plain words; a black picture (a surface not yet drawn) is
 *    not taken, the attempt just goes on;
 *  - the picture is written to a temporary file and renamed, so the editor never reads half of it;
 *  - every step is caught; [onResult] is called once with true, or false and a sentence for the screen;
 *  - the player is released when the attempt ends, is cancelled, or the screen is left.
 */
@Composable
fun MotionPictureGrab(camera: CameraConfig, settings: AppSettings, modifier: Modifier, onResult: (Boolean, String) -> Unit) {
    val context = LocalContext.current
    val report by rememberUpdatedState(onResult)
    val url = camera.subUrl.ifBlank { camera.url }
    if (url.isBlank()) {
        LaunchedEffect(camera.id) { report(false, "This camera has no stream address.") }
        return
    }
    val session = remember(camera.id, url, settings.stallTimeoutSec, settings.freezeWarnSec) {
        try {
            CameraSession(
                context, camera.copy(audio = false), url,
                stallTimeoutMs = settings.stallTimeoutSec.coerceIn(5, 300) * 1000L,
                periodicRestartMs = 0L,
                freezeWarnMs = settings.freezeWarnSec.coerceIn(2, 30) * 1000L,
                overlay = true,
            )
        } catch (e: Exception) {
            EventLog.log(TAG, "Picture for the zone editor: " + camera.name + " couldn't be opened: " + e.javaClass.simpleName)
            null
        }
    }
    if (session == null) {
        LaunchedEffect(camera.id) { report(false, "Couldn't open the camera.") }
        return
    }
    var phase by remember(session) { mutableStateOf("Connecting to " + camera.name + "\u2026") }

    DisposableEffect(camera.id) {
        PictureGrab.set(camera.id)
        onDispose { PictureGrab.clear(camera.id) }
    }
    DisposableEffect(session) {
        onDispose { try { session.release() } catch (_: Exception) {} }
    }

    LaunchedEffect(session) {
        var ok = false
        var text = ""
        try {
            session.start()
            val t0 = SystemClock.elapsedRealtime()
            var liveSince = 0L
            var last = ""
            while (isActive) {
                val now = SystemClock.elapsedRealtime()
                if (now - t0 > PictureGrabRules.TOTAL_MS) break
                val state = session.status.value.state
                val live = state == StreamState.PLAYING && session.health.value.live
                if (!live) {
                    liveSince = 0L
                    last = state.name.lowercase()
                    phase = "Connecting to " + camera.name + "\u2026"
                } else {
                    phase = "Taking the picture\u2026"
                    if (liveSince == 0L) liveSince = now
                    if (now - liveSince >= PictureGrabRules.SETTLE_MS) {
                        val grab = FrameGrabber.grab(session.player.view, PictureGrabRules.WIDTH)
                        val bmp = grab.bitmap
                        if (bmp == null) {
                            last = grab.error
                        } else if (PictureGrabRules.isBlack(FrameGrabber.luma(bmp))) {
                            last = "the picture is black"
                            bmp.recycle()
                        } else {
                            if (savePicture(context, camera.id, bmp)) ok = true else text = "The picture couldn't be saved on this tablet."
                            break
                        }
                    }
                }
                delay(PictureGrabRules.POLL_MS)
            }
            if (!ok && text.isEmpty()) text = PictureGrabRules.timeoutText(PictureGrabRules.TOTAL_MS / 1000, last)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            text = "Something went wrong (" + t.javaClass.simpleName + ")."
        }
        EventLog.log(TAG, "Picture for the zone editor: " + camera.name + ": " + if (ok) "saved" else text)
        report(ok, text)
    }

    val shape = RoundedCornerShape(12.dp)
    Box(modifier.clip(shape).background(Color.Black)) {
        key(session) {
            AndroidView(
                factory = { _ ->
                    val v = session.player.view
                    (v.parent as? ViewGroup)?.removeView(v)
                    v
                },
                modifier = Modifier.fillMaxSize()
            )
        }
        // The status sits over the video; the picture itself is taken from the video surface, so this text is never in it.
        Box(Modifier.fillMaxSize().background(Color(0x55000000)), contentAlignment = Alignment.Center) {
            Text(phase, color = Color.White, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(8.dp))
        }
    }
}

/** Writes [bmp] as the editor's picture (temporary file, then renamed) and frees it. False when it couldn't be saved. */
private suspend fun savePicture(context: Context, cameraId: String, bmp: Bitmap): Boolean = withContext(NonCancellable + Dispatchers.IO) {
    val target = LocalMotion.previewFile(context, cameraId)
    val tmp = File(target.parentFile, target.name + "." + System.nanoTime() + ".tmp")
    try {
        tmp.outputStream().use { out ->
            if (!bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)) throw IOException("compress failed")
        }
        if (tmp.renameTo(target)) {
            true
        } else {
            tmp.delete()
            false
        }
    } catch (_: Throwable) {
        try { tmp.delete() } catch (_: Throwable) {}
        false
    } finally {
        try { bmp.recycle() } catch (_: Throwable) {}
    }
}
