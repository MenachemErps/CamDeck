@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontFamily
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
import app.camdeck.lights.LightPlanner
import app.camdeck.lights.LightStep
import app.camdeck.lights.LightStore
import app.camdeck.lights.LightSubnet
import app.camdeck.lights.LightSync
import app.camdeck.lights.Occasion
import app.camdeck.lights.Part
import app.camdeck.lights.PasswordState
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
 * switches a few seconds later and read back. Opens as a rounded sheet ([LightSheet]) like the other windows.
 *
 * Material 3 style (Dec 14), the same as the Settings pages: each group is a section title (small, in the primary color) above a 24 dp rounded
 * container; choices are filter chips; the on/off switch is the shared row with the check in its thumb; secondary buttons are tonal; the window
 * closes with an icon. What the screen does is unchanged.
 */
@Composable
fun ShabbosLightingDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    remember { LightStore.init(context); true }
    val cfg by LightStore.config.collectAsState()
    val report by LightSync.report.collectAsState()
    val busy by LightSync.busy.collectAsState()
    ReturnWhenIdle(900) { onDismiss() }
    LightSheet(onDismiss) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Shabbos lighting", style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Close") }
            }
            LHint(
                "The times are written into each Kasa switch's own schedule, so once written they run without this " +
                    "tablet, the internet or TP-Link's servers (the switch still needs its own clock to be right). " +
                    "CamDeck keeps the coming 7 days on each switch and reads every rule back to compare it with the plan. " +
                    "It writes nothing from an hour before candle lighting until after Shabbos or Yom Tov. It only changes " +
                    "rules it wrote itself; your Kasa app schedules and Smart Actions stay as they are. " +
                    "This is new: keep your Smart Actions on until it has worked for a few weeks."
            )
            StatusSection(cfg, report, busy)
            AccountSection(cfg)
            DevicesSection(cfg)
            PlanSection(cfg)
            PreviewSection(cfg)
            HistorySection()
            Spacer(Modifier.padding(bottom = 24.dp))
        }
    }
}

// ------------------------------------------------------------------ pieces

/** A section: its title (small, primary, as on the Settings pages) above one 24 dp rounded container holding [content]. */
@Composable
private fun LCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        SectionHeader(title)
        Card(
            Modifier.fillMaxWidth(), shape = RoundedCornerShape(SettingsLook.OUTER_DP.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = MaterialTheme.colorScheme.onSurface
            )
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
        }
    }
}

/** Supporting text: the Material 3 body-medium role in the variant color. */
@Composable
private fun LHint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A Material 3 filter chip: the chosen one is filled with the secondary container and shows a check. Also used for the small nudge buttons (never selected). */
@Composable
private fun LChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected, onClick = onClick, label = { Text(label, maxLines = 1) }, modifier = Modifier.padding(end = 6.dp),
        leadingIcon = if (selected) {
            { Icon(Icons.Filled.Check, contentDescription = null, Modifier.size(FilterChipDefaults.IconSize)) }
        } else null
    )
}

internal fun lightAgo(at: Long): String {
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
    val locked = remember(report, cfg) { LightSync.planner().locked(LocalDateTime.now()) }
    LCard("Status") {
        SwitchRow(
            "Keep the switches up to date",
            "Writes after every change here and every 3 hours. Off: CamDeck stops changing them; what it wrote stays until you remove it below.",
            cfg.enabled
        ) { v ->
            LightStore.update { it.copy(enabled = v) }
            LightSync.requestSync()
        }
        if (locked) {
            Text(
                "Shabbos / Yom Tov is close or here: changes are saved on the tablet and written to the switches after it's over.",
                color = Palette.Warn, fontSize = 14.sp
            )
        }
        // The last full check (every switch read back), kept apart from "resting" and "off".
        val realAt = LightStore.realAt()
        if (realAt > 0L) {
            Text(
                "Last full check ${lightAgo(realAt)}: " + if (LightStore.realOk()) "everything matched \u2713" else "needs attention",
                color = if (LightStore.realOk()) Palette.Good else Palette.Warn, fontWeight = FontWeight.SemiBold, fontSize = 15.sp
            )
        }
        val r = report
        if (r != null) {
            Text(r.summary, color = if (r.ok) MaterialTheme.colorScheme.onSurface else Palette.Warn, fontSize = 14.sp)
            r.devices.values.forEach { d ->
                val name = cfg.devices.firstOrNull { it.id == d.deviceId }?.name ?: d.deviceId
                Text(
                    "\u2022 $name: ${d.message}" + if (d.max > 0) "  (${d.used} of ${d.max} schedules used)" else "",
                    color = if (d.ok) MaterialTheme.colorScheme.onSurface else Palette.Warn, fontSize = 14.sp
                )
                d.notes.forEach { w -> Text("     \u2139 $w", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp) }
            }
            r.notes.forEach { w -> Text("\u26A0 $w", color = Palette.Warn, fontSize = 13.sp) }
        } else if (LightStore.lastText().isNotBlank()) {
            Text(LightStore.lastText(), color = if (LightStore.lastOk()) MaterialTheme.colorScheme.onSurface else Palette.Warn, fontSize = 14.sp)
            LHint("Last attempt ${lightAgo(LightStore.lastAt())}")
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(enabled = !busy, onClick = { LightSync.launch { LightSync.runOnce() } }) {
                Text(if (busy) "Writing\u2026" else "Write and check now")
            }
            FilledTonalButton(enabled = !busy && cfg.devices.isNotEmpty(), onClick = {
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
    var noteBad by remember { mutableStateOf(false) }
    val pwState = remember(note) { LightStore.passwordState() }
    LCard("1. Kasa account") {
        LHint(
            "These switches only take commands from someone signed in to their Kasa account, even on your own Wi-Fi. " +
                "The password is kept encrypted on this tablet, left out of backups, and only ever sent to the switches themselves."
        )
        if (pwState == PasswordState.UNREADABLE) {
            Text("The saved password can't be read on this tablet any more. Type it again and save.", color = Palette.Warn, fontSize = 14.sp)
        }
        OutlinedTextField(
            email, { email = it.trim() }, label = { Text("Kasa email") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
        )
        OutlinedTextField(
            pw, { pw = it },
            label = { Text(if (pwState == PasswordState.OK) "Password (saved \u2013 type only to change it)" else "Kasa password") },
            singleLine = true, visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = {
                LightStore.update { it.copy(email = email) }
                val at = LocalTime.now().format(DateTimeFormatter.ofPattern("h:mm:ss a", Locale.US))
                if (pw.isBlank() || LightStore.setPassword(pw)) {
                    pw = ""
                    noteBad = false
                    note = "Saved at $at."
                } else {
                    // Keep what was typed so Save can simply be pressed again.
                    noteBad = true
                    note = "The email was saved, but this tablet couldn't store the password ($at). Press Save again; if it keeps failing, restart the tablet."
                }
            }) { Text("Save") }
            if (note.isNotBlank()) {
                Text(
                    note, modifier = Modifier.padding(start = 12.dp),
                    color = if (noteBad) Palette.Warn else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

// ------------------------------------------------------------------ switches

private fun mergeLights(old: List<LightDevice>, found: List<LightDevice>): List<LightDevice> {
    val out = old.map { o -> found.firstOrNull { it.id == o.id } ?: o }.toMutableList()
    found.filter { f -> old.none { it.id == f.id } }.forEach { out += it }
    return out
}

private fun dropDevice(d: LightDevice) {
    LightStore.update { c ->
        c.copy(
            devices = c.devices.filter { it.id != d.id },
            steps = c.steps.map { s -> s.copy(actions = s.actions.filter { it.deviceId != d.id }) }
        )
    }
    LightSync.requestSync()
}

@Composable
private fun DevicesSection(cfg: LightConfig) {
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf("") }
    var scanning by remember { mutableStateOf(false) }
    var ipDraft by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf<LightDevice?>(null) }
    var stuck by remember { mutableStateOf<LightDevice?>(null) }
    // The network to search: empty = the one this tablet is on.
    var netDraft by remember { mutableStateOf(LightStore.scanSubnet().let { if (it.isBlank()) "" else "$it.x" }) }
    val own = remember { LightSync.ownSubnet() }
    LCard("2. Switches") {
        LHint(
            "Finds Kasa switches using the account above. If one is missing, add it by its IP address " +
                "(shown in your router). Tip: give each switch a fixed address in your router; if one moves anyway, CamDeck looks it up by its MAC address."
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(enabled = !scanning, onClick = {
                val chosen = if (netDraft.isBlank()) "" else LightSubnet.parse(netDraft)
                if (chosen == null) {
                    note = "\"$netDraft\" isn't a home network. Type its first three numbers, for example 192.168.20.x, or leave it empty."
                } else {
                    LightStore.setScanSubnet(chosen)
                    netDraft = if (chosen.isBlank()) "" else "$chosen.x"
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
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                netDraft, { netDraft = it.trim() }, label = { Text("Network to search") },
                placeholder = { Text(own?.let { "$it.x (this tablet's)" } ?: "e.g. 192.168.1.x") },
                singleLine = true, enabled = !scanning,
                modifier = Modifier.width(280.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
            )
            if (netDraft.isNotBlank() && !scanning) {
                TextButton(onClick = {
                    netDraft = ""
                    LightStore.setScanSubnet("")
                    note = ""
                }) { Text("Use this tablet's network") }
            }
        }
        LHint(
            "Leave it empty to search the network this tablet is on. If your switches are on another one (a separate " +
                "smart-home Wi-Fi or VLAN), type it, for example 192.168.20.x. CamDeck checks addresses 1 to 254 there, and " +
                "also looks there when a switch's address changes. Your router has to let the tablet reach that network."
        )
        if (note.isNotBlank()) LHint(note)
        if (cfg.devices.isEmpty()) LHint("No switches yet.")
        cfg.devices.forEach { d ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(d.name, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                    LHint("${d.model} \u00B7 ${d.ip}" + if (LightStore.noBrightness(d.id)) " \u00B7 schedules on/off only" else "")
                }
                TextButton(onClick = { testing = d }) { Text("Test") }
                TextButton(onClick = {
                    note = "Removing ${d.name}\u2026"
                    scope.launch {
                        note = try {
                            val msg = LightSync.clearDevice(d)
                            dropDevice(d)
                            msg
                        } catch (e: Exception) {
                            stuck = d
                            "Couldn't remove CamDeck's rules from ${d.name} (${e.message}). It stays in the list."
                        }
                    }
                }) { Text("Remove") }
            }
        }
        stuck?.let { d ->
            Text(
                "${d.name}: CamDeck's rules may still be on the switch and would keep running every week. " +
                    "Remove them in the Kasa app (Schedule) if you take it out of the list anyway.",
                color = Palette.Warn, fontSize = 14.sp
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = {
                    LightStore.appendLog("${d.name} removed from the list with its rules left on the switch")
                    dropDevice(d)
                    stuck = null
                }) { Text("Remove from list anyway") }
                TextButton(onClick = { stuck = null }) { Text("Keep it") }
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
    var dump by remember { mutableStateOf("") }
    val tests by LightSync.testResult.collectAsState()
    fun go(block: suspend () -> String) {
        working = true
        result = "Working\u2026"
        scope.launch {
            result = try { block() } catch (e: Exception) { e.message ?: "Failed" }
            working = false
        }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // The Material 3 dialog surface: 28 dp corners, the high container color.
        Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.padding(24.dp).trackTouches()) {
            Column(
                Modifier.widthIn(max = 760.dp).verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Test ${d.name}", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
                LHint("${d.model} \u00B7 ${d.ip}")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !working, onClick = { go { LightSync.connectTest(d) } }) { Text("Check connection") }
                    FilledTonalButton(enabled = !working, onClick = { go { LightSync.setPower(d, true, bri) } }) { Text("On $bri%") }
                    FilledTonalButton(enabled = !working, onClick = { go { LightSync.setPower(d, false, bri) } }) { Text("Off") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Brightness for the test:", color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(end = 8.dp))
                    listOf(10, 30, 60, 100).forEach { b -> LChip("$b%", bri == b) { bri = b } }
                }
                LHint(
                    "Schedule test: saves two one-time rules on the switch itself, on at $bri% in about 2 minutes and off " +
                        "2 minutes later, then reads them back. Close CamDeck or unplug the router to see the switch do it on its own. " +
                        "About 90 seconds after the off time CamDeck checks the switch ran and cleared them, and removes them."
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !working, onClick = { go { LightSync.scheduleTest(d, bri) } }) { Text("Run schedule test") }
                    FilledTonalButton(enabled = !working, onClick = { go { LightSync.removeTestRules(d) } }) { Text("Remove test rules") }
                }
                if (result.isNotBlank()) Text(result, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp)
                tests[d.id]?.let { Text("Test result: $it", color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
                FilledTonalButton(enabled = !working, onClick = {
                    working = true
                    dump = "Reading\u2026"
                    scope.launch {
                        dump = try { LightSync.dump(d) } catch (e: Exception) { e.message ?: "Failed" }
                        working = false
                    }
                }) { Text("Show what's on the switch (read only)") }
                if (dump.isNotBlank()) {
                    LHint("Every rule on the switch, CamDeck's and the Kasa app's, then the switch's raw answers (no Wi-Fi name or location). Long-press to copy.")
                    SelectionContainer {
                        Text(
                            dump, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                            modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())
                                .clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(12.dp)
                        )
                    }
                }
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
    LocalTime.of((m / 60) % 24, m % 60).format(DateTimeFormatter.ofPattern("h:mm a", Locale.US))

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
                "Friday night set times before noon count as after midnight. Check \"Coming up\" below for the exact day and time each one lands on."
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
    var picking by remember(s.id) { mutableStateOf(false) }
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
        FlowRowSimple(Part.entries.map { p ->
            @Composable {
                LChip(lightPartLabel(p, s.occasion), s.part == p) {
                    // A time that doesn't exist for the new part (sunrise at night) goes back to a set time.
                    val ok = LightPlanner.allowed(s.occasion, p, s.anchor)
                    saveLightStep(if (ok) s.copy(part = p) else s.copy(part = p, anchor = Anchor.CLOCK, minutes = 21 * 60 + 30))
                }
            }
        })
        if (!LightPlanner.allowed(s.occasion, s.part, s.anchor)) {
            Text("This time doesn't work for ${lightPartLabel(s.part, s.occasion).lowercase()}; pick another.", color = Palette.Warn, fontSize = 13.sp)
        }
        FlowRowSimple(Anchor.entries.filter { LightPlanner.allowed(s.occasion, s.part, it) }.map { a ->
            @Composable {
                LChip(a.label, s.anchor == a) {
                    if (s.anchor != a) saveLightStep(s.copy(anchor = a, minutes = if (a == Anchor.CLOCK) 21 * 60 + 30 else 0))
                }
            }
        })
        val clock = s.anchor == Anchor.CLOCK
        fun bump(d: Int) {
            val m = if (clock) ((s.minutes + d) % 1440 + 1440) % 1440 else (s.minutes + d).coerceIn(-600, 600)
            saveLightStep(s.copy(minutes = m))
        }
        if (clock) {
            // A set time: one big button opens the clock picker; the small chips still nudge it.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { picking = true }) {
                    Text(lightStepTime(s), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                }
                LHint("Tap to pick the time")
            }
            FlowRowSimple((listOf(-15, -5, 5, 15)).map { d -> @Composable { LChip(if (d < 0) "\u2212${abs(d)} min" else "+$d min", false) { bump(d) } } })
            if (LightWhen.nearMidnight(s.minutes)) {
                // The if/else is in brackets: without them Kotlin reads the last sentence as part of the else, and
                // night steps lost it.
                val night = if (s.part == Part.EVE) "For the night, a time before noon counts as after midnight (the next morning). " else ""
                Text(
                    "\u26A0 Close to midnight. " + night + "Check that \"Coming up\" below shows the day you mean.",
                    color = Palette.Warn, fontSize = 13.sp
                )
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                listOf(-60, -15, -5, -1).forEach { d -> LChip(if (abs(d) == 60) "\u22121h" else "\u2212${abs(d)}", false) { bump(d) } }
                Text(
                    lightStepTime(s), color = MaterialTheme.colorScheme.onSurface, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 10.dp)
                )
                listOf(1, 5, 15, 60).forEach { d -> LChip(if (d == 60) "+1h" else "+$d", false) { bump(d) } }
            }
        }
        devices.forEach { d ->
            val a = s.actions.firstOrNull { it.deviceId == d.id }
            fun set(n: LightAction?) {
                saveLightStep(s.copy(actions = s.actions.filter { it.deviceId != d.id } + listOfNotNull(n)))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    d.name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1,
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
    if (picking) LightTimePickerDialog(s.minutes, onPick = { m -> saveLightStep(s.copy(minutes = m)); picking = false }) { picking = false }
}

// ------------------------------------------------------------------ preview

@Composable
private fun PreviewSection(cfg: LightConfig) {
    val now = remember(cfg) { LocalDateTime.now() }
    val planner = remember(cfg) { LightSync.planner() }
    val plan = remember(cfg) { planner.plan(cfg, now, now.plusDays(21)) }
    LCard("Coming up (next 3 weeks)") {
        if (!planner.hasLocation && cfg.steps.any { it.anchor != Anchor.CLOCK }) {
            Text("Set your town in Settings \u2192 Weather so the zmanim can be worked out.", color = Palette.Warn)
        }
        plan.conflicts.forEach { Text("\u26A0 ${it.text}", color = Palette.Warn, fontSize = 14.sp) }
        plan.invalid.forEach { Text("\u26A0 $it", color = Palette.Warn, fontSize = 14.sp) }
        LHint("The switches hold the coming 7 days. The rest is written as the days come closer. Times are worked out on the tablet and can differ from the zmanim card by about a minute.")
        if (plan.events.isEmpty()) LHint("Nothing planned yet.")
        val dayF = DateTimeFormatter.ofPattern("EEEE, MMM d", Locale.US)
        val timeF = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
        if (plan.events.any { LightWhen.nearMidnight(it.at) }) {
            Text(
                "\u26A0 Times marked \u26A0 are close to midnight. Check each is on the day you mean: after 12:00 AM it is already the next day.",
                color = Palette.Warn, fontSize = 13.sp
            )
        }
        plan.events.groupBy { it.at.toLocalDate() }.forEach { (day, list) ->
            Text(day.format(dayF), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp))
            list.forEach { e ->
                val name = cfg.devices.firstOrNull { it.id == e.deviceId }?.name ?: e.deviceId
                val what = if (e.on) "on ${e.brightness}%" else "off"
                val near = LightWhen.nearMidnight(e.at)
                Text(
                    (if (near) "\u26A0 " else "") + "${e.at.format(timeF)}   $name \u2192 $what" + if (e.stepName.isNotBlank()) "   \u00B7 ${e.stepName}" else "",
                    color = if (near) Palette.Warn else MaterialTheme.colorScheme.onSurface, fontSize = 14.sp
                )
            }
        }
    }
}

// ------------------------------------------------------------------ history

@Composable
private fun HistorySection() {
    val log by LightStore.log.collectAsState()
    var all by remember { mutableStateOf(false) }
    LCard("History") {
        if (log.isEmpty()) LHint("Nothing yet.")
        val shown = if (all) log.asReversed() else log.asReversed().take(12)
        SelectionContainer {
            Column {
                shown.forEach { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, fontFamily = FontFamily.Monospace) }
            }
        }
        if (log.size > 12) TextButton(onClick = { all = !all }) { Text(if (all) "Show less" else "Show all ${log.size}") }
    }
}
