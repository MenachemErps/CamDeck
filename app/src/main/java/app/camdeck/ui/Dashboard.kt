@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import android.view.ViewGroup
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.camdeck.AppState
import app.camdeck.data.AppSettings
import app.camdeck.data.CameraConfig
import app.camdeck.data.ExtraPrefs
import app.camdeck.data.ClockPlacement
import app.camdeck.data.LayoutMode
import app.camdeck.data.PanelSide
import app.camdeck.data.Placement
import app.camdeck.data.Prefs
import app.camdeck.data.ZSpot
import app.camdeck.info.CalendarRepository
import app.camdeck.info.DailyZmanim
import app.camdeck.info.HebcalMonth
import app.camdeck.info.WeatherRepository
import app.camdeck.kiosk.CrashGuard
import app.camdeck.kiosk.KioskHelper
import app.camdeck.lights.LightSync
import app.camdeck.player.CameraSession
import app.camdeck.player.StreamState
import app.camdeck.player.StreamStatus
import app.camdeck.player.VideoHealth
import app.camdeck.update.UpdateManager
import app.camdeck.util.EventLog
import app.camdeck.util.NetBudget
import app.camdeck.util.NetworkMonitor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.util.Date
import java.util.Locale
import kotlin.math.ceil

private const val WEATHER_EVERY = 20 * 60_000L

/**
 * What the background loops last downloaded in this run of the app, so a loop that restarts
 * (back from Settings, Wi-Fi blip, screen re-drawn) can tell its data is still fresh.
 */
private object NetSchedule {
    @Volatile var weatherSig = ""
    @Volatile var zmanimSig = ""
}

/**
 * Runs one step of a background refresh loop. An unexpected error (a bad server reply, a corrupt saved event, a
 * missing permission) is logged and the loop carries on at its next turn. Before, an error that escaped a loop ended
 * the whole app, and a few of those in a row put the display into safe mode. Cancellation (the loop's settings
 * changed, the screen left) still stops the loop normally. Returns false when the step failed.
 */
private inline fun guarded(tag: String, block: () -> Unit): Boolean =
    try {
        block()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        EventLog.log(tag, "Refresh failed, will retry: ${e.javaClass.simpleName}: ${e.message}")
        false
    }

@Composable
fun Dashboard(activity: MainActivity, settings: AppSettings, onOpenSettings: () -> Unit) {
    val context = LocalContext.current
    // Optional UniFi detections (Settings \u2192 Cameras). Off: no connection at all. Its own loop; a failure there
    // only leaves the detection strip empty.
    ProtectEventsRunner()
    val cams = settings.cameras.filter { it.enabled && it.url.isNotBlank() }
    var focusedId by remember { mutableStateOf<String?>(null) }
    // One camera enlarged out of several: back to the normal view when nobody touches the screen.
    if (focusedId != null) ReturnWhenIdle(settings.homeReturnSec) { focusedId = null }
    val online by NetworkMonitor.online.collectAsState()
    // Read here so leaving safe mode redraws the panels (widgets come back).
    val crash by CrashGuard.info.collectAsState()

    // Home screen grid (Settings → Screen layout). A card that is on the grid still needs its data
    // even when its classic placement is "Off", so the refresh loops below also look at the grid.
    val extras = ExtraPrefs.current
    val gridOn = extras.homeGrid
    val gridKeys = if (gridOn) homeTiles(settings, extras).map { it.key }.toSet() else emptySet()
    val agendaOn = settings.agendaPlacement != Placement.OFF || "agenda" in gridKeys

    // Background refresh loops. Each is a separate coroutine; the network work runs on
    // Dispatchers.IO, so a slow server never blocks the video, the clock or another card.
    //   weather: every 20 min    · your calendar: every 5 min (on the tablet, no network)
    //   zmanim: checked every minute, downloaded once a new day starts and every 6 h
    //   Hebcal month (parsha, holidays, weekly candle lighting): every 3 h, server copy kept 12 h
    //   app updates: 2 min after start, then every 6 h
    // Network manners (the camera video comes first, see NetBudget):
    //   - each download waits until the cameras are live and settled (at most ~45 s), so nothing
    //     lands on top of a stream that is just starting;
    //   - the first downloads are spread a few seconds apart instead of all at once;
    //   - coming back from Settings, a Wi-Fi blip, or a re-drawn screen no longer re-downloads
    //     data that is still fresh (before, every one of those refetched weather and zmanim).
    // Every step runs inside guarded(): one failed refresh is logged and retried, it never takes the display down.
    LaunchedEffect(settings.weatherLat, settings.weatherLon, settings.fahrenheit, settings.weatherSource, settings.googleWeatherKey, online) {
        val sig = listOf(settings.weatherSource, settings.weatherLat, settings.weatherLon, settings.fahrenheit, settings.googleWeatherKey).joinToString("|")
        while (true) {
            val age = System.currentTimeMillis() - (WeatherRepository.state.value?.fetchedAt ?: 0L)
            val fresh = NetSchedule.weatherSig == sig && WeatherRepository.error.value == null && age in 0 until WEATHER_EVERY
            if (fresh) {
                delay(WEATHER_EVERY - age)
                continue
            }
            var stepOk = true
            if (online) {
                NetBudget.awaitQuiet()
                // Also gives sunset for the Hebrew date.
                stepOk = guarded("Weather") { WeatherRepository.refresh(settings) }
                if (stepOk) NetSchedule.weatherSig = sig
            }
            delay(if (stepOk && WeatherRepository.error.value == null) WEATHER_EVERY else 5 * 60_000L)
        }
    }
    LaunchedEffect(agendaOn, settings.calendarIds, settings.calendarDays, settings.customEvents) {
        while (true) {
            if (agendaOn) guarded("Calendar") { CalendarRepository.refresh(context, settings) }
            delay(5 * 60_000L)
        }
    }
    // Daily zmanim: show the cached day at once, then refresh at start, every 6 hours, right after
    // midnight, and when the network comes back. A failed refresh keeps the last good day on
    // screen (marked as not updated) instead of blanking it, and is retried every 5 minutes.
    val zCardOn = settings.zPlacement != Placement.OFF || "zmanim" in gridKeys
    val zWanted = settings.zFields.any {
        it.spot == ZSpot.UNDER_FEED || it.spot == ZSpot.CLOCK || (it.spot == ZSpot.CARD && zCardOn)
    }
    LaunchedEffect(settings.zSource, settings.zZip, settings.zCityId, settings.weatherLat, settings.weatherLon, zWanted, online) {
        if (!zWanted) return@LaunchedEffect
        guarded("Zmanim") { DailyZmanim.loadCache(context) }
        val sig = listOf(settings.zSource, settings.zZip, settings.zCityId, settings.weatherLat, settings.weatherLon).joinToString("|")
        delay(3_000)
        while (true) {
            val today = LocalDate.now()
            val have = DailyZmanim.cached(today)
            val fresh = NetSchedule.zmanimSig == sig && have != null &&
                System.currentTimeMillis() - have.fetchedAt < 6 * 3600_000L
            var ok = true
            if (!fresh && online) {
                NetBudget.awaitQuiet()
                if (!guarded("Zmanim") { ok = DailyZmanim.refresh(context, Prefs.current) }) ok = false
                if (ok) NetSchedule.zmanimSig = sig
            }
            delay(if (ok) 60_000L else 5 * 60_000L)
        }
    }
    // Last month, this month and next month of Hebcal data (parsha and holidays next to the date,
    // the week's candle lighting / Shabbos-ends zmanim, the Shabbos music lock), loaded even when the
    // month calendar card is hidden. Last month too, so a Yom Tov that started at the end of last
    // month still locks the music after a restart early in the month. Each month is tried on its own, so one bad
    // month doesn't keep the others from loading.
    LaunchedEffect(settings.weatherLat, settings.weatherLon, settings.candleMinutes, online) {
        delay(6_000)
        while (true) {
            val ym = YearMonth.now()
            NetBudget.awaitQuiet()
            guarded("Hebcal") { HebcalMonth.load(ym.minusMonths(1), Prefs.current) }
            guarded("Hebcal") { HebcalMonth.load(ym, Prefs.current) }
            guarded("Hebcal") { HebcalMonth.load(ym.plusMonths(1), Prefs.current) }
            delay(3 * 3600_000L)
        }
    }
    // Update check: 2 minutes after start, then every 6 hours. An automatic update downloads in
    // the background at a gentle pace. No automatic install from Thursday noon until Shabbos /
    // Yom Tov is over, so a new version can't restart the tablet right before or during it; a
    // waiting update is checked again every hour and installs once it's over. Settings → Updates
    // still installs by hand at any time.
    LaunchedEffect(settings.updateRepo, settings.updateToken, settings.autoUpdate) {
        delay(120_000)
        while (true) {
            NetBudget.awaitQuiet()
            var waiting = false
            guarded("Update") {
                val current = Prefs.current
                val rel = UpdateManager.check(current, quiet = true)
                val frozen = try { LightSync.planner().updateFrozen(LocalDateTime.now()) } catch (_: Exception) { false }
                waiting = rel != null && current.autoUpdate && frozen
                if (rel != null && current.autoUpdate && !frozen && UpdateManager.canInstall(context)) {
                    UpdateManager.startInstall(context, current, rel, background = true)
                } else if (waiting) {
                    EventLog.log("Update", "Automatic update waits until after Shabbos / Yom Tov")
                }
            }
            delay(if (waiting) 3600_000L else 6 * 3600_000L)
        }
    }
    val updateState by UpdateManager.state.collectAsState()
    val updateReady = updateState is UpdateManager.State.Available

    // Small dot on the gear when setup is incomplete.
    val tick by AppState.resumeTick.collectAsState()
    val setupIncomplete = remember(tick) {
        !(KioskHelper.isDefaultHome(context) || KioskHelper.canDrawOverlays(context)) ||
            !KioskHelper.ignoresBatteryOptimizations(context)
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Palette.Bg)) {
        // Read constraints here; nested Row/Column scopes can't see BoxWithConstraints' receiver.
        val boxWidth = maxWidth
        val landscape = maxWidth >= maxHeight
        val panelWidth = boxWidth * (settings.panelWidthPct.coerceIn(20, 50) / 100f)
        val portraitCameraHeight = boxWidth * 0.62f
        val stripHeight = settings.stripHeightDp.coerceIn(100, 420).dp

        if (gridOn) {
            HomeGrid(
                activity = activity,
                settings = settings,
                cams = cams,
                focusedId = focusedId,
                onFocus = { focusedId = it },
                updateReady = updateReady,
                setupIncomplete = setupIncomplete,
                onOpenSettings = onOpenSettings,
                modifier = Modifier.fillMaxSize(),
            )
        } else if (settings.layout == LayoutMode.FULLSCREEN) {
            CameraArea(cams, focusedId, { focusedId = it }, settings, landscape, onOpenSettings, Modifier.fillMaxSize())
            ZmanimUnderFeed(settings, Modifier.align(Alignment.BottomCenter).padding(10.dp), overlay = true)
            if (settings.clockPlacement != ClockPlacement.OFF) {
                MiniClockOverlay(
                    settings,
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(16.dp)
                )
            }
            GearButton(setupIncomplete, onOpenSettings, Modifier.align(Alignment.TopEnd).padding(8.dp).alpha(0.35f))
        } else {
            val side = panelItems(settings, Placement.SIDE)
            val top = panelItems(settings, Placement.TOP)
            val bottom = panelItems(settings, Placement.BOTTOM)
            val clockTop = settings.clockPlacement == ClockPlacement.TOP
            val clockBottom = settings.clockPlacement == ClockPlacement.BOTTOM
            // The Immich photo card is an ordinary card in these lists, so it scrolls with the rest.
            val hasSide = side.isNotEmpty()
            val hasTop = top.isNotEmpty()
            val hasBottom = bottom.isNotEmpty()

            @Composable
            fun DashSideColumn(modifier: Modifier) {
                SidePanel(activity, settings, side, modifier)
            }

            @Composable
            fun DashStripRow(isTop: Boolean) {
                Strip(activity, settings, if (isTop) top else bottom, Modifier.fillMaxWidth().heightIn(max = stripHeight))
            }

            @Composable
            fun DashClock() {
                ClockBar(settings, updateReady, setupIncomplete, onOpenSettings)
            }

            /** The camera, with "under the camera" zmanim over its bottom edge or in a slim line below it. */
            @Composable
            fun DashCamera(isLandscape: Boolean, modifier: Modifier) {
                if (settings.zFeedOverlay) {
                    Box(modifier) {
                        CameraArea(cams, focusedId, { focusedId = it }, settings, isLandscape, onOpenSettings, Modifier.fillMaxSize())
                        ZmanimUnderFeed(settings, Modifier.align(Alignment.BottomCenter).padding(horizontal = 10.dp, vertical = 8.dp), overlay = true)
                    }
                } else {
                    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        CameraArea(cams, focusedId, { focusedId = it }, settings, isLandscape, onOpenSettings, Modifier.weight(1f).fillMaxWidth())
                        ZmanimUnderFeed(settings, Modifier.fillMaxWidth())
                    }
                }
            }

            if (landscape) {
                Row(Modifier.fillMaxSize().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (hasSide && settings.panelSide == PanelSide.LEFT) {
                        DashSideColumn(Modifier.width(panelWidth).fillMaxHeight())
                    }
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (clockTop) DashClock()
                        if (hasTop) DashStripRow(true)
                        DashCamera(true, Modifier.weight(1f).fillMaxWidth())
                        if (hasBottom) DashStripRow(false)
                        if (clockBottom) DashClock()
                    }
                    if (hasSide && settings.panelSide == PanelSide.RIGHT) {
                        DashSideColumn(Modifier.width(panelWidth).fillMaxHeight())
                    }
                }
            } else {
                Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (clockTop) DashClock()
                    if (hasTop) DashStripRow(true)
                    DashCamera(
                        false,
                        if (!hasSide) Modifier.fillMaxWidth().weight(1f) else Modifier.fillMaxWidth().height(portraitCameraHeight)
                    )
                    if (hasBottom) DashStripRow(false)
                    if (clockBottom) DashClock()
                    if (hasSide) DashSideColumn(Modifier.fillMaxWidth().weight(1f))
                }
            }
            if (settings.clockPlacement == ClockPlacement.OFF) {
                GearButton(setupIncomplete, onOpenSettings, Modifier.align(Alignment.TopEnd).padding(4.dp).alpha(0.45f))
            }
        }
        if (crash.safeMode) {
            SafeModeBanner(
                crash,
                onNormal = {
                    CrashGuard.leaveSafeMode()
                    activity.widgetHost.startListening()
                },
                modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp).widthIn(max = 760.dp)
            )
        }
        if (Prefs.loadFailed) {
            Text(
                "Your saved settings couldn't be read, so defaults are in use. Restore them in Settings \u2192 Backup before changing anything.",
                color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(12.dp)
                    .widthIn(max = 760.dp)
                    .background(Color(0xF0B00020), RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            )
        }
    }
}

/** Shown after repeated crashes: what happened, and a button to go back to normal (widgets on). */
@Composable
private fun SafeModeBanner(info: CrashGuard.Info, onNormal: () -> Unit, modifier: Modifier) {
    Row(
        modifier
            .background(Color(0xF0B00020), RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f, fill = false)) {
            Text(
                "Safe mode: CamDeck kept crashing, so Android widgets are off. Cameras and cards still work.",
                color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold
            )
            if (info.last.isNotBlank()) {
                val at = if (info.lastAt > 0) SimpleDateFormat("MMM d h:mm a", Locale.US).format(Date(info.lastAt)) + ": " else ""
                Text(
                    "Last crash $at${info.last}", color = Color(0xFFFFE0E0), fontSize = 12.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
            }
            Text("Details: Settings \u2192 Diagnostics", color = Color(0xFFFFE0E0), fontSize = 11.sp)
        }
        Spacer(Modifier.width(12.dp))
        Button(onClick = onNormal) { Text("Try normal mode") }
    }
}

/**
 * The settings gear. With [attention] a small dot shows that setup isn't finished (CamDeck isn't the Home app and can't draw over other apps, or battery
 * saving is on). The dot is a color only, so the gear itself says so for TalkBack (Dec 16); before, it said just "Settings" either way.
 */
@Composable
fun GearButton(attention: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier) {
        IconButton(onClick = onClick) {
            Icon(
                Icons.Filled.Settings,
                contentDescription = if (attention) "Settings. Setup isn't finished: open Settings and look at Always on." else "Settings",
                tint = Palette.TextDim
            )
        }
        if (attention) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(9.dp)
                    .background(Palette.Warn, CircleShape)
            )
        }
    }
}

@Composable
fun CameraArea(
    cams: List<CameraConfig>,
    focusedId: String?,
    onFocus: (String?) -> Unit,
    settings: AppSettings,
    landscape: Boolean,
    onOpenSettings: () -> Unit,
    modifier: Modifier,
) {
    if (cams.isEmpty()) {
        EmptyCameraCard(onOpenSettings, modifier)
        return
    }
    val focused = cams.firstOrNull { it.id == focusedId }
    if (focused != null || cams.size == 1) {
        val cam = focused ?: cams[0]
        Box(if (focused != null) modifier.deckEntry(cam.id, .91f) else modifier) {
            CameraTile(
                camera = cam,
                url = cam.url,
                settings = settings,
                onTap = { if (cams.size > 1) onFocus(null) },
                onLongPress = onOpenSettings,
                modifier = Modifier.fillMaxSize(),
            )
            // Optional small second camera in a corner (Settings \u2192 Cameras). Its own player; draws nothing when off.
            PipOverlay(cam.id, settings, Modifier.fillMaxSize())
        }
        return
    }
    val cols = if (landscape) (if (cams.size <= 2) cams.size else ceil(Math.sqrt(cams.size.toDouble())).toInt()) else 1
    Column(modifier, verticalArrangement = Arrangement.spacedBy(if (standardExpressive) 10.dp else 8.dp)) {
        cams.chunked(cols.coerceAtLeast(1)).forEach { row ->
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (standardExpressive) 10.dp else 8.dp)) {
                row.forEach { cam ->
                    CameraTile(
                        camera = cam,
                        url = cam.subUrl.ifBlank { cam.url },
                        settings = settings,
                        onTap = { onFocus(cam.id) },
                        onLongPress = onOpenSettings,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
fun CameraTile(
    camera: CameraConfig,
    url: String,
    settings: AppSettings,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val started by AppState.activityStarted.collectAsState()
    // Each time the app goes to the background (screen off, lock button, another app), the next
    // return gets a brand-new player. While the screen is off Android destroys the video surface;
    // the old player kept drawing into the dead surface and reconnected forever. Opening Settings
    // "fixed" it only because that also made a new player; this does the same automatically.
    var generation by remember { mutableIntStateOf(0) }
    LaunchedEffect(started) { if (!started) generation++ }
    val session = remember(camera, url, settings.stallTimeoutSec, settings.periodicRestartHours, settings.freezeWarnSec, generation) {
        CameraSession(
            context, camera, url,
            stallTimeoutMs = settings.stallTimeoutSec.coerceIn(5, 300) * 1000L,
            periodicRestartMs = settings.periodicRestartHours.coerceIn(0, 48) * 3600_000L,
            freezeWarnMs = settings.freezeWarnSec.coerceIn(2, 30) * 1000L,
        )
    }
    DisposableEffect(session) {
        onDispose { session.release() }
    }
    LaunchedEffect(session, started) {
        if (started) session.start() else session.stop()
    }
    val status by session.status.collectAsState()
    val health by session.health.collectAsState()
    val playing = status.state == StreamState.PLAYING
    val live = playing && health.live
    val fullBleed = settings.layout == LayoutMode.FULLSCREEN && !ExtraPrefs.current.homeGrid
    val shape = RoundedCornerShape(if (fullBleed) 0.dp else if (expressive) 28.dp else if (ExtraPrefs.current.homeGrid) 24.dp else 18.dp)

    Box(modifier.clip(shape).background(Color.Black)) {
        // key(session): a new player gets a new video view. Without it the screen kept showing the
        // old, released player's view.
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
        when {
            !playing -> StatusOverlay(camera.name, status, health, settings.use24h, Modifier.fillMaxSize())
            !health.hadFrame -> StartingOverlay(camera.name, Modifier.fillMaxSize())
            !live -> FrozenOverlay(health, settings.use24h, shape, Modifier.fillMaxSize())
        }
        if (settings.showCameraLabels) {
            CameraLabel(camera.name, status, health, live, Modifier.align(Alignment.TopStart).padding(12.dp))
        }
        // Transparent touch layer above the video surface.
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(onTap, onLongPress) {
                    detectTapGestures(onTap = { onTap() }, onLongPress = { onLongPress() })
                }
        )
        // Optional UniFi detections along one side. Above the touch layer so its thumbnails can be tapped; the rest
        // of the camera still gets taps and long presses. Draws nothing when the feature is off or nothing is recent.
        MotionStrip(camera.id, settings.use24h, Modifier.fillMaxSize())
    }
}

private fun clockText(ms: Long, use24h: Boolean): String =
    if (ms <= 0) "" else SimpleDateFormat(if (use24h) "HH:mm:ss" else "h:mm:ss a", Locale.US).format(Date(ms))

@Composable
private fun CameraLabel(name: String, status: StreamStatus, health: VideoHealth, live: Boolean, modifier: Modifier) {
    // LIVE is only ever shown while new pictures are actually reaching the screen.
    val (dot, text) = when {
        live -> Palette.Good to "LIVE"
        status.state == StreamState.PLAYING && !health.hadFrame -> Palette.Warn to "STARTING"
        status.state == StreamState.PLAYING -> Palette.Bad to "NOT LIVE"
        status.state == StreamState.CONNECTING -> Palette.Warn to "CONNECTING"
        status.state == StreamState.RECONNECTING -> Palette.Bad to "NOT LIVE \u00B7 RECONNECTING"
        status.state == StreamState.OFFLINE -> Palette.Bad to "OFFLINE"
        else -> Palette.Warn to "CONNECTING"
    }
    // The LIVE dot blinks once a second. Before, an endless fade animation redrew this label at the display's frame
    // rate (about 60 times a second) for as long as the app ran, live or not, which on an always-on display is days
    // of needless work on the thread that draws the screen. Now it changes twice a second at most, and only while
    // live; the dot's alpha is read while drawing (graphicsLayer), so the label isn't rebuilt.
    var dim by remember { mutableStateOf(false) }
    LaunchedEffect(live) {
        dim = false
        if (!live) return@LaunchedEffect
        while (true) {
            delay(1_000)
            dim = !dim
        }
    }
    Row(
        modifier.deckEntry(text)
            .background(if (expressive) Color(0xD911141A) else if (live) Color(0x99000000) else Color(0xCC000000), RoundedCornerShape(50))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(Modifier.size(9.dp).graphicsLayer { alpha = if (dim) 0.35f else 1f }.background(dot, CircleShape))
        Text(name, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Text(text, color = if (expressive && live) Color(0xFFA2F2C7) else if (live) Color(0xCCFFFFFF) else Color(0xFFFF8A80), fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

/** Connected, waiting for the first picture. Covers the surface so no old picture shows through. */
@Composable
private fun StartingOverlay(name: String, modifier: Modifier) {
    Box(modifier.background(Color(0xE60A0E13)), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(color = Palette.Accent, strokeWidth = 3.dp, modifier = Modifier.size(42.dp))
            Text("Starting video from $name\u2026", color = Palette.Text, fontSize = 18.sp)
        }
    }
}

/**
 * The picture stopped updating. Made impossible to miss: a pulsing red frame, a red tint over the
 * old picture and a banner with how long it has been frozen and when the last real picture arrived.
 * The frame's pulse is read only while drawing (graphicsLayer on its own box), so the banner isn't
 * rebuilt on every animation frame; it changes once a second with the frozen time.
 * The warning sign in front of "NOT LIVE" is an icon (Dec 16), not a character, so it is the same on every tablet font.
 */
@Composable
private fun FrozenOverlay(health: VideoHealth, use24h: Boolean, shape: RoundedCornerShape, modifier: Modifier) {
    val pulse = rememberInfiniteTransition()
    val a = pulse.animateFloat(
        initialValue = 0.45f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(700, easing = LinearEasing), RepeatMode.Reverse)
    )
    Box(modifier.background(Color(0x66B00020)), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { alpha = a.value }
                .border(8.dp, Color(0xFFFF1744), shape)
        )
        Column(
            Modifier
                .background(Color(0xE6B00020), RoundedCornerShape(16.dp))
                .padding(horizontal = 28.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Filled.Warning, contentDescription = null, tint = Color.White, modifier = Modifier.size(34.dp))
                Text("NOT LIVE", color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Black)
            }
            Text(
                "Picture frozen for ${health.frozenSec}s",
                color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold
            )
            val last = clockText(health.lastFrameWallMs, use24h)
            if (last.isNotBlank()) Text("Last real picture at $last", color = Color(0xFFFFE0E0), fontSize = 15.sp)
            Text(
                when {
                    health.dataStillFlowing -> "Data is still arriving but the picture isn't updating."
                    // ExoPlayer can't count received data, so don't claim there is none.
                    !health.dataKnown -> "The picture stopped updating."
                    else -> "No data from the camera."
                },
                color = Color(0xFFFFE0E0), fontSize = 13.sp, textAlign = TextAlign.Center
            )
        }
    }
}

/** A video camera, drawn here (the core icon set has none): the picture shown when a camera is offline and on the "No camera yet" card. */
private val CameraGlyph: ImageVector by lazy {
    ImageVector.Builder(name = "Camera", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(
            pathData = addPathNodes("M17,10.5V7c0,-0.55 -0.45,-1 -1,-1H4c-0.55,0 -1,0.45 -1,1v10c0,0.55 0.45,1 1,1h12c0.55,0 1,-0.45 1,-1v-3.5l4,4v-11l-4,4z"),
            fill = SolidColor(Color.Black),
        )
        .build()
}

@Composable
private fun StatusOverlay(name: String, status: StreamStatus, health: VideoHealth, use24h: Boolean, modifier: Modifier) {
    Box(modifier.background(Color(0xE60A0E13)), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (status.state == StreamState.CONNECTING || status.state == StreamState.RECONNECTING) {
                CircularProgressIndicator(color = Palette.Accent, strokeWidth = 3.dp, modifier = Modifier.size(42.dp))
            } else {
                Icon(CameraGlyph, contentDescription = null, tint = Palette.TextDim, modifier = Modifier.size(44.dp))
            }
            if (status.state != StreamState.IDLE) {
                Text("NOT LIVE", color = Color(0xFFFF8A80), fontSize = 22.sp, fontWeight = FontWeight.Black)
            }
            Text(
                when (status.state) {
                    StreamState.CONNECTING -> "Connecting to $name"
                    StreamState.RECONNECTING -> "Reconnecting to $name"
                    StreamState.OFFLINE -> "$name is offline"
                    else -> name
                },
                color = Palette.Text, fontSize = 20.sp, fontWeight = FontWeight.Medium
            )
            if (status.message.isNotBlank()) {
                Text(
                    status.message, color = Palette.TextDim, fontSize = 14.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 32.dp)
                )
            }
            val last = clockText(health.lastFrameWallMs, use24h)
            if (last.isNotBlank()) Text("Last real picture at $last", color = Palette.TextDim, fontSize = 13.sp)
            if (health.softwareFallback) Text("Using software decoding after repeated freezes", color = Palette.TextDim, fontSize = 12.sp)
            if (status.reconnects > 0) {
                Text("Reconnects this session: ${status.reconnects}", color = Palette.TextDim, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun EmptyCameraCard(onOpenSettings: () -> Unit, modifier: Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(Palette.Card)
            .border(1.dp, Palette.Stroke, RoundedCornerShape(18.dp)),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(CameraGlyph, contentDescription = null, tint = Palette.TextDim, modifier = Modifier.size(60.dp))
            Text("No camera yet", color = Palette.Text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "Add your RTSP stream (for example rtsp\u003A//10.0.0.1:7447/\u2026) in Settings.",
                color = Palette.TextDim, fontSize = 15.sp, textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 40.dp)
            )
            Button(onClick = onOpenSettings) { Text("Open settings") }
        }
    }
}
