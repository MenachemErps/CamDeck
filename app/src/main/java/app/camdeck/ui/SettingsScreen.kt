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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.AppState
import app.camdeck.BuildConfig
import app.camdeck.data.AppSettings
import app.camdeck.data.CameraConfig
import app.camdeck.data.ClockPlacement
import app.camdeck.data.AiKeys
import app.camdeck.data.CustomEvent
import app.camdeck.data.DecoderMode
import app.camdeck.data.HebChange
import app.camdeck.data.LayoutMode
import app.camdeck.data.OrientationMode
import app.camdeck.data.PanelSide
import app.camdeck.data.Placement
import app.camdeck.data.PlayerEngine
import app.camdeck.data.Prefs
import app.camdeck.data.Repeat
import app.camdeck.data.ScaleMode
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

private enum class Section(val title: String, val icon: String) {
    CAMERAS("Cameras", "\uD83D\uDCF9"),
    LAYOUT("Screen layout", "\uD83D\uDDA5\uFE0F"),
    CLOCK("Clock & Hebrew date", "\uD83D\uDD52"),
    ZMANIM("Zmanim", "\uD83D\uDD6F\uFE0F"),
    CALENDAR("Calendar & events", "\uD83D\uDCC5"),
    AI("AI & API keys", "\uD83E\uDD16"),
    WEATHER("Weather", "\u26C5"),
    MUSIC("Music", "\uD83C\uDFB5"),
    PHOTOS("Photos", "\uD83D\uDDBC\uFE0F"),
    WIDGETS("Widgets", "\uD83E\uDDE9"),
    KIOSK("Always on", "\uD83D\uDD12"),
    UPDATES("Updates", "\u2B06\uFE0F"),
    DIAGNOSTICS("Diagnostics", "\uD83E\uDE7A"),
    BACKUP("Backup", "\uD83D\uDCBE"),
    ABOUT("About", "\u2139\uFE0F"),
}

private val placementOptions = Placement.entries.map { it to it.label }

@Composable
fun SettingsScreen(activity: MainActivity, settings: AppSettings, onClose: () -> Unit) {
    var section by rememberSaveable { mutableStateOf(Section.CAMERAS) }
    BoxWithConstraints(Modifier.fillMaxSize().background(Palette.Bg)) {
        // Portrait (about 600 dp wide on the Tab A7 Lite): a narrower menu leaves the settings room.
        val narrow = maxWidth < 760.dp
        val railWidth = if (narrow) 184.dp else 230.dp
        Row(Modifier.fillMaxSize()) {
            // Navigation rail
            Column(
                Modifier
                    .width(railWidth)
                    .fillMaxHeight()
                    .background(Palette.Surface)
                    .padding(if (narrow) 8.dp else 12.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Palette.Text)
                    }
                    Text("Settings", color = Palette.Text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(8.dp))
                Section.entries.forEach { s ->
                    val sel = s == section
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (sel) Palette.CardHi else Palette.Surface)
                            .clickable { section = s }
                            .padding(horizontal = if (narrow) 10.dp else 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(s.icon, fontSize = 18.sp)
                        Spacer(Modifier.width(if (narrow) 8.dp else 12.dp))
                        Text(s.title, color = if (sel) Palette.Accent else Palette.Text, fontSize = if (narrow) 15.sp else 16.sp)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Button(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Back to display") }
            }
            // Content
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = if (narrow) 14.dp else 24.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (section) {
                    Section.CAMERAS -> CamerasSection(settings)
                    Section.LAYOUT -> LayoutSection(settings)
                    Section.CLOCK -> ClockSection(settings)
                    Section.ZMANIM -> ZmanimSettings(settings)
                    Section.CALENDAR -> CalendarSection(activity, settings)
                    Section.AI -> AiSettingsSection(settings)
                    Section.WEATHER -> WeatherSection(activity, settings)
                    Section.MUSIC -> MusicSettings()
                    Section.PHOTOS -> ImmichSettings()
                    Section.WIDGETS -> WidgetsSection(activity, settings)
                    Section.KIOSK -> KioskSection(activity, settings)
                    Section.UPDATES -> UpdatesSection(activity, settings)
                    Section.DIAGNOSTICS -> DiagnosticsSection(activity)
                    Section.BACKUP -> BackupSection(activity, settings)
                    Section.ABOUT -> AboutSection()
                }
                Spacer(Modifier.height(40.dp))
            }
        }
    }
}

// ---------------------------------------------------------------- Cameras

@Composable
private fun CamerasSection(s: AppSettings) {
    var editing by remember { mutableStateOf<CameraConfig?>(null) }
    SectionHeader("Cameras", "One stream today; add more any time and they tile automatically. Tap a tile on the display to enlarge it.")
    if (s.cameras.isEmpty()) {
        SettingsCard { Hint("No cameras yet. Paste your UniFi Protect link. Both rtsp://10.0.0.1:7447/<id> and rtsps://10.0.0.1:7441/<id>?enableSrtp work; rtsps links are played as rtsp automatically.") }
    }
    s.cameras.forEachIndexed { index, cam ->
        SettingsCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(cam.name + if (!cam.enabled) "  (hidden)" else "", color = Palette.Text, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                    Text(NetUtil.redact(cam.url), color = Palette.TextDim, fontSize = 13.sp)
                    val details = buildString {
                        append(if (cam.engine == PlayerEngine.VLC) "VLC" else "ExoPlayer")
                        append(" \u00B7 ")
                        append(if (cam.tcp) "TCP" else "UDP")
                        append(" \u00B7 ${cam.latencyMs} ms buffer")
                        if (cam.subUrl.isNotBlank()) append(" \u00B7 grid sub-stream")
                        if (cam.autoRtsp && NetUtil.isRtsps(cam.url)) append(" \u00B7 plays as rtsp://")
                        if (cam.username.isNotBlank()) append(" \u00B7 login: ${cam.username}")
                        if (cam.decoder == DecoderMode.HARDWARE) append(" \u00B7 hardware decoder")
                        if (cam.decoder == DecoderMode.SOFTWARE) append(" \u00B7 software decoder")
                    }
                    Text(details, color = Palette.TextDim, fontSize = 12.sp)
                }
                IconButton(onClick = { moveCamera(index, -1) }, enabled = index > 0) {
                    Icon(Icons.Filled.KeyboardArrowUp, "Move up", tint = Palette.TextDim)
                }
                IconButton(onClick = { moveCamera(index, 1) }, enabled = index < s.cameras.size - 1) {
                    Icon(Icons.Filled.KeyboardArrowDown, "Move down", tint = Palette.TextDim)
                }
                IconButton(onClick = { editing = cam }) { Icon(Icons.Filled.Edit, "Edit", tint = Palette.Accent) }
            }
        }
    }
    Button(onClick = { editing = CameraConfig(name = "Camera ${s.cameras.size + 1}") }) {
        Icon(Icons.Filled.Add, null)
        Spacer(Modifier.width(8.dp))
        Text("Add camera")
    }

    SettingsCard {
        SliderRow("Restart a frozen stream after", s.stallTimeoutSec, 5..120, 5, { "$it s" }) { v ->
            Prefs.update { it.copy(stallTimeoutSec = v) }
        }
        Hint("If the picture stops changing for this long, the stream is reopened. Retries back off 2 \u2192 4 \u2192 8 \u2192 16 \u2192 30 s, and pause while Wi-Fi is down.")
        ThinDivider()
        SliderRow("Show NOT LIVE when the picture is older than", s.freezeWarnSec, 2..15, 1, { "$it s" }) { v ->
            Prefs.update { it.copy(freezeWarnSec = v) }
        }
        Hint("LIVE is only shown while new pictures are reaching the screen. A frozen picture gets a red frame and a NOT LIVE banner with the time of the last real picture.")
        ThinDivider()
        SliderRow("Preventive refresh every", s.periodicRestartHours, 0..24, 1, { if (it == 0) "Off" else "$it h" }) { v ->
            Prefs.update { it.copy(periodicRestartHours = v) }
        }
        ThinDivider()
        SwitchRow("Show camera name and LIVE badge", null, s.showCameraLabels) { v -> Prefs.update { it.copy(showCameraLabels = v) } }
    }

    editing?.let { cam ->
        CameraEditDialog(
            initial = cam,
            isNew = s.cameras.none { it.id == cam.id },
            onSave = { updated ->
                Prefs.update { st ->
                    val list = if (st.cameras.any { it.id == updated.id }) st.cameras.map { if (it.id == updated.id) updated else it }
                    else st.cameras + updated
                    st.copy(cameras = list)
                }
                EventLog.log("Settings", "Saved camera ${updated.name}")
                editing = null
            },
            onDelete = { id ->
                Prefs.update { st -> st.copy(cameras = st.cameras.filterNot { it.id == id }) }
                editing = null
            },
            onDismiss = { editing = null }
        )
    }
}

private fun moveCamera(index: Int, delta: Int) {
    Prefs.update { st ->
        val list = st.cameras.toMutableList()
        val target = index + delta
        if (target !in list.indices) return@update st
        val item = list.removeAt(index)
        list.add(target, item)
        st.copy(cameras = list)
    }
}

/** Shows what an rtsps:// link will be played as, with a button to rewrite the field permanently. */
@Composable
private fun RtspsHelper(url: String, autoConvert: Boolean, onConvert: (String) -> Unit) {
    val converted = NetUtil.rtspsToRtsp(url) ?: return
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.CardHi)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(
            if (autoConvert) "Encrypted rtsps link. It will be played as:" else "Encrypted rtsps link. Auto-convert is off, so it will be tried as-is. Plain link:",
            color = Palette.TextDim, fontSize = 13.sp
        )
        Text(NetUtil.redact(converted), color = Palette.Accent, fontSize = 14.sp, fontFamily = FontFamily.Monospace)
        TextButton(onClick = { onConvert(converted) }) { Text("Replace the link with the rtsp:// version") }
    }
}

@Composable
private fun CameraEditDialog(
    initial: CameraConfig,
    isNew: Boolean,
    onSave: (CameraConfig) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var c by remember { mutableStateOf(initial) }
    var testResult by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "Add camera" else "Edit camera") },
        text = {
            Column(Modifier.trackTouches().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(c.name, { v -> c = c.copy(name = v); AppState.touch() }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    c.url, { v -> c = c.copy(url = v.trim()); AppState.touch() },
                    label = { Text("Stream URL (rtsp:// or rtsps://)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                )
                RtspsHelper(c.url, c.autoRtsp) { converted -> c = c.copy(url = converted) }
                CameraLoginFields(c) { updated -> c = updated }
                SwitchRow(
                    "Auto-convert rtsps:// to rtsp://",
                    "Plays UniFi rtsps:7441 links as rtsp:7447 and drops ?enableSrtp. Turn off only to try RTSPS directly.",
                    c.autoRtsp
                ) { v -> c = c.copy(autoRtsp = v) }
                OutlinedTextField(
                    c.subUrl, { v -> c = c.copy(subUrl = v.trim()); AppState.touch() },
                    label = { Text("Optional low-res URL for the grid") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                )
                RtspsHelper(c.subUrl, c.autoRtsp) { converted -> c = c.copy(subUrl = converted) }
                Hint("With several cameras, tiles use the low-res stream (UniFi \"Medium/Low\" quality) and switch to the main stream when you tap one. The same login is used for both.")
                ChoiceRow("Player engine", PlayerEngine.entries.map { it to it.label }, c.engine) { v -> c = c.copy(engine = v) }
                ChoiceRow("Video decoder", DecoderMode.entries.map { it to it.label }, c.decoder) { v -> c = c.copy(decoder = v) }
                Hint("Auto uses the tablet's hardware decoder and switches this camera to software decoding if the picture keeps freezing while data is still arriving.")
                SwitchRow("RTSP over TCP", "Same as cvlc --rtsp-tcp. Most reliable on Wi-Fi.", c.tcp) { v -> c = c.copy(tcp = v) }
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
                                if (err == null) "\u2705 ${ep.host}:${ep.port} is reachable." else "\u274C ${ep.host}:${ep.port}: $err"
                            }
                        }
                    }) { Text("Test connection") }
                    Spacer(Modifier.width(12.dp))
                    testResult?.let { Text(it, color = Palette.TextDim, fontSize = 13.sp) }
                }
                Hint("Test connection checks the camera can be reached; a wrong login shows up on the display as \"could not open\".")
            }
        },
        confirmButton = {
            Button(onClick = { onSave(c) }, enabled = c.url.isNotBlank()) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (!isNew) TextButton(onClick = { onDelete(c.id) }) {
                    Icon(Icons.Filled.Delete, null, tint = Palette.Bad)
                    Text(" Delete", color = Palette.Bad)
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}

// ---------------------------------------------------------------- Screen layout

@Composable
private fun LayoutSection(s: AppSettings) {
    SectionHeader("Screen layout", "The overall arrangement. Each card's own position is set in its section (Weather, Calendar & events, Zmanim, Music, Photos, Widgets); their order is set below.")
    SettingsCard {
        ChoiceRow("Layout", LayoutMode.entries.map { it to it.label }, s.layout) { v -> Prefs.update { it.copy(layout = v) } }
        ChoiceRow("Side panel on the", PanelSide.entries.map { it to it.label }, s.panelSide) { v -> Prefs.update { it.copy(panelSide = v) } }
        SliderRow("Side panel width", s.panelWidthPct, 20..45, 1, { "$it%" }) { v -> Prefs.update { it.copy(panelWidthPct = v) } }
        SliderRow("Cards above/below the camera: max height", s.stripHeightDp, 120..400, 10, { "$it dp" }) { v ->
            Prefs.update { it.copy(stripHeightDp = v) }
        }
        Hint("Cards above or below the camera are only as tall as their content, up to this height.")
        ChoiceRow("Orientation", OrientationMode.entries.map { it to it.label }, s.orientation) { v -> Prefs.update { it.copy(orientation = v) } }
    }
    CardOrderSettings(s)
    SectionHeader("Card sizes", "Height in the side panel (Auto = as tall as the content) and width when above/below the camera.")
    SettingsCard {
        SIZED_CARDS.forEachIndexed { i, (key, name) ->
            if (i > 0) ThinDivider()
            Text(name, color = Palette.Text, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 6.dp))
            SliderRow("Height in side panel", s.cardHeights[key] ?: 0, 0..700, 20, { if (it == 0) "Auto" else "$it dp" }) { v ->
                Prefs.update { st -> st.copy(cardHeights = if (v == 0) st.cardHeights - key else st.cardHeights + (key to v)) }
            }
            SliderRow("Width above/below the camera", s.cardWidths[key] ?: defaultWidth(key), 3..40, 1, { "\u00D7" + String.format(Locale.US, "%.1f", it / 10f) }) { v ->
                Prefs.update { st -> st.copy(cardWidths = st.cardWidths + (key to v)) }
            }
        }
        ThinDivider()
        OutlinedButton(onClick = { Prefs.update { it.copy(cardHeights = emptyMap(), cardWidths = emptyMap()) } }, modifier = Modifier.padding(vertical = 8.dp)) {
            Text("Reset all card sizes")
        }
    }
    SectionHeader("Brightness")
    SettingsCard {
        SliderRow("Daytime brightness", s.dayBrightnessPct, 0..100, 5, { if (it == 0) "System" else "$it%" }) { v ->
            Prefs.update { it.copy(dayBrightnessPct = v) }
        }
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

// ---------------------------------------------------------------- Clock & Hebrew date

@Composable
private fun ClockSection(s: AppSettings) {
    SectionHeader(
        "Clock & Hebrew date",
        "The bar with the time. Left to right: time, date and Hebrew date, your events in red, then any zmanim set to \"Next to the time\"."
    )
    SettingsCard {
        ChoiceRow("Clock bar", ClockPlacement.entries.map { it to it.label }, s.clockPlacement) { v -> Prefs.update { it.copy(clockPlacement = v) } }
        SwitchRow("24-hour time", null, s.use24h) { v -> Prefs.update { it.copy(use24h = v) } }
        SwitchRow("Show seconds", null, s.showSeconds) { v -> Prefs.update { it.copy(showSeconds = v) } }
    }
    SettingsCard {
        SwitchRow("Show the Hebrew date", null, s.showHebrewDate) { v -> Prefs.update { it.copy(showHebrewDate = v) } }
        if (s.showHebrewDate) {
            SwitchRow(
                "In Hebrew letters",
                "\u05DB\u05F4\u05D6 \u05DB\u05E1\u05DC\u05D5 \u05EA\u05E9\u05E4\u05F4\u05D6 instead of 27 Kislev 5787. Also used for holiday and parsha names.",
                s.hebrewDateHebrew
            ) { v -> Prefs.update { it.copy(hebrewDateHebrew = v) } }
            ChoiceRow("Moves to the next day", HebChange.entries.map { it to it.label }, s.hebChange) { v -> Prefs.update { it.copy(hebChange = v) } }
            SwitchRow(
                "Say when it's the evening date",
                "After it moves, shows \u05DC\u05D9\u05DC \u05DB\u05F4\u05D7 \u05DB\u05E1\u05DC\u05D5 (\"Night of 28 Kislev\"), so it's clear why it's a day ahead of the regular date.",
                s.hebNightLabel
            ) { v -> Prefs.update { it.copy(hebNightLabel = v) } }
            SwitchRow("This week's parsha and today's holiday", "Shown after the Hebrew date.", s.clockShowParsha) { v ->
                Prefs.update { it.copy(clockShowParsha = v) }
            }
        }
    }
    Hint("Zmanim and your own events can also go in this bar: see Zmanim, and Calendar & events.")
}

// ---------------------------------------------------------------- Weather

@Composable
private fun WeatherSection(activity: MainActivity, s: AppSettings) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Place>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }

    SectionHeader("Weather", "Tap the weather card for the full forecast.")
    WeatherSourceSettings(s)
    SettingsCard {
        ChoiceRow("Weather card", placementOptions, s.weatherPlacement) { v -> Prefs.update { it.copy(weatherPlacement = v) } }
        Hint("Hidden: the temperature still shows small at the end of the clock bar.")
        ChoiceRow("Units", listOf(true to "\u00B0F, mph, inches", false to "\u00B0C, km/h, mm"), s.fahrenheit) { v -> Prefs.update { it.copy(fahrenheit = v) } }
    }
    SectionHeader("Location", "Also used for holidays, parsha, the weekly candle lighting, Hebcal zmanim and the Shabbos music lock.")
    SettingsCard {
        Text(
            if (s.weatherPlace.isBlank()) "Location: not set" else "Location: ${s.weatherPlace}",
            color = Palette.Text, fontSize = 15.sp, modifier = Modifier.padding(vertical = 6.dp)
        )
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
            }, enabled = query.isNotBlank() && !searching) { Text(if (searching) "\u2026" else "Search") }
        }
        results.forEach { p ->
            Text(
                "${p.name}${if (p.detail.isNotBlank()) ", ${p.detail}" else ""}",
                color = Palette.Accent, fontSize = 15.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        Prefs.update { it.copy(weatherPlace = "${p.name}, ${p.detail}", weatherLat = p.lat, weatherLon = p.lon) }
                        results = emptyList()
                        scope.launch { WeatherRepository.refresh(Prefs.current) }
                    }
                    .padding(vertical = 8.dp)
            )
        }
    }
}

// ---------------------------------------------------------------- Calendar & events

@Composable
private fun CalendarSection(activity: MainActivity, s: AppSettings) {
    var calendars by remember { mutableStateOf<List<CalInfo>>(emptyList()) }
    var writable by remember { mutableStateOf<List<CalInfo>>(emptyList()) }
    val tick by AppState.resumeTick.collectAsState()
    var permTick by remember { mutableStateOf(0) }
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
    var editing by remember { mutableStateOf<Pair<CustomEvent?, LocalDate>?>(null) }

    SectionHeader("Calendar & events", "Tap the month card for the big calendar, where you can also add, scan and edit events.")
    SettingsCard {
        ChoiceRow("Month calendar", placementOptions, s.monthPlacement) { v -> Prefs.update { it.copy(monthPlacement = v) } }
        ChoiceRow("Upcoming events list", placementOptions, s.agendaPlacement) { v -> Prefs.update { it.copy(agendaPlacement = v) } }
        if (s.agendaPlacement != Placement.OFF) {
            SliderRow("Upcoming events: days ahead", s.calendarDays, 1..14, 1, { "$it" }) { v -> Prefs.update { it.copy(calendarDays = v) } }
        }
    }
    SettingsCard {
        Text("Month calendar", color = Palette.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        SwitchRow("Hebrew day numbers in letters", "\u05D6\u05F3 instead of 7. The 1st of each Hebrew month shows its name.", s.hebrewLetters) { v ->
            Prefs.update { it.copy(hebrewLetters = v) }
        }
        SwitchRow("Hide the month title", "Only while the clock bar already shows today's date.", s.monthCompactHeader) { v ->
            Prefs.update { it.copy(monthCompactHeader = v) }
        }
        SwitchRow("List of upcoming days under the grid", "Holidays and Rosh Chodesh. The parsha is left out when the clock bar shows it.", s.monthShowList) { v ->
            Prefs.update { it.copy(monthShowList = v) }
        }
        if (s.monthShowList) {
            SwitchRow("Include candle lighting & havdalah in that list", null, s.monthListCandles) { v ->
                Prefs.update { it.copy(monthListCandles = v) }
            }
        }
        Hint("Dots: purple holiday \u00B7 blue Rosh Chodesh \u00B7 green tablet-calendar event \u00B7 red your CamDeck event.")
    }

    SectionHeader("Your events", "Added here or in the big calendar. Saved in CamDeck, with a backup copy in the tablet's calendar.")
    SettingsCard {
        SwitchRow("Show events in red next to the time", "Each event has its own on/off and how many days early to start.", s.eventsInClock) { v ->
            Prefs.update { it.copy(eventsInClock = v) }
        }
        ThinDivider()
        val sorted = s.customEvents.sortedWith(compareBy({ it.date }, { it.start }))
        if (sorted.isEmpty()) Hint("No events yet.")
        val timeFmt = DateTimeFormatter.ofPattern(if (s.use24h) "HH:mm" else "h:mm a", Locale.US)
        val dateFmt = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.getDefault())
        sorted.forEach { ev ->
            Row(
                Modifier.fillMaxWidth().clickable { editing = ev to ev.date }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(ev.title, color = Color(EventStore.RED), fontSize = 16.sp, style = bidiStyle())
                    val time = ev.start?.let { st -> " \u00B7 " + st.format(timeFmt) } ?: " \u00B7 all day"
                    val rep = if (ev.repeat != Repeat.NONE) " \u00B7 " + ev.repeat.label.lowercase() else ""
                    val backed = if (ev.phoneEventId > 0) " \u00B7 backed up" else " \u00B7 not backed up"
                    val photo = if (ev.imagePath.isNotBlank()) " \u00B7 \uD83D\uDDBC\uFE0F" else ""
                    Text(ev.date.format(dateFmt) + time + rep + backed + photo, color = Palette.TextDim, fontSize = 12.sp)
                }
                Text("Edit", color = Palette.Accent, fontSize = 14.sp)
            }
        }
        Button(onClick = { editing = null to LocalDate.now() }, modifier = Modifier.padding(vertical = 6.dp)) {
            Icon(Icons.Filled.Add, null)
            Spacer(Modifier.width(8.dp))
            Text("Add event")
        }
        if (!AiKeys.hasAny(s)) Hint("To fill in an event from a photo of an invitation, add an AI key in Settings \u2192 AI & API keys.")
    }

    InviteScannerOptions(s)

    SectionHeader("Tablet calendar", "Shows the tablet's own calendars (Samsung, Google\u2026) and stores the backup copies.")
    SettingsCard {
        CheckRow(
            "Calendar access",
            when {
                canWrite -> "Allowed: CamDeck reads your calendars and backs up its events."
                canRead -> "Read-only: your calendars show, but CamDeck events aren't backed up yet."
                else -> "Off: only CamDeck's own events show."
            },
            canWrite, if (canWrite) null else "Allow"
        ) {
            calPermission.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
        }
        if (canWrite) {
            ThinDivider()
            val options = listOf(-1L to "CamDeck (only on this tablet)") +
                writable.filter { it.name != "CamDeck" }.map { it.id to "${it.name} \u00B7 ${it.account}" }
            ChoiceRow("Back up CamDeck events to", options, if (writable.any { it.id == s.eventsCalendarId }) s.eventsCalendarId else -1L) { v ->
                if (v != s.eventsCalendarId) {
                    Prefs.update { it.copy(eventsCalendarId = v) }
                    EventStore.backupAll(activity, force = true)
                }
            }
            Hint("Pick a Google calendar to also have the backup saved online. Changing this makes new copies; remove old ones from the other calendar yourself if you don't want them. Invitation photos are never copied there.")
            if (backup.isNotBlank()) Hint(backup)
        }
        if (canRead && calendars.isNotEmpty()) {
            ThinDivider()
            Text("Show these calendars (none ticked = all)", color = Palette.TextDim, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            calendars.forEach { cal ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = cal.id in s.calendarIds, onCheckedChange = { on ->
                        Prefs.update { st -> st.copy(calendarIds = if (on) st.calendarIds + cal.id else st.calendarIds - cal.id) }
                    })
                    Text("${cal.name}  ", color = Palette.Text, fontSize = 15.sp)
                    Text(cal.account, color = Palette.TextDim, fontSize = 12.sp)
                }
            }
        }
    }
    CalendarSyncSettings(activity)
    editing?.let { (ev, day) -> EventEditorDialog(ev, day, { editing = null }) }
}

// ---------------------------------------------------------------- Widgets

@Composable
private fun WidgetsSection(activity: MainActivity, s: AppSettings) {
    var picking by remember { mutableStateOf(false) }
    SectionHeader("Widgets", "Any Android home-screen widget (Samsung Calendar, Google weather, world clocks\u2026) can sit beside, above or below the camera.")
    SettingsCard {
        SwitchRow(
            "Allow tapping widgets",
            "Off (locked): widgets are display-only, so a tap can't open another app and leave the display. Turn on briefly if a widget needs a tap to set up.",
            s.widgetsInteractive
        ) { v -> Prefs.update { it.copy(widgetsInteractive = v) } }
    }
    s.widgets.forEach { slot ->
        val info = remember(slot.id) { activity.widgetHost.manager.getAppWidgetInfo(slot.id) }
        SettingsCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(info?.loadLabel(activity.packageManager) ?: "Widget #${slot.id}", color = Palette.Text, fontSize = 16.sp)
                    Text(info?.provider?.packageName ?: "Provider missing (app uninstalled?)", color = Palette.TextDim, fontSize = 12.sp)
                }
                IconButton(onClick = { activity.widgetHost.remove(slot.id) }) { Icon(Icons.Filled.Delete, "Remove", tint = Palette.Bad) }
            }
            ChoiceRow("Position", placementOptions, slot.placement) { v ->
                Prefs.update { st -> st.copy(widgets = st.widgets.map { if (it.id == slot.id) it.copy(placement = v) else it }) }
            }
            if (slot.placement == Placement.SIDE) {
                SliderRow("Height in side panel", slot.heightDp, 80..500, 10, { "$it dp" }) { v ->
                    Prefs.update { st -> st.copy(widgets = st.widgets.map { if (it.id == slot.id) it.copy(heightDp = v) else it }) }
                }
            }
        }
    }
    Button(onClick = { picking = true }) {
        Icon(Icons.Filled.Add, null)
        Spacer(Modifier.width(8.dp))
        Text("Add widget")
    }
    if (picking) {
        val providers = remember { activity.widgetHost.providers() }
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text("Choose a widget") },
            text = {
                Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                    if (providers.isEmpty()) Hint("No widgets found on this tablet.")
                    providers.forEach { p ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    picking = false
                                    activity.widgetHost.add(p.info)
                                }
                                .padding(vertical = 10.dp)
                        ) {
                            Text(p.label, color = Palette.Text, fontSize = 16.sp)
                            Text(p.appName, color = Palette.TextDim, fontSize = 12.sp)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picking = false }) { Text("Close") } }
        )
    }
}

// ---------------------------------------------------------------- Always on (kiosk)

@Composable
private fun KioskSection(activity: MainActivity, s: AppSettings) {
    val tick by AppState.resumeTick.collectAsState()
    var refresh by remember { mutableStateOf(0) }
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val isHome = remember(tick, refresh) { KioskHelper.isDefaultHome(activity) }
    val overlay = remember(tick, refresh) { KioskHelper.canDrawOverlays(activity) }
    val battery = remember(tick, refresh) { KioskHelper.ignoresBatteryOptimizations(activity) }
    val hibernation = remember(tick, refresh) { KioskHelper.exemptFromHibernation(activity) }
    val notifs = remember(tick, refresh) { KioskHelper.notificationsAllowed(activity) }
    val owner = remember(tick, refresh) { KioskHelper.isDeviceOwner(activity) }
    val bucket = remember(tick, refresh) { KioskHelper.standbyBucket(activity) }
    var showRemoveOwner by remember { mutableStateOf(false) }
    var pinDraft by remember { mutableStateOf("") }

    SectionHeader("Always on", "Keeps CamDeck on screen and on the main view.")
    SettingsCard {
        SliderRow(
            "Go back to the main screen after no touch for", s.homeReturnSec, 0..600, 15,
            { if (it == 0) "Never" else if (it < 60) "$it s" else if (it % 60 == 0) "${it / 60} min" else "${it / 60} min ${it % 60} s" }
        ) { v -> Prefs.update { it.copy(homeReturnSec = v) } }
        Hint("Inside CamDeck: closes Settings, the big weather/calendar/music views and the event editor, and goes back from one enlarged camera to all of them. Settings always get at least 2 minutes. Paused while the camera or photo picker is open for a scan.")
        ThinDivider()
        SwitchRow("Start on boot", "Open CamDeck automatically after the tablet restarts.", s.startOnBoot) { v -> Prefs.update { it.copy(startOnBoot = v) } }
        SwitchRow("Bring CamDeck back if another app stays open", "Outside CamDeck: if the home screen or another app is left open, CamDeck comes back to the front.", s.autoReturn) { v ->
            Prefs.update { it.copy(autoReturn = v) }
        }
        if (s.autoReturn) {
            SliderRow("Come back after", s.autoReturnSeconds, 10..300, 10, { "$it s" }) { v -> Prefs.update { it.copy(autoReturnSeconds = v) } }
        }
    }

    SectionHeader("Stay in front", "Each green dot removes one way One UI can close or bury the display.")
    SettingsCard {
        CheckRow(
            "Use CamDeck as the Home app",
            "Strongest option. After every reboot Android opens CamDeck itself, and Home always returns here.",
            isHome, if (isHome) "Change" else "Set"
        ) { KioskHelper.openExternal(activity, KioskHelper.homeSettingsIntent()) }
        ThinDivider()
        CheckRow(
            "Display over other apps",
            "Lets CamDeck reopen itself after a reboot, crash, or when another app covers it.",
            overlay, if (overlay) null else "Allow"
        ) { KioskHelper.openExternal(activity, KioskHelper.overlayIntent(activity)) }
        ThinDivider()
        CheckRow(
            "Battery: Unrestricted",
            "Stops Android's battery optimizer from pausing the stream and keep-alive service.",
            battery, if (battery) null else "Allow"
        ) { KioskHelper.openExternal(activity, KioskHelper.batteryIntent(activity)) }
        ThinDivider()
        if (KioskHelper.isSamsung()) {
            CheckRow(
                "Samsung: Never sleeping apps",
                "One UI keeps its own sleep lists. Add CamDeck under Battery \u2192 Background usage limits \u2192 Never sleeping apps. This can't be checked automatically.",
                null, "Open"
            ) {
                KioskHelper.openExternal(activity, KioskHelper.samsungNeverSleepIntent(), Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
            ThinDivider()
        }
        if (hibernation != null) {
            CheckRow(
                "Don't pause app if unused",
                "Turn off \"Pause app activity if unused\" so permissions are never revoked.",
                hibernation, if (hibernation) null else "Open"
            ) { KioskHelper.openExternal(activity, KioskHelper.hibernationIntent(activity)) }
            ThinDivider()
        }
        CheckRow(
            "Notification permission",
            "Shows the small \"CamDeck is running\" notice that keeps the service in the foreground.",
            notifs, if (notifs) null else "Allow"
        ) {
            if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        ThinDivider()
        Hint("Android's current opinion of this app: $bucket. \"Active\" means the system treats it as in use.")
    }

    SectionHeader("Pin & lock")
    SettingsCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = {
                try { activity.startLockTask() } catch (e: Exception) {
                    Toast.makeText(activity, "Turn on Settings \u2192 Security \u2192 Pin app first", Toast.LENGTH_LONG).show()
                }
            }) { Text("Pin display now") }
            OutlinedButton(onClick = {
                AppState.suppressAutoReturn(10 * 60_000L)
                try { activity.stopLockTask() } catch (_: Exception) {}
                val other = KioskHelper.otherLauncherIntent(activity)
                if (other != null) KioskHelper.openExternal(activity, other) else activity.moveTaskToBack(true)
            }) { Text("Use other apps for 10 min") }
        }
        Hint("Samsung's own \"Pin app\" is lost on reboot. Device-owner mode below re-pins automatically every time.")
        ThinDivider()
        Text(if (s.pin.isBlank()) "Settings PIN: not set (anyone can open Settings)" else "Settings PIN: set", color = Palette.Text, fontSize = 15.sp, modifier = Modifier.padding(top = 8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                pinDraft, { v -> pinDraft = v.filter { it.isDigit() }.take(8) },
                label = { Text("New PIN (4\u20138 digits)") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(10.dp))
            Button(onClick = { Prefs.update { it.copy(pin = pinDraft) }; pinDraft = ""; Toast.makeText(activity, "PIN saved", Toast.LENGTH_SHORT).show() }, enabled = pinDraft.length >= 4) { Text("Save") }
            if (s.pin.isNotBlank()) {
                Spacer(Modifier.width(6.dp))
                TextButton(onClick = { Prefs.update { it.copy(pin = "") } }) { Text("Remove") }
            }
        }
        Hint("Forgot it? From a computer: adb shell am broadcast -a app.camdeck.RESET_PIN -n app.camdeck/.kiosk.AdminCommandReceiver")
    }

    SectionHeader("Device-owner kiosk (advanced)")
    SettingsCard {
        CheckRow(
            "Device owner",
            if (owner) "Active. CamDeck re-pins itself after every boot, stays the Home app, keeps the screen on while charging, and installs updates without a prompt."
            else "Optional. Gives true kiosk mode that survives reboots without any prompts. Set up once with adb.",
            owner, null
        ) {}
        SwitchRow("Re-pin automatically (device owner only)", null, s.autoLockTask) { v -> Prefs.update { it.copy(autoLockTask = v) } }
        if (!owner) {
            Hint("1) Remove all accounts (Samsung and Google) from the tablet: Settings \u2192 Accounts and backup \u2192 Manage accounts.\n2) Enable USB debugging and run:\n   adb shell dpm set-device-owner app.camdeck/.kiosk.AdminReceiver\n3) Add the accounts back afterwards if you want.")
        } else {
            OutlinedButton(onClick = { showRemoveOwner = true }) { Text("Remove device owner") }
        }
    }
    if (showRemoveOwner) {
        AlertDialog(
            onDismissRequest = { showRemoveOwner = false },
            title = { Text("Remove device owner?") },
            text = { Text("Unpins the display and turns CamDeck back into a normal app. You can set it up again later with adb.") },
            confirmButton = {
                Button(onClick = {
                    try { activity.stopLockTask() } catch (_: Exception) {}
                    KioskHelper.removeDeviceOwner(activity)
                    showRemoveOwner = false
                    refresh++
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { showRemoveOwner = false }) { Text("Cancel") } }
        )
    }
}

// ---------------------------------------------------------------- Updates

@Composable
private fun UpdatesSection(activity: MainActivity, s: AppSettings) {
    val state by UpdateManager.state.collectAsState()
    val tick by AppState.resumeTick.collectAsState()
    val canInstall = remember(tick) { UpdateManager.canInstall(activity) }
    var repoDraft by remember(s.updateRepo) { mutableStateOf(s.updateRepo) }
    var tokenDraft by remember { mutableStateOf("") }

    SectionHeader("Updates", "Installs new builds straight from your GitHub releases.")
    SettingsCard {
        Text("Installed: ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})", color = Palette.Text, fontSize = 16.sp)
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
        Text(
            statusText,
            color = if (st is UpdateManager.State.Error) Palette.Bad else Palette.TextDim,
            fontSize = 14.sp, modifier = Modifier.padding(vertical = 6.dp)
        )
        if (st is UpdateManager.State.Downloading) {
            LinearProgressIndicator(progress = { st.progress }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = { UpdateManager.startCheck(Prefs.current) }) { Text("Check now") }
            if (st is UpdateManager.State.Available) {
                Button(onClick = {
                    if (!UpdateManager.canInstall(activity)) {
                        KioskHelper.openExternal(activity, UpdateManager.permissionIntent(activity))
                    } else {
                        UpdateManager.startInstall(activity, Prefs.current, st.release)
                    }
                }) { Text("Download & install ${st.release.tag}") }
            }
        }
    }
    SettingsCard {
        CheckRow(
            "Allow CamDeck to install updates",
            "Android's \"Install unknown apps\" permission for CamDeck.",
            canInstall, if (canInstall) null else "Allow"
        ) { KioskHelper.openExternal(activity, UpdateManager.permissionIntent(activity)) }
        ThinDivider()
        SwitchRow(
            "Install updates automatically",
            "Checks every 6 hours. Without device-owner mode, Android still shows an Update prompt you need to tap.",
            s.autoUpdate
        ) { v -> Prefs.update { it.copy(autoUpdate = v) } }
    }
    SettingsCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                repoDraft, { repoDraft = it.trim() },
                label = { Text("GitHub repository (owner/name)") }, singleLine = true, modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(10.dp))
            Button(onClick = { Prefs.update { it.copy(updateRepo = repoDraft) } }, enabled = repoDraft != s.updateRepo && repoDraft.contains('/')) { Text("Save") }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            if (s.updateToken.isBlank()) "Access token: none (only works for a public repository)" else "Access token: saved",
            color = Palette.Text, fontSize = 15.sp
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                tokenDraft, { tokenDraft = it.trim() },
                label = { Text("Access token for a private repository") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(10.dp))
            Button(onClick = { Prefs.update { it.copy(updateToken = tokenDraft) }; tokenDraft = "" }, enabled = tokenDraft.isNotBlank()) { Text("Save") }
            if (s.updateToken.isNotBlank()) {
                Spacer(Modifier.width(6.dp))
                TextButton(onClick = { Prefs.update { it.copy(updateToken = "") } }) { Text("Remove") }
            }
        }
        Hint("For a private repository, create a fine-grained token on GitHub (Settings \u2192 Developer settings \u2192 Fine-grained tokens) with access to only this repository and \"Contents: Read-only\". The token stays on this tablet and is left out of settings exports.")
    }
}

// ---------------------------------------------------------------- Diagnostics

@Composable
private fun DiagnosticsSection(activity: MainActivity) {
    val lines by EventLog.flow.collectAsState()
    SectionHeader("Diagnostics", "Boots, reconnects, stalls, updates and crashes, newest first. Stream tokens are shortened; API keys are never logged.")
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(onClick = {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, EventLog.asText())
            KioskHelper.openExternal(activity, Intent.createChooser(send, "Share CamDeck log"))
        }) { Text("Share log") }
        OutlinedButton(onClick = { EventLog.clear() }) { Text("Clear") }
    }
    SettingsCard {
        Text(
            if (lines.isEmpty()) "Log is empty." else lines.takeLast(300).asReversed().joinToString("\n"),
            color = Palette.TextDim, fontSize = 12.sp, fontFamily = FontFamily.Monospace, lineHeight = 16.sp
        )
    }
}

// ---------------------------------------------------------------- Backup

@Composable
private fun BackupSection(activity: MainActivity, s: AppSettings) {
    var importText by remember { mutableStateOf("") }
    SectionHeader("Backup", "Save your cameras, layout and added events so a reinstall or a second tablet takes seconds.")
    AutoBackupSettings(activity)
    SectionHeader("Copy and paste", "Send the settings as text, or paste them back in.")
    SettingsCard {
        Hint("The export includes your stream URLs, camera logins and added events, but not the GitHub token or any API key. Invitation photos stay on this tablet and aren't included. Music and Shabbos-lock settings aren't included either. Keep it private.")
        OutlinedButton(onClick = {
            val json = s.copy(widgets = emptyList(), updateToken = "", googleWeatherKey = "", visionKey = "").toJson().toString(2)
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, json)
            KioskHelper.openExternal(activity, Intent.createChooser(send, "Export CamDeck settings"))
        }) { Text("Export settings") }
        SpacerV(10)
        OutlinedTextField(
            importText, { importText = it; AppState.touch() }, label = { Text("Paste exported settings here") },
            modifier = Modifier.fillMaxWidth().height(140.dp)
        )
        SpacerV(6)
        Button(onClick = {
            try {
                val parsed = AppSettings.fromJson(JSONObject(importText))
                Prefs.update { cur ->
                    parsed.copy(
                        widgets = cur.widgets, updateToken = cur.updateToken,
                        googleWeatherKey = cur.googleWeatherKey, visionKey = cur.visionKey
                    )
                }
                importText = ""
                Toast.makeText(activity, "Settings imported", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(activity, "That doesn't look like a CamDeck export", Toast.LENGTH_LONG).show()
            }
        }, enabled = importText.isNotBlank()) { Text("Import") }
    }
}

// ---------------------------------------------------------------- About

@Composable
private fun AboutSection() {
    SectionHeader("About CamDeck", "Version ${BuildConfig.VERSION_NAME}")
    SettingsCard {
        Hint("Video and music: libVLC (VideoLAN, LGPL-2.1) and Media3 ExoPlayer (Google, Apache-2.0), used as published libraries.")
        Hint("Weather: US National Weather Service, Google Weather API, or Open-Meteo.com (CC BY 4.0). Jewish calendar and zmanim: Hebcal.com (CC BY 4.0), Chabad.org zmanim, and Android ICU for Hebrew dates.")
        Hint("No ads, no analytics. Network traffic: your camera streams, the weather source you chose, Hebcal, Chabad.org (zmanim), GitHub when checking for updates, and the AI service only when you scan an invitation or ask for a fact or vort. Music plays from the tablet or your own network shares, and photos come only from your own Immich server.")
    }
    Box(Modifier.fillMaxWidth())
}
