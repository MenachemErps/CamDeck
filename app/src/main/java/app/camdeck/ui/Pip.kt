package app.camdeck.ui

import android.content.Context
import android.content.SharedPreferences
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.camdeck.AppState
import app.camdeck.data.AppSettings
import app.camdeck.data.CameraConfig
import app.camdeck.player.CameraSession
import app.camdeck.player.StreamState
import app.camdeck.protect.ProtectPrefs
import app.camdeck.util.EventLog
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** How long the small camera must be without a new picture before it is covered. A shorter gap shows nothing at all. */
private const val PIP_COVER_AFTER_MS = 8_000L

/**
 * Small second camera ("picture in picture") in a corner of the main camera, for example the side camera over the front
 * door. Optional, off by default (Settings \u2192 Cameras).
 *
 * Isolation: it has its own [CameraSession] (own player, own reconnects), never plays sound, and defaults to the
 * camera's low-res grid stream. If it can't be created or can't connect, it shows a small dark box (or nothing) and the
 * main camera is untouched. It is only drawn when one camera fills the camera area, not over the grid of several.
 *
 * Drawing order: the main camera is a SurfaceView, and a second SurfaceView on top of it has no guaranteed order (it
 * could sit behind the big picture and never show). The small camera's session is created as an overlay, so its
 * player draws on a surface that always stays above the main camera.
 *
 * No blinking (Dec 13): the dark cover used to follow the session's "live" flag, which turns false after only a few
 * seconds without a new picture. A low-resolution stream with a long gap between keyframes does that again and again, so
 * the cover and its "connecting" label flashed on and off over a working picture. The cover now appears only after
 * [PIP_COVER_AFTER_MS] without a picture (or before the first one) and goes away the moment pictures are back, so a short
 * gap just shows the last picture. The camera's name is not drawn over the small picture at all (it covered most of it);
 * it shows only while the picture is enlarged, and inside the cover when there is no picture to hide.
 * When the picture really is missing for that long, the event log (Settings \u2192 Diagnostics) says so once, and again
 * when it returns, next to the session's own reconnect lines.
 *
 * Shrinks by itself (Dec 13): an enlarged picture goes back to small after the same "Close the big picture after" time
 * the detection pictures use ([app.camdeck.protect.ProtectConfig.closeSeconds], 30 s by default, 5 s to 5 min), so it
 * never stays over the main camera. Tapping it again shrinks it sooner. The timer starts when it is enlarged.
 *
 * Dec 16: the cover's text is 11 sp (it was 10), and the picture is a button for TalkBack with the camera's name and what a tap does
 * (it was a touch layer that only a finger could use).
 *
 * The setting lives in its own small preference file, so it doesn't touch the main settings or their export. The timer
 * is the one setting it borrows, from the UniFi preferences file; it is also shown in this camera's settings.
 */
data class PipConfig(
    val cameraId: String = "",
    val corner: Int = 3,      // 0 top left, 1 top right, 2 bottom left, 3 bottom right
    val sizePct: Int = 28,    // width as a share of the main camera
    val useSubStream: Boolean = true,
)

object PipPrefs {
    private var sp: SharedPreferences? = null
    private val _config = MutableStateFlow(PipConfig())
    val config: StateFlow<PipConfig> = _config

    @Synchronized
    fun init(context: Context) {
        if (sp != null) return
        try {
            val p = context.applicationContext.getSharedPreferences("pip", Context.MODE_PRIVATE)
            sp = p
            _config.value = PipConfig(
                cameraId = p.getString("cam", "") ?: "",
                corner = p.getInt("corner", 3).coerceIn(0, 3),
                sizePct = p.getInt("size", 28).coerceIn(15, 45),
                useSubStream = p.getBoolean("sub", true),
            )
        } catch (e: Exception) {
            EventLog.log("PiP", "Couldn't read the small-camera setting: ${e.javaClass.simpleName}")
        }
    }

    fun update(change: (PipConfig) -> PipConfig) {
        val n = change(_config.value).let { it.copy(corner = it.corner.coerceIn(0, 3), sizePct = it.sizePct.coerceIn(15, 45)) }
        _config.value = n
        try {
            sp?.edit()?.putString("cam", n.cameraId)?.putInt("corner", n.corner)?.putInt("size", n.sizePct)?.putBoolean("sub", n.useSubStream)?.apply()
        } catch (e: Exception) {
            EventLog.log("PiP", "Couldn't save the small-camera setting: ${e.javaClass.simpleName}")
        }
    }
}

/**
 * Draws the small camera over the main camera [mainId], in the chosen corner. Nothing when it's off, when the chosen
 * camera is gone, or when it is the main camera itself. Tap it to enlarge; it shrinks again when tapped or by itself after
 * the "close the big picture after" time.
 */
@Composable
fun PipOverlay(mainId: String, settings: AppSettings, modifier: Modifier) {
    val context = LocalContext.current
    remember { PipPrefs.init(context); ProtectPrefs.init(context); true }
    val cfg by PipPrefs.config.collectAsState()
    val timer by ProtectPrefs.config.collectAsState()
    val cam = settings.cameras.firstOrNull { it.id == cfg.cameraId && it.url.isNotBlank() } ?: return
    if (cam.id == mainId) return
    val url = if (cfg.useSubStream) cam.subUrl.ifBlank { cam.url } else cam.url
    var big by remember(cam.id) { mutableStateOf(false) }
    // Goes back to small by itself, so an enlarged picture never stays over the main camera. Starts when it is enlarged;
    // a tap that shrinks it first ends this early; a changed time restarts it.
    val shrinkAfterMs = timer.closeSeconds.coerceIn(5, 300) * 1000L
    LaunchedEffect(big, shrinkAfterMs) {
        if (big) {
            delay(shrinkAfterMs)
            big = false
        }
    }
    BoxWithConstraints(modifier) {
        val width = maxWidth * ((if (big) 55 else cfg.sizePct) / 100f)
        val align = when (cfg.corner) {
            0 -> Alignment.TopStart
            1 -> Alignment.TopEnd
            2 -> Alignment.BottomStart
            else -> Alignment.BottomEnd
        }
        PipVideo(
            cam, url, settings, showName = big, onTap = { big = !big },
            modifier = Modifier.align(align).padding(12.dp).width(width).aspectRatio(16f / 9f)
        )
    }
}

@Composable
private fun PipVideo(camera: CameraConfig, url: String, settings: AppSettings, showName: Boolean, onTap: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val started by AppState.activityStarted.collectAsState()
    // Same as the main tile: a fresh player after each return from the background (the old video surface is gone).
    var generation by remember { mutableIntStateOf(0) }
    LaunchedEffect(started) { if (!started) generation++ }
    val session = remember(camera, url, settings.stallTimeoutSec, settings.freezeWarnSec, generation) {
        try {
            CameraSession(
                context, camera.copy(audio = false), url,
                stallTimeoutMs = settings.stallTimeoutSec.coerceIn(5, 300) * 1000L,
                periodicRestartMs = 0L,
                freezeWarnMs = settings.freezeWarnSec.coerceIn(2, 30) * 1000L,
                overlay = true,
            )
        } catch (e: Exception) {
            EventLog.log("PiP", "Small camera ${camera.name} couldn't start: ${e.javaClass.simpleName}")
            null
        }
    } ?: return
    DisposableEffect(session) {
        onDispose { try { session.release() } catch (_: Exception) {} }
    }
    LaunchedEffect(session, started) {
        try { if (started) session.start() else session.stop() } catch (e: Exception) {
            EventLog.log("PiP", "Small camera ${camera.name}: ${e.javaClass.simpleName}")
        }
    }
    val status by session.status.collectAsState()
    val health by session.health.collectAsState()
    val live = status.state == StreamState.PLAYING && health.live

    // The cover only goes on after a long gap in the pictures (and stays on until they are back), so a short gap, which the
    // session's strict "live" flag reports after a few seconds, never makes the picture flash. Starts covered: nothing to hide yet.
    var covered by remember(session) { mutableStateOf(true) }
    var dropLogged by remember(session) { mutableStateOf(false) }
    LaunchedEffect(session, live) {
        if (live) {
            covered = false
            if (dropLogged) {
                dropLogged = false
                EventLog.log("PiP", camera.name + ": the picture is back")
            }
        } else if (!covered) {
            delay(PIP_COVER_AFTER_MS)
            covered = true
            dropLogged = true
            EventLog.log("PiP", camera.name + ": no new picture for " + PIP_COVER_AFTER_MS / 1000 + " s (" + status.state.name.lowercase() + ")")
        }
    }

    val shape = RoundedCornerShape(14.dp)
    Box(modifier.clip(shape).background(Color.Black).border(1.5.dp, Color(0x66FFFFFF), shape)) {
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
        if (covered) {
            // There is no picture to hide here, so the name and the state fit inside the box.
            Box(Modifier.fillMaxSize().background(Color(0xD90A0E13)), contentAlignment = Alignment.Center) {
                Text(
                    camera.name + "\n" + if (status.state == StreamState.PLAYING) "waiting for a picture" else "connecting",
                    color = Color.White, fontSize = 11.sp, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(6.dp)
                )
            }
        } else if (showName) {
            // Only while enlarged: the small picture is too small for a label.
            Text(
                camera.name,
                color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomStart).padding(8.dp)
                    .background(Color(0x99000000), RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }
        // The touch layer is a button for TalkBack: the camera's name, and what a tap does.
        Box(
            Modifier.fillMaxSize().pointerInput(onTap) { detectTapGestures(onTap = { onTap() }) }.semantics {
                contentDescription = camera.name + ", small camera"
                role = Role.Button
                onClick(label = if (showName) "Make the small camera small again" else "Enlarge the small camera") { onTap(); true }
            }
        )
    }
}

/** Settings \u2192 Cameras \u2192 Small second camera. */
@Composable
fun PipSettings(s: AppSettings) {
    val context = LocalContext.current
    remember { PipPrefs.init(context); ProtectPrefs.init(context); true }
    val cfg by PipPrefs.config.collectAsState()
    val timer by ProtectPrefs.config.collectAsState()
    SectionHeader("Small second camera", "A small live picture of another camera in a corner of the main camera.")
    SettingsCard {
        val options = listOf("" to "Off") + s.cameras.filter { it.url.isNotBlank() }.map { it.id to it.name }
        val selected = if (options.any { it.first == cfg.cameraId }) cfg.cameraId else ""
        ChoiceRow("Small camera", options, selected) { v -> PipPrefs.update { it.copy(cameraId = v) } }
        if (selected.isNotBlank()) {
            ChoiceRow("Corner", listOf(0 to "Top left", 1 to "Top right", 2 to "Bottom left", 3 to "Bottom right"), cfg.corner) { v ->
                PipPrefs.update { it.copy(corner = v) }
            }
            SliderRow("Size", cfg.sizePct, 15..45, 5, { "$it%" }) { v -> PipPrefs.update { it.copy(sizePct = v) } }
            SliderRow("Shrink the enlarged picture after", timer.closeSeconds, 5..300, 5, { if (it % 60 == 0) "${it / 60} min" else "$it s" }) { v ->
                ProtectPrefs.update { it.copy(closeSeconds = v) }
            }
            SwitchRow("Use the low-res stream", "Uses the camera's grid stream when it has one, to save Wi-Fi.", cfg.useSubStream) { v ->
                PipPrefs.update { it.copy(useSubStream = v) }
            }
            Hint("Shown when one camera fills the camera area, not over the grid of several. To see it only as the small picture, turn off Show on display for that camera. Tap the small picture to enlarge it (its name shows then); it shrinks again when you tap it, or by itself after the time above. That time is the same one as Close the big picture after for the detection pictures. It has its own player and no sound, so if it can't connect the main camera isn't affected. If the picture is missing for 8 seconds it is covered, and Settings \u2192 Diagnostics says so.")
        }
    }
}
