@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.AppState
import app.camdeck.BuildConfig
import app.camdeck.data.*
import app.camdeck.info.CalInfo
import app.camdeck.info.CalendarRepository
import app.camdeck.info.EventStore
import app.camdeck.info.Place
import app.camdeck.info.WeatherRepository
import app.camdeck.kiosk.KioskHelper
import app.camdeck.update.UpdateManager
import app.camdeck.util.EventLog
import app.camdeck.util.NetUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

// Material 3 pass (Dec 16): deleting a camera, removing the Settings PIN, importing pasted settings and clearing the log ask first (each was
// one tap); pasting settings no longer changes this tablet's PIN, update settings or calendar links, and refuses text that isn't a CamDeck
// export (it used to replace everything with the defaults); the copied settings leave out the PIN; the text uses the theme's type roles;
// the town results and the calendar tick rows have a 48 dp touch area; buttons that only had an icon say whose they are; the page list says
// which page is open.

/** The icon of a group of pages: every row of the group has it, in the group's color ([SettingsTiles]). */
private fun groupIcon(group: String): ImageVector = when (group) {
    "Display" -> Icons.Filled.Home
    "Cameras" -> Icons.Filled.PlayArrow
    "Calendar & events" -> Icons.Filled.DateRange
    "Zmanim & weather" -> Icons.Filled.Star
    "Media & AI" -> Icons.Filled.FavoriteBorder
    "Always on" -> Icons.Filled.Lock
    else -> Icons.Filled.Settings
}

private val placementOptions = Placement.entries.map { it to it.label }

/**
 * The search box at the top of the Settings list, as in the Pixel's Settings app: a dark pill (fully rounded), 48 dp tall, with a small search icon, a
 * one-line hint and a clear button once something is typed.
 */
@Composable
private fun SettingsSearchField(query: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.height(48.dp).clip(CircleShape).background(colors.surfaceContainerLowest),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Filled.Search, null, Modifier.padding(start = 16.dp).size(20.dp), tint = colors.onSurfaceVariant)
        Box(Modifier.weight(1f).padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) Text("Search settings", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
            BasicTextField(
                value = query, onValueChange = onChange, singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                cursorBrush = SolidColor(colors.primary), modifier = Modifier.fillMaxWidth()
            )
        }
        if (query.isNotEmpty()) {
            Box(Modifier.size(48.dp).clickable(onClickLabel = "Clear the search") { onChange("") }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Close, "Clear the search", Modifier.size(20.dp), tint = colors.onSurfaceVariant)
            }
        }
    }
}

/**
 * One row of the page list, as in the Pixel's Settings app: an icon, the name and a one-line description, in a block of rows with big corners at
 * the ends and small ones between ([SettingsLook]). The page that is open is in the theme's secondary container, and says so to TalkBack.
 */
@Composable
private fun SettingsRow(title: String, subtitle: String, icon: ImageVector, tint: Color, selected: Boolean, index: Int, count: Int, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val top = SettingsLook.topCorner(index, count).dp
    val bottom = SettingsLook.bottomCorner(index, count).dp
    val ink = if (selected) colors.onSecondaryContainer else colors.onSurface
    val target = if (selected) colors.secondaryContainer else colors.surfaceContainerHigh
    val fill = if (expressive) androidx.compose.animation.animateColorAsState(target, label = "Selected page").value else target
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(topStart = top, topEnd = top, bottomEnd = bottom, bottomStart = bottom),
        color = fill,
        contentColor = ink,
        modifier = Modifier.fillMaxWidth().semantics { this.selected = selected }
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(icon, null, Modifier.size(22.dp), tint = if (selected) colors.onSecondaryContainer else tint)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    subtitle, style = MaterialTheme.typography.bodySmall,
                    color = if (selected) colors.onSecondaryContainer.copy(alpha = 0.8f) else colors.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Settings: a list of pages on the left, a search above it, and the chosen page on the right, in the style of the Pixel's Settings app. The pages are
 * rows in rounded blocks, one block for each group of pages (Display, Cameras, Calendar & events, Zmanim & weather, Media & AI, Always on, Device &
 * maintenance), each row with an icon in its group's toned-down color ([SettingsTiles]), the page's name and a one-line description
 * ([SettingsSubtitles]); the page that is open is in the theme's secondary container. There are no group headings: the blocks are the groups, with a
 * little more space between them. The group's name is in the line above the page (`Cameras \u2192 UniFi detections`) and under every search result. The
 * groups and pages are in [SettingsPage]; what the search knows is in [SettingsIndex]. The names are the ones the rest of the app uses in texts like
 * "Settings \u2192 Cameras \u2192 UniFi detections", so those stay true.
 *
 * A page is one of the composables below. A page that was part of a longer one (the Cameras, Calendar, Weather and Always on pages) was cut out
 * of it without changing what it shows or does. One exception on purpose: the town search is on the Weather page again, as well as on the Location
 * page, because the weather tile and the lighting screens tell people to "pick your town in Settings \u2192 Weather". The Detections page ([DetectionsSettings])
 * holds what the UniFi page and the movement page used to share or repeat.
 */
@Composable
fun SettingsScreen(activity: MainActivity, settings: AppSettings, onClose: () -> Unit) {
    var pageKey by rememberSaveable { mutableStateOf(SettingsPage.LAYOUT.key) }
    var query by rememberSaveable { mutableStateOf("") }
    val page = SettingsPage.of(pageKey) ?: SettingsPage.LAYOUT
    val results = remember(query) { SettingsSearch.search(query, SettingsIndex.all) }
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.background)) {
        val narrow = maxWidth < 760.dp
        val railWidth = if (narrow) 250.dp else 300.dp
        Row(Modifier.fillMaxSize()) {
            Column(
                Modifier.width(railWidth).fillMaxHeight().background(colors.background)
                    .padding(horizontal = if (narrow) 10.dp else 14.dp).verticalScroll(rememberScrollState())
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to display") }
                    Text("Settings", style = MaterialTheme.typography.titleLarge, color = colors.onSurface)
                }
                SettingsSearchField(
                    query = query,
                    onChange = { query = it; AppState.touch() },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = SettingsLook.GROUP_GAP_DP.dp),
                )
                if (query.isNotBlank()) {
                    if (results.isEmpty()) {
                        Text("Nothing found for \"" + query.trim() + "\".", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(SettingsLook.ROW_GAP_DP.dp)) {
                            results.forEachIndexed { i, e ->
                                SettingsRow(e.label, e.page.path, groupIcon(e.page.group), SettingsTiles.colorOf(e.page), false, i, results.size) {
                                    pageKey = e.page.key; query = ""; AppState.touch()
                                }
                            }
                        }
                    }
                } else {
                    SettingsPage.groups().forEachIndexed { gi, (group, pages) ->
                        if (gi > 0) Spacer(Modifier.height(SettingsLook.GROUP_GAP_DP.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(SettingsLook.ROW_GAP_DP.dp)) {
                            pages.forEachIndexed { i, item ->
                                SettingsRow(item.title, SettingsSubtitles.of(item), groupIcon(group), SettingsTiles.colorOf(item), item == page, i, pages.size) {
                                    pageKey = item.key
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
            key(page) {
                Column(
                    Modifier.weight(1f).fillMaxHeight().deckEntry(page, .985f).verticalScroll(rememberScrollState())
                        .padding(horizontal = if (narrow) 14.dp else 24.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(page.path, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                    when (page) {
                        SettingsPage.LAYOUT -> LayoutSection(settings)
                        SettingsPage.CLOCK -> ClockSection(settings)
                        SettingsPage.COLORS -> ColorSettings()
                        SettingsPage.WIDGETS -> WidgetsSection(activity, settings)
                        SettingsPage.CAMERAS -> CamerasSection(settings)
                        SettingsPage.DETECTIONS -> DetectionsSettings(settings)
                        SettingsPage.UNIFI -> ProtectEventsSettings(settings)
                        SettingsPage.MOTION -> MotionDetectionSettings(settings)
                        SettingsPage.PIP -> PipSettings(settings)
                        SettingsPage.MONTH -> MonthCalendarSection(settings)
                        SettingsPage.EVENTS -> EventsSection(settings)
                        SettingsPage.INVITES -> InviteScannerOptions(settings)
                        SettingsPage.TABLET_CAL -> TabletCalendarSection(activity, settings)
                        SettingsPage.ZMANIM -> ZmanimSettings(settings)
                        SettingsPage.WEATHER -> {
                            WeatherSection(settings)
                            // "Pick your town in Settings \u2192 Weather" is what the weather tile and the lighting screens say, so the town search is here too.
                            LocationSection(activity, settings)
                        }
                        SettingsPage.LOCATION -> LocationSection(activity, settings)
                        SettingsPage.MUSIC -> MusicSettings()
                        SettingsPage.PHOTOS -> ImmichSettings()
                        SettingsPage.AI -> AiSettingsSection(settings)
                        SettingsPage.STAY -> StaySection(activity, settings)
                        SettingsPage.PINS -> PinSection(activity, settings)
                        SettingsPage.OWNER -> OwnerSection(activity, settings)
                        SettingsPage.UPDATES -> UpdatesSection(activity, settings)
                        SettingsPage.BACKUP -> BackupSection(activity, settings)
                        SettingsPage.DIAGNOSTICS -> DiagnosticsSection(activity)
                        SettingsPage.PAUSED -> PausedFeaturesSection()
                        SettingsPage.ABOUT -> AboutContent(activity)
                    }
                    Spacer(Modifier.height(40.dp))
                }
            }
        }
    }
}

/** Cameras \u2192 Your cameras: the list of cameras, adding and editing one, and how a frozen stream is handled. */
@Composable
private fun CamerasSection(s: AppSettings) {
    var editing by remember { mutableStateOf<CameraConfig?>(null) }
    val type = MaterialTheme.typography
    SectionHeader("Cameras", "Add streams and tap a camera on the display to enlarge it.")
    if (s.cameras.isEmpty()) SettingsCard { Hint("No cameras yet. Paste your UniFi Protect stream link. RTSPS links are converted to RTSP automatically unless you turn that off.") }
    s.cameras.forEachIndexed { index, cam ->
        SettingsCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(cam.name + if (!cam.enabled) "  (hidden)" else "", color = Palette.Text, style = type.titleMedium)
                    Text(NetUtil.redact(cam.url), color = Palette.TextDim, style = type.bodyMedium)
                    val details = buildString {
                        append(if (cam.engine == PlayerEngine.VLC) "VLC" else "ExoPlayer")
                        append(if (cam.tcp) " \u00B7 TCP" else " \u00B7 UDP")
                        append(" \u00B7 ${cam.latencyMs} ms buffer")
                        if (cam.subUrl.isNotBlank()) append(" \u00B7 grid sub-stream")
                        if (cam.autoRtsp && NetUtil.isRtsps(cam.url)) append(" \u00B7 plays as RTSP")
                        if (cam.username.isNotBlank()) append(" \u00B7 login: ${cam.username}")
                        if (cam.decoder == DecoderMode.HARDWARE) append(" \u00B7 hardware decoder")
                        if (cam.decoder == DecoderMode.SOFTWARE) append(" \u00B7 software decoder")
                    }
                    Text(details, color = Palette.TextDim, style = type.bodySmall)
                }
                IconButton(onClick = { moveCamera(index, -1) }, enabled = index > 0) { Icon(Icons.Filled.KeyboardArrowUp, "Move ${cam.name} up") }
                IconButton(onClick = { moveCamera(index, 1) }, enabled = index < s.cameras.lastIndex) { Icon(Icons.Filled.KeyboardArrowDown, "Move ${cam.name} down") }
                IconButton(onClick = { editing = cam }) { Icon(Icons.Filled.Edit, "Edit ${cam.name}") }
            }
        }
    }
    Button(onClick = { editing = CameraConfig(name = "Camera ${s.cameras.size + 1}") }) {
        Icon(Icons.Filled.Add, null); Spacer(Modifier.width(8.dp)); Text("Add camera")
    }
    SettingsCard {
        SliderRow("Restart a frozen stream after", s.stallTimeoutSec, 5..120, 5, { "$it s" }) { v -> Prefs.update { it.copy(stallTimeoutSec = v) } }
        Hint("If the picture stops changing for this long, the stream is reopened. Retries back off and pause while Wi-Fi is down.")
        ThinDivider()
        SliderRow("Show NOT LIVE when the picture is older than", s.freezeWarnSec, 2..15, 1, { "$it s" }) { v -> Prefs.update { it.copy(freezeWarnSec = v) } }
        Hint("A frozen picture gets a red frame and a NOT LIVE banner with the time of the last real picture.")
        ThinDivider()
        SliderRow("Preventive refresh every", s.periodicRestartHours, 0..24, 1, { if (it == 0) "Off" else "$it h" }) { v -> Prefs.update { it.copy(periodicRestartHours = v) } }
        ThinDivider()
        SwitchRow("Show camera name and LIVE badge", null, s.showCameraLabels) { v -> Prefs.update { it.copy(showCameraLabels = v) } }
    }
    Hint("The detection strip and the settings it shares between UniFi Protect and movement detection on this tablet are on the Detections page. UniFi Protect, movement detection on this tablet and the small second camera each have their own page under Cameras as well.")
    editing?.let { cam ->
        CameraEditDialog(cam, s.cameras.none { it.id == cam.id }, onSave = { updated ->
            Prefs.update { st ->
                val list = if (st.cameras.any { it.id == updated.id }) st.cameras.map { if (it.id == updated.id) updated else it }
                else st.cameras + updated
                st.copy(cameras = list)
            }
            EventLog.log("Settings", "Saved camera ${updated.name}")
            editing = null
        }, onDelete = { id ->
            Prefs.update { st -> st.copy(cameras = st.cameras.filterNot { it.id == id }) }
            editing = null
        }, onDismiss = { editing = null })
    }
}

private fun moveCamera(index: Int, delta: Int) {
    Prefs.update { st ->
        val list = st.cameras.toMutableList()
        val target = index + delta
        if (index !in list.indices || target !in list.indices) return@update st
        val item = list.removeAt(index)
        list.add(target, item)
        st.copy(cameras = list)
    }
}

@Composable
private fun RtspsHelper(url: String, autoConvert: Boolean, onConvert: (String) -> Unit) {
    val converted = NetUtil.rtspsToRtsp(url) ?: return
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.CardHi).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text(if (autoConvert) "Encrypted RTSPS link. It will be played as:" else "Auto-convert is off. Plain link:", color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
        Text(NetUtil.redact(converted), color = Palette.Accent, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
        TextButton(onClick = { onConvert(converted) }) { Text("Replace with the RTSP link") }
    }
}

@Composable
private fun CameraEditDialog(initial: CameraConfig, isNew: Boolean, onSave: (CameraConfig) -> Unit, onDelete: (String) -> Unit, onDismiss: () -> Unit) {
    var c by remember { mutableStateOf(initial) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "Add camera" else "Edit camera") },
        text = {
            Column(Modifier.trackTouches().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(c.name, { v -> c = c.copy(name = v); AppState.touch() }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(c.url, { v -> c = c.copy(url = v.trim()); AppState.touch() }, label = { Text("Stream URL (RTSP or RTSPS)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                RtspsHelper(c.url, c.autoRtsp) { c = c.copy(url = it) }
                CameraLoginFields(c) { c = it }
                SwitchRow("Auto-convert RTSPS to RTSP", "Plays UniFi RTSPS on port 7441 as RTSP on port 7447 and drops ?enableSrtp.", c.autoRtsp) { v -> c = c.copy(autoRtsp = v) }
                OutlinedTextField(c.subUrl, { v -> c = c.copy(subUrl = v.trim()); AppState.touch() }, label = { Text("Optional low-res URL for the grid") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                RtspsHelper(c.subUrl, c.autoRtsp) { c = c.copy(subUrl = it) }
                Hint("With several cameras, tiles use the low-res stream and switch to the main stream when tapped. Both use the same login.")
                ChoiceRow("Player engine", PlayerEngine.entries.map { it to it.label }, c.engine) { v -> c = c.copy(engine = v) }
                ChoiceRow("Video decoder", DecoderMode.entries.map { it to it.label }, c.decoder) { v -> c = c.copy(decoder = v) }
                Hint("Auto uses hardware decoding and switches to software if the picture keeps freezing while data still arrives.")
                SwitchRow("RTSP over TCP", "Most reliable on Wi-Fi.", c.tcp) { v -> c = c.copy(tcp = v) }
                SliderRow("Buffer (latency)", c.latencyMs, 100..3000, 100, { "$it ms" }) { v -> c = c.copy(latencyMs = v) }
                ChoiceRow("Picture", ScaleMode.entries.map { it to it.label }, c.scale) { v -> c = c.copy(scale = v) }
                SwitchRow("Play audio", null, c.audio) { v -> c = c.copy(audio = v) }
                SwitchRow("Show on display", null, c.enabled) { v -> c = c.copy(enabled = v) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = {
                        testResult = "Testing\u2026"
                        scope.launch {
                            val ep = NetUtil.endpoint(NetUtil.effectiveUrl(c.url, c.autoRtsp))
                            testResult = if (ep == null) "That URL can't be parsed." else {
                                val err = NetUtil.tcpProbe(ep, 3000)
                                if (err == null) "${ep.host}:${ep.port} is reachable." else "${ep.host}:${ep.port}: $err"
                            }
                        }
                    }) { Text("Test connection") }
                    Spacer(Modifier.width(12.dp))
                    testResult?.let { Text(it, color = Palette.TextDim, style = MaterialTheme.typography.bodySmall) }
                }
                Hint("This checks network reachability, not the camera login.")
            }
        },
        confirmButton = { Button(onClick = { onSave(c) }, enabled = c.url.isNotBlank()) { Text("Save") } },
        dismissButton = {
            Row {
                if (!isNew) TextButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, null, tint = Palette.Bad); Text(" Delete", color = Palette.Bad) }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${c.name.ifBlank { "this camera" }}?") },
            text = { Text("The camera is taken off this tablet with its stream link and login. Add it again to bring it back.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete(c.id) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun LayoutSection(s: AppSettings) {
    val grid = ExtraPrefs.current.homeGrid
    CardOrderSettings(s)
    SectionHeader("Orientation")
    SettingsCard {
        ChoiceRow("Orientation", OrientationMode.entries.map { it to it.label }, s.orientation) { v -> Prefs.update { it.copy(orientation = v) } }
    }
    if (!grid) {
        SectionHeader("Classic layout", "These controls apply only when the home screen grid is off.")
        SettingsCard {
            ChoiceRow("Layout", LayoutMode.entries.map { it to it.label }, s.layout) { v -> Prefs.update { it.copy(layout = v) } }
            ChoiceRow("Side panel on the", PanelSide.entries.map { it to it.label }, s.panelSide) { v -> Prefs.update { it.copy(panelSide = v) } }
            SliderRow("Side panel width", s.panelWidthPct, 20..45, 1, { "$it%" }) { v -> Prefs.update { it.copy(panelWidthPct = v) } }
            SliderRow("Cards above/below the camera: max height", s.stripHeightDp, 120..400, 10, { "$it dp" }) { v -> Prefs.update { it.copy(stripHeightDp = v) } }
        }
        SectionHeader("Classic card sizes", "Height in the side panel and relative width in the strips.")
        SettingsCard {
            SIZED_CARDS.forEachIndexed { i, (key, name) ->
                if (i > 0) ThinDivider()
                Text(name, color = Palette.Text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp))
                SliderRow("Height in side panel", s.cardHeights[key] ?: 0, 0..700, 20, { if (it == 0) "Auto" else "$it dp" }) { v ->
                    Prefs.update { st -> st.copy(cardHeights = if (v == 0) st.cardHeights - key else st.cardHeights + (key to v)) }
                }
                SliderRow("Width above/below the camera", s.cardWidths[key] ?: defaultWidth(key), 3..40, 1, { "\u00D7" + String.format(Locale.US, "%.1f", it / 10f) }) { v ->
                    Prefs.update { st -> st.copy(cardWidths = st.cardWidths + (key to v)) }
                }
            }
            ThinDivider()
            OutlinedButton(onClick = { Prefs.update { it.copy(cardHeights = emptyMap(), cardWidths = emptyMap()) } }, modifier = Modifier.padding(vertical = 8.dp)) { Text("Reset classic card sizes") }
        }
    }
    SectionHeader("Brightness")
    SettingsCard {
        SliderRow("Daytime brightness", s.dayBrightnessPct, 0..100, 5, { if (it == 0) "System" else "$it%" }) { v -> Prefs.update { it.copy(dayBrightnessPct = v) } }
        ThinDivider()
        SwitchRow("Dim at night", "Lowers the backlight on a schedule. The stream keeps running.", s.nightDim) { v -> Prefs.update { it.copy(nightDim = v) } }
        if (s.nightDim) {
            SliderRow("Night starts", s.nightStartHour, 0..23, 1, { hourLabel(it) }) { v -> Prefs.update { it.copy(nightStartHour = v) } }
            SliderRow("Night ends", s.nightEndHour, 0..23, 1, { hourLabel(it) }) { v -> Prefs.update { it.copy(nightEndHour = v) } }
            SliderRow("Night brightness", s.nightBrightnessPct, 1..60, 1, { "$it%" }) { v -> Prefs.update { it.copy(nightBrightnessPct = v) } }
        }
    }
}

private fun hourLabel(h: Int) = when {
    h == 0 -> "12 AM"
    h < 12 -> "$h AM"
    h == 12 -> "12 PM"
    else -> "${h - 12} PM"
}

@Composable
private fun ClockSection(s: AppSettings) {
    val grid = ExtraPrefs.current.homeGrid
    SectionHeader("Clock & Hebrew date", if (grid) "Move or resize the clock in Edit home screen." else "Set where the clock bar appears on the classic dashboard.")
    SettingsCard {
        if (!grid) ChoiceRow("Clock bar", ClockPlacement.entries.map { it to it.label }, s.clockPlacement) { v -> Prefs.update { it.copy(clockPlacement = v) } }
        SwitchRow("24-hour time", null, s.use24h) { v -> Prefs.update { it.copy(use24h = v) } }
        SwitchRow("Show seconds", null, s.showSeconds) { v -> Prefs.update { it.copy(showSeconds = v) } }
    }
    SettingsCard {
        SwitchRow("Show the Hebrew date", null, s.showHebrewDate) { v -> Prefs.update { it.copy(showHebrewDate = v) } }
        if (s.showHebrewDate) {
            SwitchRow("In Hebrew letters", "Also used for holiday and parsha names.", s.hebrewDateHebrew) { v -> Prefs.update { it.copy(hebrewDateHebrew = v) } }
            ChoiceRow("Moves to the next day", HebChange.entries.map { it to it.label }, s.hebChange) { v -> Prefs.update { it.copy(hebChange = v) } }
            SwitchRow("Say when it's the evening date", "Labels the date after it moves to the next Hebrew day.", s.hebNightLabel) { v -> Prefs.update { it.copy(hebNightLabel = v) } }
            SwitchRow("This week's parsha and today's holiday", "Shown after the Hebrew date.", s.clockShowParsha) { v -> Prefs.update { it.copy(clockShowParsha = v) } }
        }
    }
    if (grid) ArtworkSettings(s)
    Hint("To add zmanim or events to the clock, see Zmanim or Calendar & events. To change the colors of the blocks, see Colors.")
}

/** Zmanim & weather \u2192 Weather: where the weather card is, the source and the units. The town search follows it (and is also on the Location page). */
@Composable
private fun WeatherSection(s: AppSettings) {
    val grid = ExtraPrefs.current.homeGrid
    SectionHeader("Weather", "Tap the weather card for the full forecast.")
    WeatherSourceSettings(s)
    SettingsCard {
        if (!grid) {
            ChoiceRow("Weather card", placementOptions, s.weatherPlacement) { v -> Prefs.update { it.copy(weatherPlacement = v) } }
            Hint("Hidden: the temperature still shows small at the end of the clock bar.")
        } else Hint("Add, move or resize Weather in Edit home screen.")
        ChoiceRow("Units", listOf(true to "\u00B0F, mph, inches", false to "\u00B0C, km/h, mm"), s.fahrenheit) { v -> Prefs.update { it.copy(fahrenheit = v) } }
    }
}

/** Zmanim & weather \u2192 Location (and at the end of Weather): the town used by the weather, holidays, parsha, candle lighting, Hebcal zmanim and the Shabbos music lock. */
@Composable
private fun LocationSection(activity: MainActivity, s: AppSettings) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Place>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    SectionHeader("Location", "Also used for holidays, parsha, candle lighting, Hebcal zmanim and the Shabbos music lock.")
    SettingsCard {
        Text(if (s.weatherPlace.isBlank()) "Location: not set" else "Location: ${s.weatherPlace}", color = Palette.Text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(query, { query = it; AppState.touch() }, label = { Text("Search town or city") }, singleLine = true, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(10.dp))
            Button(onClick = {
                searching = true
                scope.launch {
                    results = try { WeatherRepository.search(query) } catch (e: Exception) {
                        Toast.makeText(activity, "Search failed: ${e.message}", Toast.LENGTH_SHORT).show(); emptyList()
                    }
                    searching = false
                }
            }, enabled = query.isNotBlank() && !searching) { Text(if (searching) "Searching\u2026" else "Search") }
        }
        results.forEach { p ->
            // A 48 dp touch area, the text centered in it.
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) {
                    Prefs.update { it.copy(weatherPlace = "${p.name}, ${p.detail}", weatherLat = p.lat, weatherLon = p.lon) }
                    results = emptyList()
                    scope.launch { WeatherRepository.refresh(Prefs.current) }
                },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("${p.name}${if (p.detail.isNotBlank()) ", ${p.detail}" else ""}", color = Palette.Accent, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

/** Calendar & events \u2192 Month calendar: where the calendar and the upcoming list are, and what the month tile shows. */
@Composable
private fun MonthCalendarSection(s: AppSettings) {
    val grid = ExtraPrefs.current.homeGrid
    SectionHeader("Calendar & events", "Tap the month card to open the full calendar, add an event or scan an invitation.")
    SettingsCard {
        if (!grid) {
            ChoiceRow("Month calendar", placementOptions, s.monthPlacement) { v -> Prefs.update { it.copy(monthPlacement = v) } }
            ChoiceRow("Upcoming events list", placementOptions, s.agendaPlacement) { v -> Prefs.update { it.copy(agendaPlacement = v) } }
        } else Hint("Add, move or resize the Month calendar and Upcoming events in Edit home screen.")
        if (grid || s.agendaPlacement != Placement.OFF) {
            SliderRow("Upcoming events: days ahead", s.calendarDays, 1..14, 1, { "$it" }) { v -> Prefs.update { it.copy(calendarDays = v) } }
        }
    }
    SettingsCard {
        Text("Month calendar", color = Palette.Text, style = MaterialTheme.typography.titleMedium)
        SwitchRow("Hebrew day numbers in letters", "The first of each Hebrew month shows its name.", s.hebrewLetters) { v -> Prefs.update { it.copy(hebrewLetters = v) } }
        SwitchRow("Hide the month title", "Only while the clock bar already shows today's date.", s.monthCompactHeader) { v -> Prefs.update { it.copy(monthCompactHeader = v) } }
        SwitchRow("List of upcoming days under the grid", "Holidays and Rosh Chodesh. The parsha is left out when the clock bar shows it.", s.monthShowList) { v -> Prefs.update { it.copy(monthShowList = v) } }
        if (s.monthShowList) SwitchRow("Include candle lighting & havdalah in that list", null, s.monthListCandles) { v -> Prefs.update { it.copy(monthListCandles = v) } }
        Hint("Dots: purple holiday \u00B7 blue Rosh Chodesh \u00B7 green tablet-calendar event \u00B7 red your CamDeck event. The tile's background color, and the color and strength of the holiday, Shabbos and today tiles, are under Display \u2192 Colors \u2192 Month calendar tile.")
    }
}

/** Calendar & events \u2192 Your events: the events saved in CamDeck, adding and editing them. */
@Composable
private fun EventsSection(s: AppSettings) {
    var editing by remember { mutableStateOf<Pair<CustomEvent?, LocalDate>?>(null) }
    val type = MaterialTheme.typography
    SectionHeader("Your events", "Saved in CamDeck, with a backup copy in the tablet's calendar if permitted.")
    SettingsCard {
        SwitchRow("Show events in red next to the time", "Each event has its own on/off and how many days early to start.", s.eventsInClock) { v -> Prefs.update { it.copy(eventsInClock = v) } }
        ThinDivider()
        val sorted = s.customEvents.sortedWith(compareBy({ it.date }, { it.start }))
        if (sorted.isEmpty()) Hint("No events yet.")
        val timeFmt = DateTimeFormatter.ofPattern(if (s.use24h) "HH:mm" else "h:mm a", Locale.US)
        val dateFmt = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.getDefault())
        sorted.forEach { ev ->
            Row(
                Modifier.fillMaxWidth().clickable(onClickLabel = "Edit ${ev.title}", role = Role.Button) { editing = ev to ev.date }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(ev.title, color = Color(EventStore.RED), style = type.bodyLarge.merge(bidiStyle()))
                    val time = ev.start?.let { " \u00B7 " + it.format(timeFmt) } ?: " \u00B7 all day"
                    val rep = if (ev.repeat != Repeat.NONE) " \u00B7 " + ev.repeat.label.lowercase() else ""
                    val backed = if (ev.phoneEventId > 0) " \u00B7 backed up" else " \u00B7 not backed up"
                    val photo = if (ev.imagePath.isNotBlank()) " \u00B7 photo" else ""
                    Text(ev.date.format(dateFmt) + time + rep + backed + photo, color = Palette.TextDim, style = type.bodySmall)
                }
                Icon(Icons.Filled.Edit, null, tint = Palette.Accent)
            }
        }
        Button(onClick = { editing = null to LocalDate.now() }, modifier = Modifier.padding(vertical = 6.dp)) {
            Icon(Icons.Filled.Add, null); Spacer(Modifier.width(8.dp)); Text("Add event")
        }
        if (!AiKeys.hasAny(s)) Hint("To scan an invitation, add an AI key under Media & AI \u2192 AI & API keys.")
    }
    editing?.let { (ev, day) -> EventEditorDialog(ev, day, { editing = null }) }
}

/** Calendar & events \u2192 Tablet calendar: reading the tablet's calendars, which one CamDeck's events are copied to, and the sync. */
@Composable
private fun TabletCalendarSection(activity: MainActivity, s: AppSettings) {
    var calendars by remember { mutableStateOf<List<CalInfo>>(emptyList()) }
    var writable by remember { mutableStateOf<List<CalInfo>>(emptyList()) }
    val tick by AppState.resumeTick.collectAsState()
    var permTick by remember { mutableIntStateOf(0) }
    val canRead = remember(tick, permTick) { CalendarRepository.hasPermission(activity) }
    val canWrite = remember(tick, permTick) { EventStore.canWrite(activity) }
    val backup by EventStore.status.collectAsState()
    val calPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permTick++
        if (EventStore.canWrite(activity)) EventStore.backupAll(activity)
    }
    LaunchedEffect(canRead, canWrite) {
        if (canRead) calendars = CalendarRepository.calendars(activity)
        if (canWrite) writable = withContext(Dispatchers.IO) { EventStore.writableCalendars(activity) }
    }
    SectionHeader("Tablet calendar", "Shows the tablet's calendars and stores backup copies.")
    SettingsCard {
        CheckRow("Calendar access", when {
            canWrite -> "Allowed: CamDeck reads your calendars and backs up its events."
            canRead -> "Read-only: your calendars show, but CamDeck events aren't backed up yet."
            else -> "Off: only CamDeck's own events show."
        }, canWrite, if (canWrite) null else "Allow") {
            calPermission.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
        }
        if (canWrite) {
            ThinDivider()
            val options = listOf(-1L to "CamDeck (only on this tablet)") + writable.filter { it.name != "CamDeck" }.map { it.id to "${it.name} \u00B7 ${it.account}" }
            ChoiceRow("Back up CamDeck events to", options, if (writable.any { it.id == s.eventsCalendarId }) s.eventsCalendarId else -1L) { v ->
                if (v != s.eventsCalendarId) {
                    Prefs.update { it.copy(eventsCalendarId = v) }
                    EventStore.backupAll(activity, force = true)
                }
            }
            Hint("Changing calendars makes new copies. Remove old copies yourself if you don't want them. Invitation photos are never copied.")
            if (backup.isNotBlank()) Hint(backup)
        }
        if (canRead && calendars.isNotEmpty()) {
            ThinDivider()
            Text("Show these calendars (none ticked = all)", color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
            calendars.forEach { cal ->
                val on = cal.id in s.calendarIds
                // The whole row toggles it (a 48 dp touch area), not only the small box.
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = on, role = Role.Checkbox, onValueChange = { v ->
                        Prefs.update { st -> st.copy(calendarIds = if (v) st.calendarIds + cal.id else st.calendarIds - cal.id) }
                    }),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = on, onCheckedChange = null)
                    Spacer(Modifier.width(12.dp))
                    Text("${cal.name}  ", color = Palette.Text, style = MaterialTheme.typography.bodyLarge)
                    Text(cal.account, color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    CalendarSyncSettings(activity)
}

@Composable
private fun WidgetsSection(activity: MainActivity, s: AppSettings) {
    var picking by remember { mutableStateOf(false) }
    val grid = ExtraPrefs.current.homeGrid
    val type = MaterialTheme.typography
    SectionHeader("Widgets", if (grid) "Bind a widget here. On the dashboard, use Edit home screen \u2192 Add, then drag the widget's corner to resize it." else "Set a widget's position and side-panel height for the classic dashboard.")
    SettingsCard {
        SwitchRow("Allow tapping widgets", "Off makes widgets display-only, so a tap can't open another app.", s.widgetsInteractive) { v -> Prefs.update { it.copy(widgetsInteractive = v) } }
    }
    s.widgets.forEach { slot ->
        val info = remember(slot.id) { activity.widgetHost.manager.getAppWidgetInfo(slot.id) }
        val widgetName = info?.loadLabel(activity.packageManager) ?: "Widget #${slot.id}"
        SettingsCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(widgetName, color = Palette.Text, style = type.titleMedium)
                    Text(info?.provider?.packageName ?: "Provider missing (app uninstalled?)", color = Palette.TextDim, style = type.bodySmall)
                }
                IconButton(onClick = { activity.widgetHost.remove(slot.id) }) { Icon(Icons.Filled.Delete, "Remove $widgetName", tint = Palette.Bad) }
            }
            if (!grid) {
                ChoiceRow("Position", placementOptions, slot.placement) { v ->
                    Prefs.update { st -> st.copy(widgets = st.widgets.map { if (it.id == slot.id) it.copy(placement = v) else it }) }
                }
                if (slot.placement == Placement.SIDE) SliderRow("Height in side panel", slot.heightDp, 80..500, 10, { "$it dp" }) { v ->
                    Prefs.update { st -> st.copy(widgets = st.widgets.map { if (it.id == slot.id) it.copy(heightDp = v) else it }) }
                }
            }
        }
    }
    Button(onClick = { picking = true }) { Icon(Icons.Filled.Add, null); Spacer(Modifier.width(8.dp)); Text("Add widget") }
    if (picking) {
        val providers = remember { activity.widgetHost.providers() }
        AlertDialog(onDismissRequest = { picking = false }, title = { Text("Choose a widget") }, text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                if (providers.isEmpty()) Hint("No widgets found on this tablet.")
                providers.forEach { p ->
                    Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { picking = false; activity.widgetHost.add(p.info) }.padding(vertical = 10.dp)) {
                        Text(p.label, color = Palette.Text, style = type.bodyLarge)
                        Text(p.appName, color = Palette.TextDim, style = type.bodySmall)
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = { picking = false }) { Text("Close") } })
    }
}

/** Always on \u2192 Stay on screen: going back to the display, starting on boot, and the Android permissions that keep CamDeck in front. */
@Composable
private fun StaySection(activity: MainActivity, s: AppSettings) {
    val tick by AppState.resumeTick.collectAsState()
    var refresh by remember { mutableIntStateOf(0) }
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val isHome = remember(tick, refresh) { KioskHelper.isDefaultHome(activity) }
    val overlay = remember(tick, refresh) { KioskHelper.canDrawOverlays(activity) }
    val battery = remember(tick, refresh) { KioskHelper.ignoresBatteryOptimizations(activity) }
    val hibernation = remember(tick, refresh) { KioskHelper.exemptFromHibernation(activity) }
    val notifs = remember(tick, refresh) { KioskHelper.notificationsAllowed(activity) }
    val bucket = remember(tick, refresh) { KioskHelper.standbyBucket(activity) }
    SectionHeader("Always on", "Keep CamDeck on screen and return to the display after inactivity.")
    SettingsCard {
        SliderRow("Go back to the main screen after no touch for", s.homeReturnSec, 0..600, 15,
            { if (it == 0) "Never" else if (it < 60) "$it s" else if (it % 60 == 0) "${it / 60} min" else "${it / 60} min ${it % 60} s" }) { v -> Prefs.update { it.copy(homeReturnSec = v) } }
        Hint("Settings get at least 2 minutes. Auto-return pauses while the camera or photo picker is open for a scan.")
        ThinDivider()
        SwitchRow("Start on boot", "Open CamDeck after the tablet restarts.", s.startOnBoot) { v -> Prefs.update { it.copy(startOnBoot = v) } }
        SwitchRow("Bring CamDeck back if another app stays open", null, s.autoReturn) { v -> Prefs.update { it.copy(autoReturn = v) } }
        if (s.autoReturn) SliderRow("Come back after", s.autoReturnSeconds, 10..300, 10, { "$it s" }) { v -> Prefs.update { it.copy(autoReturnSeconds = v) } }
        SwitchRow("Always hold low-latency Wi-Fi lock", "Turn off to save power and reduce heat when no cameras or music are playing.", s.alwaysHoldWifiLock) { v -> Prefs.update { it.copy(alwaysHoldWifiLock = v) } }
    }
    SectionHeader("Stay in front", "Android and One UI permissions that help keep the display running.")
    SettingsCard {
        CheckRow("Use CamDeck as the Home app", "After reboot Android opens CamDeck, and Home returns here.", isHome, if (isHome) "Change" else "Set") { KioskHelper.openExternal(activity, KioskHelper.homeSettingsIntent()) }
        ThinDivider()
        CheckRow("Display over other apps", "Lets CamDeck reopen itself after a reboot, crash or when another app covers it.", overlay, if (overlay) null else "Allow") { KioskHelper.openExternal(activity, KioskHelper.overlayIntent(activity)) }
        ThinDivider()
        CheckRow("Battery: Unrestricted", "Stops battery optimization from pausing the stream and keep-alive service.", battery, if (battery) null else "Allow") { KioskHelper.openExternal(activity, KioskHelper.batteryIntent(activity)) }
        ThinDivider()
        if (KioskHelper.isSamsung()) {
            CheckRow("Samsung: Never sleeping apps", "Add CamDeck under Battery \u2192 Background usage limits \u2192 Never sleeping apps. This can't be checked automatically.", null, "Open") {
                KioskHelper.openExternal(activity, KioskHelper.samsungNeverSleepIntent(), Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
            ThinDivider()
        }
        if (hibernation != null) {
            CheckRow("Don't pause app if unused", "Turn off Pause app activity if unused so permissions aren't revoked.", hibernation, if (hibernation) null else "Open") { KioskHelper.openExternal(activity, KioskHelper.hibernationIntent(activity)) }
            ThinDivider()
        }
        CheckRow("Notification permission", "Shows the notice that keeps the service in the foreground.", notifs, if (notifs) null else "Allow") {
            if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        ThinDivider()
        Hint("Android standby status: $bucket.")
    }
}

/** Always on \u2192 Pin & lock: pinning the display, the Settings PIN and the lighting PIN. */
@Composable
private fun PinSection(activity: MainActivity, s: AppSettings) {
    var pinDraft by remember { mutableStateOf("") }
    var pinAgain by remember { mutableStateOf("") }
    var confirmRemovePin by remember { mutableStateOf(false) }
    SectionHeader("Pin & lock")
    SettingsCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = {
                try { activity.startLockTask() } catch (_: Exception) { Toast.makeText(activity, "Turn on Settings \u2192 Security \u2192 Pin app first", Toast.LENGTH_LONG).show() }
            }) { Text("Pin display now") }
            OutlinedButton(onClick = {
                AppState.suppressAutoReturn(10 * 60_000L)
                try { activity.stopLockTask() } catch (_: Exception) {}
                val other = KioskHelper.otherLauncherIntent(activity)
                if (other != null) KioskHelper.openExternal(activity, other) else activity.moveTaskToBack(true)
            }) { Text("Use other apps for 10 min") }
        }
        Hint("Samsung's app pin is lost on reboot. Device-owner mode can re-pin automatically.")
        ThinDivider()
        Text(if (s.pin.isBlank()) "Settings PIN: not set" else "Settings PIN: set", color = Palette.Text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp))
        // Typed twice, and only saved when both match, so one mistyped digit can't lock you out of Settings.
        OutlinedTextField(pinDraft, { v -> pinDraft = v.filter { it.isDigit() }.take(8); AppState.touch() }, label = { Text("New PIN (4\u20138 digits)") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
        OutlinedTextField(pinAgain, { v -> pinAgain = v.filter { it.isDigit() }.take(8); AppState.touch() }, label = { Text("Type it again") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
        if (pinAgain.isNotEmpty() && pinAgain != pinDraft) Text("The two PINs don't match", color = Palette.Bad, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
            Button(onClick = {
                Prefs.update { it.copy(pin = pinDraft) }; pinDraft = ""; pinAgain = ""
                Toast.makeText(activity, "PIN saved", Toast.LENGTH_SHORT).show()
            }, enabled = pinDraft.length >= 4 && pinDraft == pinAgain) { Text("Save") }
            if (s.pin.isNotBlank()) {
                Spacer(Modifier.width(6.dp)); TextButton(onClick = { confirmRemovePin = true }) { Text("Remove") }
            }
        }
        Hint("Forgot it? From a computer: adb shell am broadcast -a app.camdeck.RESET_PIN -n app.camdeck/.kiosk.AdminCommandReceiver")
        ThinDivider()
        // Its own PIN for the lights, kept by the lights code (lights/LightPin.kt); this is only its settings card.
        LightPinSettings()
    }
    if (confirmRemovePin) {
        AlertDialog(
            onDismissRequest = { confirmRemovePin = false },
            title = { Text("Remove the Settings PIN?") },
            text = { Text("Anyone who can touch the screen will be able to open Settings and the home screen editor without a PIN. You can set a new one at any time.") },
            confirmButton = { TextButton(onClick = { confirmRemovePin = false; Prefs.update { it.copy(pin = "") } }) { Text("Remove PIN") } },
            dismissButton = { TextButton(onClick = { confirmRemovePin = false }) { Text("Cancel") } },
        )
    }
}

/** Always on \u2192 Device owner: the optional kiosk mode that survives a reboot. */
@Composable
private fun OwnerSection(activity: MainActivity, s: AppSettings) {
    val tick by AppState.resumeTick.collectAsState()
    var refresh by remember { mutableIntStateOf(0) }
    val owner = remember(tick, refresh) { KioskHelper.isDeviceOwner(activity) }
    var showRemoveOwner by remember { mutableStateOf(false) }
    SectionHeader("Device-owner kiosk (advanced)")
    SettingsCard {
        CheckRow("Device owner", if (owner) "Active. CamDeck re-pins after boot, stays the Home app, keeps the screen on while charging and can install updates without a prompt."
        else "Optional kiosk mode that survives reboot. Set up once with adb.", owner, null) {}
        SwitchRow("Re-pin automatically (device owner only)", null, s.autoLockTask) { v -> Prefs.update { it.copy(autoLockTask = v) } }
        if (!owner) Hint("1) Remove Samsung and Google accounts from the tablet.\n2) Enable USB debugging and run:\n   adb shell dpm set-device-owner app.camdeck/.kiosk.AdminReceiver\n3) Add the accounts back afterwards if you want.")
        else OutlinedButton(onClick = { showRemoveOwner = true }) { Text("Remove device owner") }
    }
    if (showRemoveOwner) AlertDialog(onDismissRequest = { showRemoveOwner = false }, title = { Text("Remove device owner?") },
        text = { Text("Unpins the display and turns CamDeck back into a normal app. You can set it up again later with adb.") },
        confirmButton = { Button(onClick = {
            try { activity.stopLockTask() } catch (_: Exception) {}
            KioskHelper.removeDeviceOwner(activity); showRemoveOwner = false; refresh++
        }) { Text("Remove") } }, dismissButton = { TextButton(onClick = { showRemoveOwner = false }) { Text("Cancel") } })
}

@Composable
private fun UpdatesSection(activity: MainActivity, s: AppSettings) {
    val state by UpdateManager.state.collectAsState()
    val tick by AppState.resumeTick.collectAsState()
    val canInstall = remember(tick) { UpdateManager.canInstall(activity) }
    var repoDraft by remember(s.updateRepo) { mutableStateOf(s.updateRepo) }
    var tokenDraft by remember { mutableStateOf("") }
    val type = MaterialTheme.typography
    SectionHeader("Updates", "Installs new builds from GitHub Releases.")
    SettingsCard {
        Text("Installed: ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})", color = Palette.Text, style = type.titleMedium)
        val st = state
        val statusText = when (st) {
            UpdateManager.State.Idle -> "Not checked yet."
            UpdateManager.State.Checking -> "Checking GitHub\u2026"
            is UpdateManager.State.UpToDate -> "Up to date. Latest release is ${st.latestTag}."
            is UpdateManager.State.Available -> "Update available: ${st.release.tag}"
            is UpdateManager.State.Downloading -> "Downloading ${st.release.tag}\u2026 ${(st.progress * 100).roundToInt()}%"
            is UpdateManager.State.Installing -> st.message
            is UpdateManager.State.Error -> "Problem: ${st.message}"
        }
        Text(statusText, color = if (st is UpdateManager.State.Error) Palette.Bad else Palette.TextDim, style = type.bodyMedium, modifier = Modifier.padding(vertical = 6.dp))
        if (st is UpdateManager.State.Downloading) LinearProgressIndicator(progress = { st.progress }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
        // What the update brings, from the release's list of changes (nothing for older releases without one).
        val notes = when (st) {
            is UpdateManager.State.Available -> st.release.notes
            is UpdateManager.State.Downloading -> st.release.notes
            else -> ""
        }
        if (notes.isNotBlank()) ReleaseNotes(notes)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = { UpdateManager.startCheck(Prefs.current) }) { Text("Check now") }
            if (st is UpdateManager.State.Available) Button(onClick = {
                if (!UpdateManager.canInstall(activity)) KioskHelper.openExternal(activity, UpdateManager.permissionIntent(activity))
                else UpdateManager.startInstall(activity, Prefs.current, st.release)
            }) { Text("Download & install ${st.release.tag}") }
        }
    }
    SettingsCard {
        CheckRow("Allow CamDeck to install updates", "Android's Install unknown apps permission.", canInstall, if (canInstall) null else "Allow") { KioskHelper.openExternal(activity, UpdateManager.permissionIntent(activity)) }
        ThinDivider()
        SwitchRow("Install updates automatically", "Checks every 6 hours. Without device-owner mode, Android still asks you to confirm.", s.autoUpdate) { v -> Prefs.update { it.copy(autoUpdate = v) } }
    }
    SettingsCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(repoDraft, { repoDraft = it.trim() }, label = { Text("GitHub repository (owner/name)") }, singleLine = true, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(10.dp))
            Button(onClick = { Prefs.update { it.copy(updateRepo = repoDraft) } }, enabled = repoDraft != s.updateRepo && repoDraft.contains('/')) { Text("Save") }
        }
        Spacer(Modifier.height(8.dp))
        Text(if (s.updateToken.isBlank()) "Access token: none (public repositories only)" else "Access token: saved", color = Palette.Text, style = type.bodyLarge)
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(tokenDraft, { tokenDraft = it.trim() }, label = { Text("Access token for a private repository") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.weight(1f))
            Spacer(Modifier.width(10.dp))
            Button(onClick = { Prefs.update { it.copy(updateToken = tokenDraft) }; tokenDraft = "" }, enabled = tokenDraft.isNotBlank()) { Text("Save") }
            if (s.updateToken.isNotBlank()) {
                Spacer(Modifier.width(6.dp)); TextButton(onClick = { Prefs.update { it.copy(updateToken = "") } }) { Text("Remove") }
            }
        }
        Hint("For a private repository, use a fine-grained GitHub token limited to this repository with Contents: Read-only. The token stays on this tablet and isn't exported.")
    }
}

@Composable
private fun DiagnosticsSection(activity: MainActivity) {
    val lines by EventLog.flow.collectAsState()
    var confirmClear by remember { mutableStateOf(false) }
    SectionHeader("Diagnostics", "Boots, reconnects, stalls, updates and crashes, newest first. Stream tokens are shortened; API keys aren't logged.")
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(onClick = {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, EventLog.asText())
            KioskHelper.openExternal(activity, Intent.createChooser(send, "Share CamDeck log"))
        }) { Text("Share log") }
        OutlinedButton(onClick = { confirmClear = true }, enabled = lines.isNotEmpty()) { Text("Clear") }
    }
    SettingsCard {
        Text(if (lines.isEmpty()) "Log is empty." else lines.takeLast(300).asReversed().joinToString("\n"), color = Palette.TextDim, fontSize = 12.sp, fontFamily = FontFamily.Monospace, lineHeight = 16.sp)
    }
    // Detailed logging per area, off unless switched on (ui/DebugLogSettings.kt).
    DebugLogSettings(activity)
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear the log?") },
            text = { Text("The ${lines.size} lines are deleted and can't be brought back. Tap Share log first if you want to keep them.") },
            confirmButton = { TextButton(onClick = { confirmClear = false; EventLog.clear() }) { Text("Clear") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun BackupSection(activity: MainActivity, s: AppSettings) {
    var importText by remember { mutableStateOf("") }
    var confirmImport by remember { mutableStateOf(false) }
    SectionHeader("Backup", "Save cameras, layout and events for a reinstall or a second tablet.")
    AutoBackupSettings(activity)
    // The API keys are kept out of the settings backup, so they have their own passphrase-locked file (ui/KeyVaultSettings.kt).
    KeyVaultSettings()
    SectionHeader("Copy and paste", "Send the settings as text, or paste them back in.")
    SettingsCard {
        Hint("The export includes stream URLs, camera logins and events, but not the Settings PIN, the GitHub token or API keys. Invitation photos, music and Shabbos-lock settings aren't included. Keep it private.")
        OutlinedButton(onClick = {
            val json = s.copy(widgets = emptyList(), updateToken = "", googleWeatherKey = "", visionKey = "", pin = "").toJson().toString(2)
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, json)
            KioskHelper.openExternal(activity, Intent.createChooser(send, "Export CamDeck settings"))
        }) { Text("Export settings") }
        SpacerV(10)
        OutlinedTextField(importText, { importText = it; AppState.touch() }, label = { Text("Paste exported settings here") }, modifier = Modifier.fillMaxWidth().height(140.dp))
        SpacerV(6)
        Button(onClick = { confirmImport = true }, enabled = importText.isNotBlank()) { Text("Import") }
        Hint("Importing replaces the cameras, layout and events on this tablet. This tablet keeps its own Settings PIN, keys, update settings and widgets.")
    }
    if (confirmImport) {
        AlertDialog(
            onDismissRequest = { confirmImport = false },
            title = { Text("Replace the settings on this tablet?") },
            text = { Text("The pasted settings replace the cameras, layout and events saved here. Back up first if you may want the current ones back.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmImport = false
                    try {
                        val root = JSONObject(importText)
                        // Anything that isn't a CamDeck export (an empty object, other JSON) used to be read as all defaults and replaced everything.
                        if (!root.has("cameras") && !root.has("customEvents")) throw IllegalArgumentException("Not a CamDeck export")
                        val parsed = AppSettings.fromJson(root)
                        Prefs.update { cur ->
                            val ids = cur.customEvents.associateBy { it.id }
                            parsed.copy(
                                // The same rules as restoring a backup file: this tablet keeps its own camera passwords, PIN, keys and update settings,
                                // and an event's link to a calendar entry on another tablet is dropped.
                                cameras = BackupScrub.restoreCameras(parsed.cameras, cur.cameras),
                                customEvents = parsed.customEvents.map { ev ->
                                    val prior = ids[ev.id]
                                    if (prior != null && prior.phoneEventId > 0) ev.copy(phoneEventId = prior.phoneEventId) else ev.copy(phoneEventId = -1L)
                                },
                                widgets = cur.widgets,
                                updateToken = cur.updateToken,
                                googleWeatherKey = cur.googleWeatherKey,
                                visionKey = cur.visionKey,
                                pin = cur.pin,
                                updateRepo = cur.updateRepo,
                                autoUpdate = cur.autoUpdate,
                                eventsCalendarId = cur.eventsCalendarId,
                            )
                        }
                        importText = ""
                        Toast.makeText(activity, "Settings imported", Toast.LENGTH_SHORT).show()
                    } catch (_: Exception) {
                        Toast.makeText(activity, "That doesn't look like a CamDeck export", Toast.LENGTH_LONG).show()
                    }
                }) { Text("Replace") }
            },
            dismissButton = { TextButton(onClick = { confirmImport = false }) { Text("Cancel") } },
        )
    }
}
