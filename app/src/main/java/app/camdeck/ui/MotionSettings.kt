package app.camdeck.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.camdeck.AppState
import app.camdeck.data.AppSettings
import app.camdeck.data.CameraConfig
import app.camdeck.motion.DetectionLabeler
import app.camdeck.motion.LocalMotion
import app.camdeck.motion.LocalMotionPrefs
import app.camdeck.motion.MOTION_MAX_ZONES
import app.camdeck.motion.MotionAiConfig
import app.camdeck.motion.MotionAiPrefs
import app.camdeck.motion.MotionCamera
import app.camdeck.motion.MotionLine
import app.camdeck.motion.MotionZone
import app.camdeck.protect.ProtectPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

private enum class Draw { NONE, ZONE, LINE, LOOK }

private val ZONE_COLOR = Color(0xFF4DD0E1)
private val LINE_COLOR = Color(0xFFFFB74D)
private val LOOK_COLOR = Color(0xFF81C784)

/**
 * Settings \u2192 Cameras \u2192 Movement detection on this tablet: for cameras that aren't UniFi Protect. Off for every
 * camera until switched on here. Zones and a trip line are drawn on a picture of the camera: "Get a picture now" opens the camera
 * for a few seconds and takes one ([MotionPictureGrab]); the detector also saves one by itself, once a minute, while the camera is
 * on the home screen. While "Tell what moved" is on, a **look area** (green) can be drawn too: the only part of the picture ML Kit is
 * shown (app.camdeck.motion.LookArea). Below the cameras, "What moved" holds the ML Kit switches ([MotionAiCard]): name what moved, zoom,
 * ignore plants and shadows, show animals (off by default) with how sure it must be, and show vehicles (on by default).
 * What the detection strip does with what is found (the side, how long it is kept, how many show, the close time, UniFi against this tablet) is on the
 * Detections page ([DetectionsSettings]), the same for both sources: it used to be repeated here only while UniFi was off.
 *
 * Dec 16: each zone and each look box can be removed on its own. Under the picture every one is a row ("Zone 1", "Look box 2"); tapping a row draws that
 * one thicker on the picture so you can tell which is which, and Remove takes away just that one. Clear zones and Clear the look area are still there.
 */
@Composable
fun MotionDetectionSettings(s: AppSettings) {
    val context = LocalContext.current
    remember { LocalMotionPrefs.init(context); ProtectPrefs.init(context); true }
    val all by LocalMotionPrefs.config.collectAsState()
    val status by LocalMotion.status.collectAsState()
    SectionHeader(
        "Movement detection on this tablet",
        "Optional. For cameras that aren't UniFi Protect: CamDeck watches the live picture for movement in zones you draw, or something crossing a line, and shows it in the detection strip."
    )
    if (s.cameras.isEmpty()) {
        SettingsCard { Hint("Add a camera first.") }
        return
    }
    s.cameras.forEach { cam ->
        key(cam.id) { MotionCameraCard(cam, s, all[cam.id] ?: MotionCamera(), status[cam.id].orEmpty()) }
    }
    if (all.values.any { it.enabled }) MotionAiCard()
    Hint("The detection strip itself (which side it is on, how many detections show, how long they are kept, the one-visit option, and what to do when UniFi and this tablet both see the same moment) is set once for both sources under Settings \u2192 Cameras \u2192 Detections.")
}

/**
 * The ML Kit switches for movement the tablet finds itself: name what moved, zoom the small picture onto the movement, ignore movement that is only
 * plants, shadows or objects, show animals and show vehicles. All off by default except Show vehicles (a movement that turns out to be an animal is
 * left out unless "Show animals" is on; a vehicle is shown unless "Show vehicles" is turned off). How sure ML Kit must be to call something an
 * animal is the slider under it. What ML Kit is shown is each camera's look area, drawn on the camera's card. See docs/motion.md,
 * docs/animals-control.md and docs/look-area.md.
 */
@Composable
private fun MotionAiCard() {
    remember { MotionAiPrefs.load(); true }
    val ai by MotionAiPrefs.config.collectAsState()
    val line by DetectionLabeler.line.collectAsState()
    SectionHeader(
        "What moved",
        "Optional. Uses Google ML Kit on this tablet to look at the picture of each movement the tablet finds. Nothing leaves the tablet. Not for UniFi detections."
    )
    SettingsCard {
        SwitchRow("Tell what moved", "Names the moving part: Person, Animal or Vehicle, instead of Motion.", ai.tag) { v ->
            MotionAiPrefs.update { it.copy(tag = v) }
            if (v) DetectionLabeler.reset()
        }
        SwitchRow("Zoom the small picture onto the movement", "The small picture in the strip shows where it moved, with room around it. The big picture is always the whole frame.", ai.crop) { v ->
            MotionAiPrefs.update { it.copy(crop = v) }
        }
        if (ai.tag) {
            Hint(
                "ML Kit only sees each camera's look area (green, drawn on the camera's card above), or its zones when there is no look area. " +
                    "Leave the road and the sidewalk out of it so passing cars and people outside your area aren't what it looks at."
            )
            SwitchRow(
                "Show vehicles",
                "On: a movement that turns out to be a car, truck or bike is shown as Vehicle. Off: it is not shown at all. A movement with a person in it is always kept.",
                ai.vehicles
            ) { v -> MotionAiPrefs.update { it.copy(vehicles = v) } }
            SwitchRow(
                "Show animals",
                "Off: a movement that turns out to be an animal is not shown at all. On: it is shown as Animal.",
                ai.animals
            ) { v -> MotionAiPrefs.update { it.copy(animals = v) } }
            SliderRow(
                "Call it an animal only when at least", ai.animalPercent,
                MotionAiConfig.MIN_ANIMAL_PERCENT..MotionAiConfig.MAX_ANIMAL_PERCENT, 5, { "$it% sure" }
            ) { v -> MotionAiPrefs.update { it.copy(animalPercent = v) } }
            Hint(
                "ML Kit gives each guess a percentage. A guess that something is an animal under this number is not counted, so a shadow or a night picture is less often " +
                    "called an animal; what else is in the picture decides, and with nothing else the movement stays plain Motion. With Show animals off, movements called an " +
                    "animal are not shown, so a lower number leaves out more of them and a higher number fewer. The Last look line below shows what it saw and how sure it was."
            )
            SwitchRow("Ignore movement that is only plants, shadows or objects", "Only when the tablet recognised things in the moving part and none was a person, animal or vehicle.", ai.onlyKeep) { v ->
                MotionAiPrefs.update { it.copy(onlyKeep = v) }
            }
            if (line.isNotBlank()) Hint(line)
        }
        Hint(
            "Each look loads the model, looks once at one small picture and unloads it, at most one at a time, so the cameras are not affected. " +
                "If a look fails, takes too long, or the movement is outside the look area, the detection is kept as plain Motion. While Show animals or " +
                "Show vehicles is off, or plants and shadows are ignored, a detection waits for its look (a second or two) before it appears. Google gives no " +
                "speed figures for this, so the time of the latest look is shown above and the first few are written to Diagnostics. The word lists that decide " +
                "Person, Animal or Vehicle are guesses, so check what it says about your cameras before using the plants and shadows switch; infrared night " +
                "pictures may be labeled poorly. Not tried on a tablet yet."
        )
    }
}

@Composable
private fun MotionCameraCard(cam: CameraConfig, s: AppSettings, cfg: MotionCamera, status: String) {
    SettingsCard {
        Text(cam.name, color = Palette.Text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        SwitchRow("Detect movement", "Off: nothing is analysed for this camera.", cfg.enabled) { v ->
            LocalMotionPrefs.update(cam.id) { it.copy(enabled = v) }
        }
        if (cfg.enabled) {
            if (status.isNotBlank()) Hint(status)
            ThinDivider()
            ChoiceRow("Sensitivity", listOf(1 to "1 Low", 2 to "2", 3 to "3 Normal", 4 to "4", 5 to "5 High"), cfg.sensitivity) { v ->
                LocalMotionPrefs.update(cam.id) { it.copy(sensitivity = v) }
            }
            SliderRow("Check the picture every", cfg.everyMs, 250..2000, 250, { String.format(Locale.US, "%.2f s", it / 1000f) }) { v ->
                LocalMotionPrefs.update(cam.id) { it.copy(everyMs = v) }
            }
            SliderRow("Quiet time after a detection", cfg.cooldownSec, 5..300, 5, { if (it >= 60 && it % 60 == 0) "${it / 60} min" else "$it s" }) { v ->
                LocalMotionPrefs.update(cam.id) { it.copy(cooldownSec = v) }
            }
            Hint("Checks are light: a small copy of the picture already on screen, a few times a second, and they slow down by themselves if the tablet is busy.")
            ThinDivider()
            MotionAreaEditor(cam, cfg, s)
        }
    }
}

private fun frac(o: Offset, box: IntSize): Offset =
    if (box.width <= 0 || box.height <= 0) Offset.Zero
    else Offset((o.x / box.width).coerceIn(0f, 1f), (o.y / box.height).coerceIn(0f, 1f))

/**
 * One row for each zone (or look box) under the picture: a dot in its color, its number and a Remove button of its own. Tapping the row asks for that
 * one to be drawn thicker on the picture ([picked]), since the picture has no numbers on it.
 */
@Composable
private fun ZoneList(label: String, count: Int, color: Color, picked: Int?, onPick: (Int) -> Unit, onRemove: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        for (i in 0 until count) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                    .background(if (picked == i) color.copy(alpha = 0.18f) else Color.Transparent)
                    .clickable(onClickLabel = "Show ${label.lowercase()} ${i + 1} on the picture", role = Role.Button) { onPick(i) }
                    .padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(color))
                Spacer(Modifier.width(10.dp))
                Text("$label ${i + 1}", color = Palette.Text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = { onRemove(i) }, modifier = Modifier.semantics { contentDescription = "Remove $label ${i + 1}" }) { Text("Remove") }
            }
        }
    }
}

@Composable
private fun MotionAreaEditor(cam: CameraConfig, cfg: MotionCamera, s: AppSettings) {
    val context = LocalContext.current
    remember { MotionAiPrefs.load(); true }
    val ai by MotionAiPrefs.config.collectAsState()
    // The look area only matters while ML Kit names what moved, so it is drawn and edited only then (a saved one is kept either way).
    val lookOn = ai.tag
    var tick by remember { mutableIntStateOf(0) }
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }
    var grabbing by remember(cam.id) { mutableStateOf(false) }
    var grabMsg by remember(cam.id) { mutableStateOf("") }
    val activeGrab by PictureGrab.active.collectAsState()
    // The editor's picture is a file: "Get a picture now" saves one, and the detector saves a fresh one once a minute while the camera is
    // on the home screen. Until there is one, the file is looked for every few seconds (one cheap file check), so a picture saved by the
    // detector appears here by itself. With a picture, it is read once, and again each time a new one has been taken.
    LaunchedEffect(cam.id, tick) {
        while (true) {
            val p = withContext(Dispatchers.IO) {
                try {
                    BitmapFactory.decodeFile(LocalMotion.previewFile(context, cam.id).path)?.asImageBitmap()
                } catch (_: Throwable) {
                    null
                }
            }
            if (p != null) {
                picture = p
                break
            }
            delay(3_000)
        }
    }
    var mode by remember { mutableStateOf(Draw.NONE) }
    var drag by remember { mutableStateOf<Pair<Offset, Offset>?>(null) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    // The zone and the look box picked in their lists, drawn thicker on the picture. Only while the number is still a real one.
    var pickedZone by remember(cam.id) { mutableStateOf<Int?>(null) }
    var pickedLook by remember(cam.id) { mutableStateOf<Int?>(null) }
    val hz = pickedZone?.takeIf { it in cfg.zones.indices }
    val hl = pickedLook?.takeIf { it in cfg.lookZones.indices }

    Text("Where to watch", color = Palette.Text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
    Hint("With no zone and no line, the whole picture is watched. Zones (up to $MOTION_MAX_ZONES): movement inside any of them counts. Line: something crossing it counts, and the arrows show which way.")
    val pic = picture
    if (grabbing) {
        MotionPictureGrab(cam, s, Modifier.padding(top = 4.dp).fillMaxWidth().aspectRatio(16f / 9f)) { ok, text ->
            grabbing = false
            grabMsg = text
            if (ok) tick++
        }
    } else if (pic == null) {
        Hint("Add a zone and Add a line draw on a picture of this camera. Press Get a picture now: CamDeck opens the camera for a few seconds, takes one and closes it again. (While detection runs on the home screen it also saves one by itself, once a minute.)")
    } else {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(pic.width.toFloat() / pic.height.toFloat())
                .clip(RoundedCornerShape(12.dp))
                .onSizeChanged { box = it }
        ) {
            Image(pic, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            val input = if (mode == Draw.NONE) Modifier else Modifier.pointerInput(mode, box) {
                var start = Offset.Zero
                detectDragGestures(
                    onDragStart = { o ->
                        start = o
                        drag = frac(o, box) to frac(o, box)
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        drag = frac(start, box) to frac(change.position, box)
                    },
                    onDragEnd = {
                        val d = drag
                        if (d != null) {
                            val (a, b) = d
                            if (mode == Draw.ZONE || mode == Draw.LOOK) {
                                val x1 = min(a.x, b.x)
                                val y1 = min(a.y, b.y)
                                val x2 = max(a.x, b.x)
                                val y2 = max(a.y, b.y)
                                if (x2 - x1 >= 0.04f && y2 - y1 >= 0.04f) {
                                    val z = MotionZone(x1, y1, x2, y2)
                                    if (mode == Draw.ZONE) {
                                        LocalMotionPrefs.update(cam.id) { it.copy(zones = (it.zones + z).take(MOTION_MAX_ZONES)) }
                                    } else {
                                        LocalMotionPrefs.update(cam.id) { it.copy(lookZones = (it.lookZones + z).take(MOTION_MAX_ZONES)) }
                                    }
                                }
                            } else if (mode == Draw.LINE) {
                                if (hypot((b.x - a.x) * pic.width, (b.y - a.y) * pic.height) >= 0.05f * pic.width) {
                                    LocalMotionPrefs.update(cam.id) {
                                        it.copy(line = MotionLine(a.x, a.y, b.x, b.y, it.line?.direction ?: 0))
                                    }
                                }
                            }
                        }
                        drag = null
                        mode = Draw.NONE
                    },
                    onDragCancel = { drag = null }
                )
            }
            Canvas(Modifier.fillMaxSize().then(input)) {
                if (lookOn) cfg.lookZones.forEachIndexed { i, z -> drawZone(z.x1, z.y1, z.x2, z.y2, LOOK_COLOR, strong = hl == i) }
                cfg.zones.forEachIndexed { i, z -> drawZone(z.x1, z.y1, z.x2, z.y2, ZONE_COLOR, strong = hz == i) }
                cfg.line?.let { drawTrip(it) }
                val d = drag
                if (d != null) {
                    val (a, b) = d
                    if (mode == Draw.ZONE) drawZone(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))
                    if (mode == Draw.LOOK) drawZone(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y), LOOK_COLOR)
                    if (mode == Draw.LINE) drawTrip(MotionLine(a.x, a.y, b.x, b.y, 0))
                }
            }
        }
    }
    if (mode != Draw.NONE) {
        Hint(
            when (mode) {
                Draw.ZONE -> "Drag on the picture to draw the zone."
                Draw.LOOK -> "Drag on the picture to draw a part ML Kit may look at: the door, the steps, the walkway. Leave the road out."
                else -> "Drag on the picture from one end of the line to the other."
            }
        )
    }
    // Only one camera is opened at a time, from any card in Settings.
    val startGrab: () -> Unit = {
        grabMsg = ""
        grabbing = true
        AppState.touch()
    }
    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (grabbing) {
            OutlinedButton(onClick = { grabbing = false; grabMsg = "Cancelled." }) { Text("Cancel") }
        } else if (pic == null) {
            Button(onClick = startGrab, enabled = activeGrab.isEmpty() && mode == Draw.NONE) { Text("Get a picture now") }
        } else {
            OutlinedButton(onClick = startGrab, enabled = activeGrab.isEmpty() && mode == Draw.NONE) { Text("Get a fresh picture") }
        }
    }
    if (grabMsg.isNotBlank()) Hint(grabMsg)
    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (mode == Draw.NONE) {
            OutlinedButton(onClick = { mode = Draw.ZONE }, enabled = pic != null && !grabbing && cfg.zones.size < MOTION_MAX_ZONES) { Text("Add a zone") }
            OutlinedButton(onClick = { mode = Draw.LINE }, enabled = pic != null && !grabbing) { Text(if (cfg.line == null) "Add a line" else "Redraw the line") }
        } else {
            OutlinedButton(onClick = { mode = Draw.NONE; drag = null }) { Text("Cancel") }
        }
    }
    if (lookOn && mode == Draw.NONE) {
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { mode = Draw.LOOK }, enabled = pic != null && !grabbing && cfg.lookZones.size < MOTION_MAX_ZONES) {
                Text("Add to the look area")
            }
        }
    }
    // Each zone and each look box on its own: tap a row to see which one it is, Remove takes away only that one.
    if (mode == Draw.NONE && cfg.zones.isNotEmpty()) {
        ZoneList("Zone", cfg.zones.size, ZONE_COLOR, hz, { pickedZone = if (hz == it) null else it }) { i ->
            pickedZone = null
            LocalMotionPrefs.update(cam.id) { c -> c.copy(zones = c.zones.filterIndexed { j, _ -> j != i }) }
        }
    }
    if (mode == Draw.NONE && lookOn && cfg.lookZones.isNotEmpty()) {
        ZoneList("Look box", cfg.lookZones.size, LOOK_COLOR, hl, { pickedLook = if (hl == it) null else it }) { i ->
            pickedLook = null
            LocalMotionPrefs.update(cam.id) { c -> c.copy(lookZones = c.lookZones.filterIndexed { j, _ -> j != i }) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (cfg.zones.isNotEmpty()) {
            TextButton(onClick = { pickedZone = null; LocalMotionPrefs.update(cam.id) { it.copy(zones = emptyList()) } }) { Text("Clear zones") }
        }
        if (cfg.line != null) {
            TextButton(onClick = { LocalMotionPrefs.update(cam.id) { it.copy(line = null) } }) { Text("Remove the line") }
        }
        if (lookOn && cfg.lookZones.isNotEmpty()) {
            TextButton(onClick = { pickedLook = null; LocalMotionPrefs.update(cam.id) { it.copy(lookZones = emptyList()) } }) { Text("Clear the look area") }
        }
    }
    if (lookOn) {
        Hint(
            "Look area (green, up to $MOTION_MAX_ZONES boxes): the only part of the picture ML Kit is shown when it names what moved; everything else is " +
                "painted grey first. The zones still decide whether something moved. " + when {
                    cfg.lookZones.isNotEmpty() -> "Now: ML Kit sees only the green boxes."
                    cfg.zones.isNotEmpty() -> "Now: no look area is drawn, so ML Kit sees only the zones."
                    else -> "Now: no look area and no zones, so ML Kit sees the whole picture, road included."
                }
        )
    }
    val line = cfg.line
    if (line != null) {
        ChoiceRow("Line counts", listOf(0 to "Both ways", 1 to "One way", -1 to "The other way"), line.direction) { v ->
            LocalMotionPrefs.update(cam.id) { c -> c.copy(line = c.line?.copy(direction = v)) }
        }
    }
}

/** A zone as a tinted box with an outline; [strong] draws it thicker and stronger (the one picked in its list). */
private fun DrawScope.drawZone(x1: Float, y1: Float, x2: Float, y2: Float, color: Color = ZONE_COLOR, strong: Boolean = false) {
    val topLeft = Offset(x1 * size.width, y1 * size.height)
    val box = Size((x2 - x1) * size.width, (y2 - y1) * size.height)
    drawRect(color.copy(alpha = if (strong) 0.45f else 0.22f), topLeft, box)
    drawRect(color, topLeft, box, style = Stroke(width = if (strong) 8f else 3f))
}

/** The line, with an arrow for each way it counts. Direction 1 is from the "+" side to the "-" side: along (dy, -dx). */
private fun DrawScope.drawTrip(l: MotionLine) {
    val a = Offset(l.ax * size.width, l.ay * size.height)
    val b = Offset(l.bx * size.width, l.by * size.height)
    drawLine(LINE_COLOR, a, b, strokeWidth = 5f)
    val dx = b.x - a.x
    val dy = b.y - a.y
    val len = sqrt(dx * dx + dy * dy)
    if (len < 1f) return
    val mid = Offset((a.x + b.x) / 2f, (a.y + b.y) / 2f)
    val nx = dy / len
    val ny = -dx / len
    if (l.direction >= 0) drawArrow(mid, Offset(nx, ny))
    if (l.direction <= 0) drawArrow(mid, Offset(-nx, -ny))
}

private fun DrawScope.drawArrow(from: Offset, dir: Offset) {
    val tip = Offset(from.x + dir.x * 40f, from.y + dir.y * 40f)
    drawLine(LINE_COLOR, from, tip, strokeWidth = 5f)
    val px = -dir.y
    val py = dir.x
    drawLine(LINE_COLOR, tip, Offset(tip.x - dir.x * 14f + px * 9f, tip.y - dir.y * 14f + py * 9f), strokeWidth = 5f)
    drawLine(LINE_COLOR, tip, Offset(tip.x - dir.x * 14f - px * 9f, tip.y - dir.y * 14f - py * 9f), strokeWidth = 5f)
}
