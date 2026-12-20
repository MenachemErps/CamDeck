package app.camdeck.ui

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.AppState
import app.camdeck.info.ImmichMemories
import app.camdeck.motion.LocalMotion
import app.camdeck.motion.LocalMotionPrefs
import app.camdeck.motion.MotionAiPrefs
import app.camdeck.motion.MotionEngine
import app.camdeck.protect.Detection
import app.camdeck.protect.DetectionCrossMerge
import app.camdeck.protect.DetectionCrossPrefs
import app.camdeck.protect.DetectionFocus
import app.camdeck.protect.ClipPhase
import app.camdeck.protect.ClipPrefs
import app.camdeck.protect.ClipRules
import app.camdeck.protect.DetectionGroupPrefs
import app.camdeck.protect.ProtectClips
import app.camdeck.protect.DetectionLimits
import app.camdeck.protect.DetectionStore
import app.camdeck.protect.Focus
import app.camdeck.protect.ProtectEvents
import app.camdeck.protect.ProtectPrefs
import app.camdeck.protect.StripSide
import app.camdeck.protect.collapseDetections
import app.camdeck.util.EventLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** How far below the top of the camera the strip starts. */
private val STRIP_TOP = 40.dp

/**
 * Keeps the UniFi detection feed running while the display is on screen and the feature is on. Placed once, on the
 * dashboard. Off, or with no address or key, it doesn't connect at all.
 *
 * It also starts the saving of recent detections ([DetectionStore], docs/detections.md) while UniFi detections or movement
 * detection is on, so the strip is still there after the app restarts or updates, and removes what it saved when both are off.
 *
 * If the saved API key couldn't be unlocked at start-up (the tablet's key store is sometimes not ready right after a boot), it is tried
 * again every 15 seconds for about five minutes, so the detections come on by themselves instead of staying off until the app restarts.
 */
@Composable
fun ProtectEventsRunner() {
    val context = LocalContext.current
    remember { ProtectPrefs.init(context); LocalMotionPrefs.init(context); true }
    val cfg by ProtectPrefs.config.collectAsState()
    val motion by LocalMotionPrefs.config.collectAsState()
    val started by AppState.activityStarted.collectAsState()
    val keepOn = cfg.enabled || motion.values.any { it.enabled }
    // Video clips are never kept across a start: whatever an earlier run left behind (a crash, a kill) is deleted now.
    LaunchedEffect(Unit) { ProtectClips.sweepAtStart(context.applicationContext) }
    LaunchedEffect(keepOn) {
        try {
            if (keepOn) DetectionStore.start(context.applicationContext) else DetectionStore.discard(context.applicationContext)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            EventLog.log("Detections", "Couldn't start saving detections: ${e.javaClass.simpleName}")
        }
    }
    LaunchedEffect(cfg.enabled, cfg.apiKey.isBlank()) {
        if (!cfg.enabled || cfg.apiKey.isNotBlank() || !ProtectPrefs.keyHeld()) return@LaunchedEffect
        var tries = 0
        while (tries < 20) {
            delay(15_000)
            if (ProtectPrefs.retryKey()) return@LaunchedEffect
            tries++
        }
        EventLog.log("UniFi", "The saved API key still couldn't be unlocked after five minutes; a restart tries again")
    }
    LaunchedEffect(cfg.connectionKey, started) {
        if (!cfg.ready) {
            ProtectEvents.clear()
            return@LaunchedEffect
        }
        if (!started) return@LaunchedEffect
        try {
            ProtectEvents.run(context.applicationContext, cfg)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            EventLog.log("UniFi", "Detections stopped: ${e.javaClass.simpleName}")
        }
    }
    LaunchedEffect(cfg.ready) {
        while (cfg.ready) {
            delay(60_000)
            ProtectEvents.prune()
            ProtectClips.sweep(context.applicationContext)
        }
    }
}

private fun timeText(ms: Long, use24h: Boolean): String =
    SimpleDateFormat(if (use24h) "HH:mm" else "h:mm a", Locale.US).format(Date(ms))

/**
 * Brings the strip back to the top (the newest) by itself when it has been scrolled down and left alone for [afterMs], the same time the
 * big picture takes to close. Any touch or scroll starts the wait again. While nothing is scrolled away it does nothing at all (no timer
 * runs); while it is, it looks once a second, which is nothing next to what the screen does. Never throws except to cancel.
 */
@Composable
private fun ScrollBackToTop(scroll: ScrollState, afterMs: Long) {
    LaunchedEffect(scroll, afterMs) {
        var movedAt = SystemClock.elapsedRealtime()
        launch { snapshotFlow { scroll.value }.collect { movedAt = SystemClock.elapsedRealtime() } }
        snapshotFlow { scroll.value > 0 }.collectLatest { away ->
            if (!away) return@collectLatest
            while (true) {
                delay(1_000)
                if (!scroll.isScrollInProgress && SystemClock.elapsedRealtime() - movedAt >= afterMs) {
                    try {
                        scroll.animateScrollTo(0)
                    } catch (e: CancellationException) {
                        // A touch took over the scrolling: carry on. If this wait itself was cancelled (back at the top, or the strip is gone),
                        // the next delay ends it.
                        currentCoroutineContext().ensureActive()
                    }
                }
            }
        }
    }
}

/**
 * Recent detections as a column of thumbnails along one side of the camera (like the Protect app's timeline), newest on
 * top, each with its time: the ones from UniFi Protect, and the ones this tablet found itself when movement detection
 * is switched on for the camera. Up to 30 are shown (Settings, "Most shown at once"), kept for up to 24 hours ("Keep each detection for");
 * the column scrolls, starts [STRIP_TOP] below the top, and scrolls back to the newest by itself after the same time the big picture takes
 * to close ([ScrollBackToTop]). Tap one to see it larger; tap again to close it, or it closes by itself after the
 * "close the big picture after" setting (30 s by default). Hidden on small tiles and when there's nothing recent. The settings of all of this are
 * on Settings \u2192 Cameras \u2192 Detections.
 *
 * One picture per visit (Settings \u2192 Cameras \u2192 Detections): when Protect sends several detections of one camera for one visit,
 * the strip can show all of them (the default), only the first or only the latest (app.camdeck.protect.DetectionGrouping). That is applied to
 * the UniFi detections before the list is cut to "Most shown at once", so with one picture per visit that number counts visits, not
 * pictures. A chosen detection that has no picture takes the picture of its neighbour in the same visit ([collapseDetections]).
 * Detections the tablet found itself are never combined with each other.
 *
 * One picture per moment when both are on ([DetectionCrossMerge], Settings \u2192 Cameras \u2192 Detections): a UniFi detection and a detection this
 * tablet found for the camera within a few seconds of each other are one moment and only one of them is shown. That is done on what the tile
 * shows, after UniFi's own visits are combined and before the list is cut, and only when the UniFi detections on the tile are known to be about
 * this camera (it is linked to one Protect camera, or the console has only one): with several Protect cameras and "all cameras" chosen, an event
 * of another camera could wrongly hide this camera's detection, so nothing is compared then.
 *
 * With "Zoom the small picture onto the movement" on (Settings \u2192 Cameras \u2192 What moved), a thumbnail of a detection the tablet found
 * shows the part of the picture where the movement is; the big picture is always the whole frame.
 *
 * The detector for this camera (see [MotionEngine]) is started here while its switch in Settings is on and the tile is
 * on screen, and stopped when either stops being true. With the switch off nothing starts.
 *
 * The filtered list is remembered until the detections or the settings change, so the camera tile redrawing (its
 * LIVE label, a status change) doesn't filter the list and format every time again.
 */
@Composable
fun MotionStrip(cameraId: String, use24h: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    remember { LocalMotionPrefs.init(context); MotionAiPrefs.load(); DetectionGroupPrefs.load(); DetectionCrossPrefs.load(); ClipPrefs.load(); true }
    val cfg by ProtectPrefs.config.collectAsState()
    val all by ProtectEvents.detections.collectAsState()
    val local by LocalMotion.detections.collectAsState()
    val motion by LocalMotionPrefs.config.collectAsState()
    val ai by MotionAiPrefs.config.collectAsState()
    val groupMode by DetectionGroupPrefs.mode.collectAsState()
    val groupSec by DetectionGroupPrefs.windowSec.collectAsState()
    val cross by DetectionCrossPrefs.on.collectAsState()
    val crossSec by DetectionCrossPrefs.windowSec.collectAsState()
    val crossPick by DetectionCrossPrefs.pick.collectAsState()
    val protectCams by ProtectEvents.cameras.collectAsState()
    val clipsOn by ClipPrefs.on.collectAsState()
    // True while a video clip is being waited for, loaded or played, so the big picture is not closed by its timer meanwhile.
    var clipBusy by remember { mutableStateOf(false) }
    val motionOn = motion[cameraId]?.enabled == true
    DisposableEffect(cameraId, motionOn) {
        val stop = if (motionOn) MotionEngine.attach(context.applicationContext, cameraId) else null
        onDispose { stop?.invoke() }
    }
    var open by remember { mutableStateOf<String?>(null) }
    val scroll = rememberScrollState()
    val closeAfterMs = cfg.closeSeconds.coerceIn(5, 300) * 1000L
    ScrollBackToTop(scroll, closeAfterMs)
    val link = cfg.linkFor(cameraId)
    val items = remember(all, local, cfg, cameraId, motionOn, groupMode, groupSec, cross, crossSec, crossPick, protectCams) {
        val fromProtect = if (!cfg.ready || link.isEmpty()) emptyList() else all.filter {
            (link == "*" || it.cameraId == link) && (!cfg.peopleOnly || it.person)
        }
        // One picture per visit is decided before the list is cut to the "Most shown at once" number, so that number counts visits.
        val visits = collapseDetections(fromProtect, groupMode, groupSec)
        val fromTablet = if (motionOn) local.filter { it.cameraId == LocalMotion.detectionCameraId(cameraId) } else emptyList()
        // One picture per moment when UniFi and this tablet both saw it, only when the UniFi detections here are known to be this camera's.
        val shown = if (cross && motionOn && DetectionCrossMerge.canMatch(link, protectCams.size)) {
            DetectionCrossMerge.merge(
                visits, fromTablet, crossSec, crossPick, { it.at }, { it.image != null },
                { chosen, donor -> chosen.copy(image = donor.image, imageFailed = false) },
            )
        } else {
            visits + fromTablet
        }
        shown.sortedByDescending { it.at }.take(cfg.maxShown.coerceIn(1, DetectionLimits.MAX_SHOWN))
    }
    if (items.isEmpty()) return
    val manyCameras = remember(items) { items.map { it.cameraId }.distinct().size > 1 }
    BoxWithConstraints(modifier.fillMaxSize()) {
        if (maxWidth >= 300.dp) {
            val w = (maxWidth * 0.17f).coerceIn(86.dp, 160.dp)
            val start = cfg.side == StripSide.LEFT
            Column(
                Modifier
                    .align(if (start) Alignment.TopStart else Alignment.TopEnd)
                    .padding(top = STRIP_TOP, bottom = 12.dp, start = 10.dp, end = 10.dp)
                    .width(w)
                    .verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(if (standardExpressive) 10.dp else 8.dp)
            ) {
                items.forEach { d ->
                    androidx.compose.runtime.key(d.id) {
                        DetectionThumb(d, use24h, manyCameras, if (ai.crop) DetectionFocus.of(d.id) else null) { open = if (open == d.id) null else d.id }
                    }
                }
            }
            val shown = items.firstOrNull { it.id == open }
            if (shown != null) {
                // Closes by itself so a picture left open never keeps covering the camera, except while a video clip is loading or playing.
                LaunchedEffect(shown.id, closeAfterMs, clipBusy) {
                    if (!clipBusy) {
                        delay(closeAfterMs)
                        open = null
                    }
                }
                // A clip's download and file go away with the big picture, however it closes (tap, timer, or the detection leaving the strip).
                DisposableEffect(shown.id) { onDispose { ProtectClips.release(context, shown.id) } }
                // Only UniFi's own detections have a recording to play (the tablet's own and merged ones keep their picture).
                val canPlay = clipsOn && cfg.ready && all.any { it.id == shown.id }
                DetectionLarge(shown, use24h, canPlay, { clipBusy = it }, Modifier.align(Alignment.Center).fillMaxWidth(0.6f)) { open = null }
            }
        }
    }
}

/**
 * [focus]: draw only that part of the picture (stretched to the box, which has the same 16:9 shape); null draws the whole picture.
 * A picture that couldn't be loaded shows a person icon (for a person) or a dot, both drawn in the app (Dec 16: they were the emoji and the
 * character \u25CF, which look different on every tablet font). [iconSize] is the size in dp the icon or the dot is drawn at.
 */
@Composable
private fun DetectionPicture(d: Detection, modifier: Modifier, iconSize: Int, focus: Focus? = null) {
    Box(modifier.background(Color(0xFF1C2330)), contentAlignment = Alignment.Center) {
        val img = d.image
        when {
            img != null && focus != null -> Canvas(Modifier.fillMaxSize()) {
                val sx = (focus.x1 * img.width).roundToInt().coerceIn(0, img.width - 1)
                val sy = (focus.y1 * img.height).roundToInt().coerceIn(0, img.height - 1)
                val sw = ((focus.x2 - focus.x1) * img.width).roundToInt().coerceIn(1, img.width - sx)
                val sh = ((focus.y2 - focus.y1) * img.height).roundToInt().coerceIn(1, img.height - sy)
                drawImage(
                    img,
                    srcOffset = IntOffset(sx, sy),
                    srcSize = IntSize(sw, sh),
                    dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                    filterQuality = FilterQuality.Medium,
                )
            }
            img != null -> Image(img, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            d.imageFailed && d.person -> Icon(Icons.Filled.Person, contentDescription = null, tint = Color(0xCCFFFFFF), modifier = Modifier.size((iconSize * 1.3f).dp))
            d.imageFailed -> Box(Modifier.size((iconSize * 0.6f).dp).background(Color(0xCCFFFFFF), CircleShape))
            else -> CircularProgressIndicator(strokeWidth = 2.dp, color = Color.White, modifier = Modifier.size(16.dp))
        }
    }
}

/** The time and the label on a thumbnail are 11 sp (they were 10 and 9); the label is cut short with an ellipsis before the time ever is. */
@Composable
private fun DetectionThumb(d: Detection, use24h: Boolean, showCamera: Boolean, focus: Focus?, onTap: () -> Unit) {
    val shape = RoundedCornerShape(if (standardExpressive) 16.dp else 10.dp)
    val time = remember(d.at, use24h) { timeText(d.at, use24h) }
    Box(
        Modifier.deckEntry(d.id, .86f)
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(shape)
            .border(1.dp, Color.White.copy(alpha = if (expressive) .25f else .6f), shape)
            .clickable(onClickLabel = "Show the ${d.label.lowercase()} detection at $time") { onTap() }
    ) {
        DetectionPicture(d, Modifier.fillMaxSize(), 20, focus)
        Row(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                .padding(horizontal = 5.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (expressive) DetectionMark(d.label, d.person)
            Text(time, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
            if (!expressive || showCamera || detectionKind(d.label, d.person) == null) Text(if (showCamera) d.cameraName else d.label, color = Color(0xDDFFFFFF), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun DetectionLarge(d: Detection, use24h: Boolean, canPlay: Boolean, onBusy: (Boolean) -> Unit, modifier: Modifier, onClose: () -> Unit) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(if (expressive) 28.dp else 16.dp)
    val clip by ProtectClips.state.collectAsState()
    val mine = if (canPlay && clip.id == d.id) clip else null
    var problem by remember(d.id) { mutableStateOf<String?>(null) }
    var playing by remember(d.id) { mutableStateOf(true) }
    val busy = mine != null && (
        mine.phase == ClipPhase.WAITING || mine.phase == ClipPhase.LOADING ||
            (mine.phase == ClipPhase.READY && problem == null && playing)
        )
    LaunchedEffect(busy) { onBusy(busy) }
    DisposableEffect(Unit) { onDispose { onBusy(false) } }
    Column(
        modifier.deckEntry(d.id, .85f)
            .clip(shape)
            .background(Color(0xE6101418))
            .border(1.dp, Color.White.copy(alpha = 0.5f), shape)
            .clickable(onClickLabel = "Close") { onClose() }
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp))) {
            val file = mine?.file
            if (mine != null && mine.phase == ClipPhase.READY && file != null && problem == null) {
                // The clip is a saved file, so playing it needs no network and nothing from the camera players.
                VideoPlayer(ImmichMemories.VideoStream(android.net.Uri.fromFile(file).toString()), onTap = {}, onActive = { playing = it }, onProblem = { note, _ -> problem = note })
            } else {
                DetectionPicture(d, Modifier.fillMaxSize(), 40)
                if (canPlay) ClipOverlay(mine, problem == null) { ProtectClips.request(context, d.id, d.cameraId, d.at) }
            }
        }
        val note = problem ?: if (mine != null && mine.phase == ClipPhase.FAILED) mine.message else null
        if (note != null) {
            Text(note, color = Color(0xFFFFD6D6), fontSize = 12.sp, modifier = Modifier.padding(horizontal = 4.dp))
        }
        Text(
            listOf(d.label, d.cameraName, timeText(d.at, use24h)).joinToString(" \u00B7 "),
            color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
    }
}

/** What is drawn over the still picture while a video clip is wanted: the Watch video button, or what the download is doing, or why it failed. */
@Composable
private fun ClipOverlay(state: app.camdeck.protect.ClipState?, offerRetry: Boolean, onWatch: () -> Unit) {
    val context = LocalContext.current
    val phase = state?.phase ?: ClipPhase.IDLE
    Box(Modifier.fillMaxSize()) {
        when (phase) {
            ClipPhase.WAITING, ClipPhase.LOADING -> Column(
                Modifier.align(Alignment.Center).background(Color(0xB3000000), RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CircularProgressIndicator(strokeWidth = 2.dp, color = Color.White, modifier = Modifier.size(22.dp))
                Text(
                    if (phase == ClipPhase.WAITING) "Waiting for UniFi to finish the recording\u2026" else "Loading the video\u2026 " + ClipRules.sizeText(state?.bytes ?: 0L),
                    color = Color.White, fontSize = 13.sp
                )
                TextButton(onClick = { ProtectClips.release(context, state?.id.orEmpty()) }) { Text("Cancel", color = Color.White) }
            }
            else -> if (offerRetry) {
                FilledTonalButton(onClick = onWatch, modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp)) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(if (phase == ClipPhase.FAILED) "Try again" else "Watch video", modifier = Modifier.padding(start = 4.dp))
                }
            }
        }
    }
}
