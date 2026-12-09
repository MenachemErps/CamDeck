package app.camdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.camdeck.lights.Anchor
import app.camdeck.lights.LightAction
import app.camdeck.lights.LightConfig
import app.camdeck.lights.LightDevice
import app.camdeck.lights.LightStep
import app.camdeck.lights.LightStore
import app.camdeck.lights.LightSync
import app.camdeck.lights.Occasion
import app.camdeck.lights.Part
import app.camdeck.lights.SyncReport
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

/**
 * "Shabbos lighting": the plan for the Kasa switches, kept on the switches themselves.
 * Opened from the Set Shabbos lighting tile, after the PIN. Every change is pushed to the
 * switches a few seconds later and read back.
 */
@Composable
fun ShabbosLightingDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    remember { LightStore.init(context); true }
    val cfg by LightStore.config.collectAsState()
    val report by LightSync.report.collectAsState()
    val busy by LightSync.busy.collectAsState()
    ReturnWhenIdle(900) { onDismiss() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().trackTouches(), color = MaterialTheme.colorScheme.surface) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Shabbos lighting", style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
                LHint(
                    "The times are written into each Kasa switch's own schedule, so they run even if this tablet, " +
                        "the internet or TP-Link's servers are down. CamDeck works out the zmanim, keeps the next 7 days " +
                        "on the switches, and reads every rule back to check it. It writes nothing from half an hour " +
                        "before candle lighting until after Shabbos or Yom Tov. Your Kasa app schedules and Smart Actions " +
                        "are never touched."
                )
                StatusSection(cfg, report, busy)
                AccountSection(cfg)
                DevicesSection(cfg)
                PlanSection(cfg)
                PreviewSection(cfg)
                Spacer(Modifier.padding(bottom = 24.dp))
            }
        }
    }
}

// ------------------------------------------------------------------ pieces

@Composable
private fun LCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
        content()
    }
}

@Composable
private fun LHint(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
}

@Composable
private fun LChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Text(
        label,
        color = if (selected) cs.onPrimary else cs.onSurface,
        fontSize = 14.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        maxLines = 1,
        modifier = Modifier
            .padding(end = 6.dp, bottom = 4.dp)
            .clip(RoundedCornerShape(50))
            .background(if (selected) cs.primary else cs.surfaceContainerHighest)
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 7.dp)
    )
}

private fun lightAgo(at: Long): String {
    if (at <= 0L) return "never"
    val min = (System.currentTimeMillis() - at) / 60_000
    return when {
        min < 1 -> "just now"
        min < 60 -> "$min min ago"
        min < 48 * 60 -> "${min / 60} h ago"
        else -> "${min / 1440} days ago"
    }
}

// ------------------------------------------------------------------ status

@Composable
private fun StatusSection(cfg: LightConfig, report: SyncReport?, busy: Boolean) {
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf("") }
    LCard("Status") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Keep the switches up to date", color = MaterialTheme.colorScheme.onSurface, fontSize = 16.sp)
                LHint("Writes after every change here and every 3 hours. Off: CamDeck stops changing them; what it wrote stays until you remove it below.")
            }
            Switch(checked = cfg.enabled, onCheckedChange = { v ->
                LightStore.update { it.copy(enabled = v) }
                LightSync.requestSync()
            })
        }
        val r = report
        if (r != null) {
            Text(r.summary, color = if (r.ok) Palette.Good else Palette.Warn, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            LHint("Checked ${lightAgo(r.at)}")
            r.devices.values.forEach { d ->
                val name = cfg.devices.firstOrNull { it.id == d.deviceId }?.name ?: d.deviceId
                Text(
                    "\u2022 $name: ${d.message}" + if (d.max > 0) "  (${d.used} of ${d.max} schedules used)" else "",
                    color = if (d.ok) MaterialTheme.colorScheme.onSurface else Palette.Warn, fontSize = 14.sp
                )
                d.warnings.forEach { w -> Text("     \u26A0 $w", color = Palette.Warn, fontSize = 13.sp) }
            }
        } else if (LightStore.lastText().isNotBlank()) {
            Text(LightStore.lastText(), color = if (LightStore.lastOk()) Palette.Good else Palette.Warn, fontSize = 15.sp)
            LHint("Checked ${lightAgo(LightStore.lastAt())}")
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(enabled = !busy, onClick = { LightSync.launch { LightSync.runOnce() } }) {
                Text(if (busy) "Writing\u2026" else "Write to the switches now")
            }
            OutlinedButton(enabled = !busy && cfg.devices.isNotEmpty(), onClick = {
                note = "Removing\u2026"
                scope.launch {
                    val lines = ArrayList<String>()
                    for (d in cfg.devices) {
                        lines += try {
                            LightSync.clearDevice(d)
                        } catch (e: Exception) {
                            "${d.name}: ${e.message ?: "failed"}"
                        }
                    }
                    note = lines.joinToString("\n")
                    LightStore.update { it.copy(enabled = false) }
                }
            }) { Text("Remove CamDeck's rules from all switches") }
        }
        if (note.isNotBlank()) LHint(note)
    }
}

// ------------------------------------------------------------------ account

@Composable
private fun AccountSection(cfg: LightConfig) {
    var email by remember(cfg.email) { mutableStateOf(cfg.email) }
    var pw by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    val hasPw = remember(note) { LightStore.hasPassword() }
    LCard("1. Kasa account") {
        LHint(
            "These switches only take commands from someone signed in to their Kasa account, even on your own Wi-Fi. " +
                "The password is kept encrypted on this tablet and only ever sent to the switches themselves."
        )
        OutlinedTextField(
            email, { email = it.trim() }, label = { Text("Kasa email") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
        )
        OutlinedTextField(
            pw, { pw = it }, label = { Text(if (hasPw) "Password (saved \u2013 type only to change it)" else "Kasa password") },
            singleLine = true, visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = {
                LightStore.update { it.copy(email = email) }
                if (pw.isNotBlank()) LightStore.setPassword(pw)
                pw = ""
                note = "Saved."
            }) { Text("Save") }
            if (note.isNotBlank()) Text(note, modifier = Modifier.padding(start = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ------------------------------------------------------------------ switches

private fun mergeLights(old: List<LightDevice>, found: List<LightDevice>): List<LightDevice> {
    val out = old.map { o -> found.firstOrNull { it.id == o.id } ?: o }.toMutableList()
    found.filter { f -> old.none { it.id == f.id } }.forEach { out += it }
    return out
}

@Composable
private fun DevicesSection(cfg: LightConfig) {
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf("") }
    var scanning by remember { mutableStateOf(false) }
    var ipDraft by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf<LightDevice?>(null) }
    LCard("2. Switches") {
        LHint("Finds Kasa switches on this tablet's Wi-Fi using the account above. If one is missing, add it by its IP address (shown in your router).")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(enabled = !scanning, onClick = {
                scanning = true
                note = "Searching\u2026"
                scope.launch {
                    note = try {
                        val found = LightSync.scan { msg -> note = msg }
                        LightStore.update { c -> c.copy(devices = mergeLights(c.devices, found)) }
                        if (found.isEmpty()) "No Kasa switches answered." else "Found ${found.size}: " + found.joinToString { it.name }
                    } catch (e: Exception) {
                        e.message ?: "Search failed"
                    }
                    scanning = false
                }
            }) { Text(if (scanning) "Searching\u2026" else "Find switches") }
            OutlinedTextField(
                ipDraft, { ipDraft = it.trim() }, label = { Text("Add by IP") }, singleLine = true,
                modifier = Modifier.width(200.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
            )
            TextButton(enabled = ipDraft.isNotBlank(), onClick = {
                val ip = ipDraft
                note = "Connecting to $ip\u2026"
                scope.launch {
                    note = try {
                        val d = LightSync.probe(ip)
                        LightStore.update { c -> c.copy(devices = mergeLights(c.devices, listOf(d))) }
                        ipDraft = ""
                        "Added ${d.name}."
                    } catch (e: Exception) {
                        e.message ?: "Couldn't add it"
                    }
                }
            }) { Text("Add") }
        }
        if (note.isNotBlank()) LHint(note)
        if (cfg.devices.isEmpty()) LHint("No switches yet.")
        cfg.devices.forEach { d ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(d.name, color = MaterialTheme.colorScheme.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    LHint("${d.model} \u00B7 ${d.ip}")
                }
                TextButton(onClick = { testing = d }) { Text("Test") }
                TextButton(onClick = {
                    note = "Removing ${d.name}\u2026"
                    scope.launch {
                        val msg = try { LightSync.clearDevice(d) } catch (e: Exception) { "Couldn't reach it to remove its rules (${e.message})." }
                        LightStore.update { c ->
                            c.copy(
                                devices = c.devices.filter { it.id != d.id },
                                steps = c.steps.map { s -> s.copy(actions = s.actions.filter { it.deviceId != d.id }) }
                            )
                        }
                        note = msg
                    }
                }) { Text("Remove") }
            }
        }
    }
    testing?.let { d -> DeviceTestDialog(d) { testing = null } }
}

@Composable
private fun DeviceTestDialog(d: LightDevice, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var bri by remember { mutableIntStateOf(30) }
    fun go(block: suspend () -> String) {
        working = true
        result = "Working\u2026"
        scope.launch {
            result = try { block() } catch (e: Exception) { e.message ?: "Failed" }
            working = false
        }
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.trackTouches()) {
            Column(Modifier.widthIn(max = 600.dp).padding(22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Test ${d.name}", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
                LHint("${d.model} \u00B7 ${d.ip}")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !working, onClick = { go { LightSync.connectTest(d) } }) { Text("Check connection") }
                    OutlinedButton(enabled = !working, onClick = { go { LightSync.setPower(d, true, bri) } }) { Text("On $bri%") }
                    OutlinedButton(enabled = !working, onClick = { go { LightSync.setPower(d, false, bri) } }) { Text("Off") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Brightness for the test:", color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(end = 8.dp))
                    listOf(10, 30, 60, 100).forEach { b -> LChip("$b%", bri == b) { bri = b } }
                }
                LHint(
                    "Schedule test: saves two one-time rules on the switch itself, on at $bri% in about 2 minutes and off " +
                        "2 minutes later, then reads them back. Close CamDeck or unplug the router to see the switch do it on its own."
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !working, onClick = { go { LightSync.scheduleTest(d, bri) } }) { Text("Run schedule test") }
                    OutlinedButton(enabled = !working, onClick = { go { LightSync.removeTestRules(d) } }) { Text("Remove test rules") }
                }
                if (result.isNotBlank()) Text(result, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ the plan

private fun lightPartLabel(p: Part, occ: Occasion): String = when {
    occ == Occasion.SHABBOS && p == Part.EVE -> "Friday night"
    occ == Occasion.SHABBOS -> "Shabbos day"
    p == Part.EVE -> "The night"
    else -> "The day"
}

private fun lightClock(m: Int): String =
    LocalTime.of((m / 60) % 24, m % 60).format(DateTimeFormatter.ofPattern("h:mm a", Locale.US)).lowercase()

private fun lightStepTime(s: LightStep): String = when (s.anchor) {
    Anchor.CLOCK -> lightClock(s.minutes) + if (s.part == Part.EVE && s.minutes < 12 * 60) " (after midnight)" else ""
    else -> when {
        s.minutes == 0 -> "At ${s.anchor.label.lowercase()}"
        s.minutes < 0 -> "${abs(s.minutes)} min before ${s.anchor.label.lowercase()}"
        else -> "${s.minutes} min after ${s.anchor.label.lowercase()}"
    }
}

private fun saveLightStep(n: LightStep) {
    LightStore.update { c -> c.copy(steps = c.steps.map { if (it.id == n.id) n else it }) }
    LightSync.requestSync()
}

@Composable
private fun PlanSection(cfg: LightConfig) {
    var occ by remember { mutableStateOf(Occasion.SHABBOS) }
    val planner = remember(cfg) { LightSync.planner() }
    LCard("3. The plan") {
        LHint(
            "Each step is a moment and what each switch does then. Times can be set times or minutes before / after a zman. " +
                "Friday night set times before noon count as after midnight."
        )
        FlowRowSimple(Occasion.entries.map { o -> @Composable { LChip(o.label, occ == o) { occ = o } } })
        val steps = cfg.steps.filter { it.occasion == occ }
        planner.borrowsFrom(occ, cfg.steps)?.let { from ->
            LHint("No steps of its own, so ${occ.label} uses the ${from.label} plan.")
            TextButton(onClick = {
                val copies = planner.stepsFor(occ, cfg.steps).map { it.copy(id = UUID.randomUUID().toString(), occasion = occ) }
                LightStore.update { c -> c.copy(steps = c.steps + copies) }
                LightSync.requestSync()
            }) { Text("Copy the ${from.label} steps here to change them") }
        }
        steps.forEach { s -> StepEditor(s, cfg.devices) }
        Button(onClick = {
            val n = LightStep(
                id = UUID.randomUUID().toString(), name = "", occasion = occ, part = Part.EVE,
                anchor = Anchor.CLOCK, minutes = 21 * 60 + 30, actions = emptyList()
            )
            LightStore.update { c -> c.copy(steps = c.steps + n) }
        }) { Text("+ Add a step") }
        if (cfg.devices.isEmpty()) LHint("Add switches first, then pick what each one does in each step.")
    }
}

@Composable
private fun StepEditor(s: LightStep, devices: List<LightDevice>) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                s.name, { saveLightStep(s.copy(name = it)) }, label = { Text("Name (optional), e.g. Dim for the night") },
                singleLine = true, modifier = Modifier.weight(1f)
            )
            TextButton(onClick = {
                LightStore.update { c -> c.copy(steps = c.steps.filter { it.id != s.id }) }
                LightSync.requestSync()
            }) { Text("Delete") }
        }
        FlowRowSimple(Part.entries.map { p -> @Composable { LChip(lightPartLabel(p, s.occasion), s.part == p) { saveLightStep(s.copy(part = p)) } } })
        FlowRowSimple(Anchor.entries.map { a ->
            @Composable {
                LChip(a.label, s.anchor == a) {
                    if (s.anchor != a) saveLightStep(s.copy(anchor = a, minutes = if (a == Anchor.CLOCK) 21 * 60 + 30 else 0))
                }
            }
        })
        Row(verticalAlignment = Alignment.CenterVertically) {
            val clock = s.anchor == Anchor.CLOCK
            fun bump(d: Int) {
                val m = if (clock) ((s.minutes + d) % 1440 + 1440) % 1440 else (s.minutes + d).coerceIn(-600, 600)
                saveLightStep(s.copy(minutes = m))
            }
            listOf(-60, -15, -5, -1).forEach { d -> LChip(if (abs(d) == 60) "\u22121h" else "\u2212${abs(d)}", false) { bump(d) } }
            Text(
                lightStepTime(s), color = MaterialTheme.colorScheme.onSurface, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 10.dp)
            )
            listOf(1, 5, 15, 60).forEach { d -> LChip(if (d == 60) "+1h" else "+$d", false) { bump(d) } }
        }
        devices.forEach { d ->
            val a = s.actions.firstOrNull { it.deviceId == d.id }
            fun set(n: LightAction?) {
                saveLightStep(s.copy(actions = s.actions.filter { it.deviceId != d.id } + listOfNotNull(n)))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    d.name, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.width(190.dp)
                )
                LChip("No change", a == null) { set(null) }
                LChip("Off", a != null && !a.on) { set(LightAction(d.id, false, 0)) }
                LChip("On", a != null && a.on) { set(LightAction(d.id, true, a?.brightness?.takeIf { it > 0 } ?: 100)) }
                if (a != null && a.on) {
                    LChip("\u221210", false) { set(a.copy(brightness = (a.brightness - 10).coerceAtLeast(1))) }
                    Text("${a.brightness}%", color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 6.dp))
                    LChip("+10", false) { set(a.copy(brightness = (a.brightness + 10).coerceAtMost(100))) }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ preview

@Composable
private fun PreviewSection(cfg: LightConfig) {
    val now = remember(cfg) { LocalDateTime.now() }
    val planner = remember(cfg) { LightSync.planner() }
    val events = remember(cfg) { planner.events(cfg, now, now.plusDays(21)) }
    LCard("Coming up (next 3 weeks)") {
        if (!planner.hasLocation && cfg.steps.any { it.anchor != Anchor.CLOCK }) {
            Text("Set your town in Settings \u2192 Weather so the zmanim can be worked out.", color = Palette.Warn)
        }
        LHint("The switches always hold the coming 7 days. The rest is written as the days come closer.")
        if (events.isEmpty()) LHint("Nothing planned yet.")
        val dayF = DateTimeFormatter.ofPattern("EEEE, MMM d", Locale.US)
        val timeF = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
        events.groupBy { it.at.toLocalDate() }.forEach { (day, list) ->
            Text(day.format(dayF), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.padding(top = 6.dp))
            list.forEach { e ->
                val name = cfg.devices.firstOrNull { it.id == e.deviceId }?.name ?: e.deviceId
                val what = if (e.on) "on ${e.brightness}%" else "off"
                Text(
                    "${e.at.format(timeF).lowercase()}   $name \u2192 $what" + if (e.stepName.isNotBlank()) "   \u00B7 ${e.stepName}" else "",
                    color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp
                )
            }
        }
    }
}
