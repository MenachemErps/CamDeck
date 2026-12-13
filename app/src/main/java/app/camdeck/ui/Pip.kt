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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.camdeck.AppState
import app.camdeck.data.AppSettings
import app.camdeck.data.CameraConfig
import app.camdeck.player.CameraSession
import app.camdeck.player.StreamState
import app.camdeck.util.EventLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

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
 * The setting lives in its own small preference file, so it doesn't touch the main settings or their export.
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
 * camera is gone, or when it is the main camera itself. Tap it to enlarge, tap again to shrink.
 */
@Composable
fun PipOverlay(mainId: String, settings: AppSettings, modifier: Modifier) {
    val context = LocalContext.current
    remember { PipPrefs.init(context) }
    val cfg by PipPrefs.config.collectAsState()
    val cam = settings.cameras.firstOrNull { it.id == cfg.cameraId && it.url.isNotBlank() } ?: return
    if (cam.id == mainId) return
    val url = if (cfg.useSubStream) cam.subUrl.ifBlank { cam.url } else cam.url
    var big by remember(cam.id) { mutableStateOf(false) }
    BoxWithConstraints(modifier) {
        val width = maxWidth * ((if (big) 55 else cfg.sizePct) / 100f)
        val align = when (cfg.corner) {
            0 -> Alignment.TopStart
            1 -> Alignment.TopEnd
            2 -> Alignment.BottomStart
            else -> Alignment.BottomEnd
        }
        PipVideo(cam, url, settings, onTap = { big = !big }, modifier = Modifier.align(align).padding(12.dp).width(width).aspectRatio(16f / 9f))
    }
}

@Composable
private fun PipVideo(camera: CameraConfig, url: String, settings: AppSettings, onTap: () -> Unit, modifier: Modifier) {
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
        if (!live) Box(Modifier.fillMaxSize().background(Color(0xD90A0E13)))
        Text(
            if (live) camera.name else camera.name + if (status.state == StreamState.PLAYING) " \u00B7 starting" else " \u00B7 connecting",
            color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.BottomStart).padding(6.dp)
                .background(Color(0x99000000), RoundedCornerShape(50)).padding(horizontal = 7.dp, vertical = 2.dp)
        )
        Box(Modifier.fillMaxSize().pointerInput(onTap) { detectTapGestures(onTap = { onTap() }) })
    }
}

/** Settings \u2192 Cameras \u2192 Small second camera. */
@Composable
fun PipSettings(s: AppSettings) {
    val context = LocalContext.current
    remember { PipPrefs.init(context) }
    val cfg by PipPrefs.config.collectAsState()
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
            SwitchRow("Use the low-res stream", "Uses the camera's grid stream when it has one, to save Wi-Fi.", cfg.useSubStream) { v ->
                PipPrefs.update { it.copy(useSubStream = v) }
            }
            Hint("Shown when one camera fills the camera area, not over the grid of several. To see it only as the small picture, turn off Show on display for that camera. Tap the small picture to enlarge it, tap again to shrink. It has its own player and no sound, so if it can't connect the main camera isn't affected.")
        }
    }
}
