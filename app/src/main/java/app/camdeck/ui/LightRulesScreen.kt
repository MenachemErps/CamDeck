package app.camdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.camdeck.data.Prefs
import app.camdeck.lights.DayPart
import app.camdeck.lights.LegacyTools
import app.camdeck.lights.LightConfig
import app.camdeck.lights.LightDevice
import app.camdeck.lights.LightPlanner
import app.camdeck.lights.LightStore
import app.camdeck.lights.LightSubnet
import app.camdeck.lights.LightSync
import app.camdeck.lights.PlannerCalendar
import app.camdeck.lights.RuleAction
import app.camdeck.lights.RuleCompiler
import app.camdeck.lights.RuleScope
import app.camdeck.lights.RuleSync
import app.camdeck.lights.RuleTime
import app.camdeck.lights.SmartRule
import app.camdeck.lights.TimeBase
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import java.util.UUID

/*
 * The lighting screen in rules mode: the legacy (port 9999) switches, the rules (Smart-Action style, plus Shabbos and Yom Tov) and
 * what they will do in the coming weeks. Only switches marked [LightDevice.legacy] are shown and used here; Kasa-account switches
 * stay with the older plan screen.
 *
 * Material 3 pass (Dec 16):
 *  - Removing a switch and "Remove CamDeck's rules from all switches" ask first (they were one tap; deleting a rule already asked).
 *  - The chips are Material 3 filter chips (48 dp touch area, button role, selected state for TalkBack) instead of bare clickable text.
 *  - The on / off switches are rows you can tap anywhere ([SwitchRow]) and have a name; the buttons in a row say whose they are
 *    ("Edit Friday night dining"), where every row used to say just "Edit".
 *  - Warnings and notes are icons ([RNote]), not warning-sign / info emoji characters; the date and time buttons have no emoji.
 *  - Text uses the theme's type roles; the dialogs use the theme's big corner.
 *  - A switch left on "Skip" from a rule type that has no Skip no longer shows nothing selected (and no longer silently drops on save).
 */

private enum class RKind(val label: String) {
    SHABBOS("Every Shabbos"), YOMTOV("Every Yom Tov"), ONE("One Shabbos / Yom Tov"), WEEKLY("Every week"), ONCE("One date")
}

private val RDAYS = listOf(
    DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY, DayOfWeek.SATURDAY,
)
private val RDATE = DateTimeFormatter.ofPattern("EEE MMM d", Locale.US)

private fun rDay(d: DayOfWeek): String = d.getDisplayName(TextStyle.SHORT, Locale.US)

private fun rBase(b: TimeBase): String = when (b) {
    TimeBase.CLOCK -> "Set time"
    TimeBase.CANDLES -> "Candle lighting"
    TimeBase.SUNSET -> "Shkiah"
    TimeBase.TZEIS -> "Tzeis"
    TimeBase.SUNRISE -> "Sunrise"
}

private fun rClock(m: Int): String =
    LocalTime.of((m / 60) % 24, m % 60).format(DateTimeFormatter.ofPattern("h:mm a", Locale.US)).lowercase()

private fun rIsEve(s: RuleScope): Boolean = when (s) {
    is RuleScope.AllShabbos -> s.part == DayPart.EVE
    is RuleScope.AllYomTov -> s.part == DayPart.EVE
    is RuleScope.OneHoly -> s.part == DayPart.EVE
    else -> false
}

private fun rTime(base: TimeBase, minutes: Int, eve: Boolean): String = when (base) {
    TimeBase.CLOCK -> rClock(minutes) + if (eve && minutes < 12 * 60) " (after midnight)" else ""
    else -> when {
        minutes == 0 -> "At ${rBase(base).lowercase()}"
        minutes < 0 -> "${-minutes} min before ${rBase(base).lowercase()}"
        else -> "$minutes min after ${rBase(base).lowercase()}"
    }
}

private fun rScope(s: RuleScope): String = when (s) {
    is RuleScope.Weekly -> (if (s.days.size == 7) "Every day" else RDAYS.filter { it in s.days }.joinToString(", ") { rDay(it) }) +
        if (s.exceptHoly) ", not on Shabbos / Yom Tov" else ""
    is RuleScope.Once -> "On " + s.date.format(RDATE)
    is RuleScope.AllShabbos -> if (s.part == DayPart.EVE) "Every Friday night" else "Every Shabbos day"
    is RuleScope.AllYomTov -> (when (s.day) { 1 -> "First days of Yom Tov"; 2 -> "Second days of Yom Tov"; else -> "Every Yom Tov" }) +
        if (s.part == DayPart.EVE) ", the night before" else ", the day"
    is RuleScope.OneHoly -> s.date.format(RDATE) + if (s.part == DayPart.EVE) ", the night before" else ", the day"
}

private fun rActions(r: SmartRule, devices: List<LightDevice>): String = r.actions.joinToString(" \u00B7 ") { a ->
    val n = devices.firstOrNull { it.id == a.deviceId }?.name ?: "(removed switch)"
    when {
        a.skip -> "$n: skip"
        !a.on -> "$n: off"
        a.brightness != null -> "$n: on ${a.brightness}%"
        else -> "$n: on"
    }
}.ifBlank { "No switches chosen yet" }

private fun saveRule(r: SmartRule) {
    LightStore.updateRules { l -> if (l.any { it.id == r.id }) l.map { if (it.id == r.id) r else it } else l + r }
    LightSync.requestSync()
}

private fun upcomingHoly(p: LightPlanner, n: Int): List<LocalDate> {
    val out = ArrayList<LocalDate>()
    var d = LocalDate.now()
    val end = d.plusDays(400)
    while (out.size < n && d.isBefore(end)) {
        if (p.isHoly(d)) out += d
        d = d.plusDays(1)
    }
    return out
}

private fun holyLabel(p: LightPlanner, d: LocalDate): String {
    val yt = p.yomTovDay(d)
    val sat = d.dayOfWeek == DayOfWeek.SATURDAY
    val what = when {
        yt > 0 && sat -> "Shabbos \u00B7 Yom Tov $yt"
        yt > 0 -> "Yom Tov $yt"
        else -> "Shabbos"
    }
    return d.format(RDATE) + " \u00B7 " + what
}

// ------------------------------------------------------------------ mode

@Composable
internal fun LightModeSection(rulesMode: Boolean) {
    RCard("Mode") {
        SwitchRow(
            "Rules (for switches on the local port 9999, like the HS220 v3)",
            "On: the switches and rules below are used, no Kasa password needed. Off: the older plan with the Kasa account.",
            rulesMode
        ) { v ->
            LightStore.setRulesMode(v)
            LightSync.requestSync()
        }
    }
}

// ------------------------------------------------------------------ switches

private fun mergeLegacy(old: List<LightDevice>, found: List<LightDevice>): List<LightDevice> {
    val out = old.map { o -> found.firstOrNull { it.id == o.id } ?: o }.toMutableList()
    found.filter { f -> old.none { it.id == f.id } }.forEach { out += it }
    return out
}

@Composable
internal fun LegacySwitchesSection(cfg: LightConfig, others: Int = 0) {
    val scope = rememberCoroutineScope()
    val busy by LightSync.busy.collectAsState()
    var note by remember { mutableStateOf("") }
    var scanning by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var ipDraft by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf<LightDevice?>(null) }
    var confirmRemove by remember { mutableStateOf<LightDevice?>(null) }
    var netDraft by remember { mutableStateOf(LightStore.scanSubnet().let { if (it.isBlank()) "" else "$it.x" }) }
    val own = remember { LightSync.ownSubnet() }
    RCard("1. Switches") {
        RHint(
            "Finds Kasa switches that answer on the local port 9999 (no account needed). If one is missing, add it by its IP address. " +
                "Give each switch a fixed address in your router; if one moves anyway, CamDeck looks it up by its MAC address."
        )
        if (others > 0) {
            RHint(
                "$others switch(es) from the Kasa-account screen aren't used here; they stay with the older plan. If one of them " +
                    "answers on port 9999 (like an HS220 added before this change), press Find switches or add it by IP and it moves here."
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(enabled = !scanning, onClick = {
                val chosen = if (netDraft.isBlank()) "" else LightSubnet.parse(netDraft)
                if (chosen == null) {
                    note = "\"$netDraft\" isn't a home network. Type its first three numbers, for example 172.16.0.x, or leave it empty."
                } else {
                    LightStore.setScanSubnet(chosen)
                    netDraft = if (chosen.isBlank()) "" else "$chosen.x"
                    scanning = true
                    note = "Searching\u2026"
                    scope.launch {
                        note = try {
                            val found = RuleSync.scan { msg -> note = msg }
                            LightStore.update { c -> c.copy(devices = mergeLegacy(c.devices, found)) }
                            if (found.isEmpty()) "No switches answered on port 9999." else "Found ${found.size}: " + found.joinToString { it.name }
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
                        val d = RuleSync.probe(ip)
                        LightStore.update { c -> c.copy(devices = mergeLegacy(c.devices, listOf(d))) }
                        ipDraft = ""
                        LightSync.requestSync()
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
                placeholder = { Text(own?.let { "$it.x (this tablet's)" } ?: "e.g. 172.16.0.x") },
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
        if (note.isNotBlank()) RHint(note)
        if (busy) RHint("Writing to the switches right now; Remove is available again when that's done.")
        if (cfg.devices.isEmpty()) RHint("No switches yet.")
        cfg.devices.forEach { d ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(d.name, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    RHint("${d.model} \u00B7 ${d.ip}")
                }
                TextButton(onClick = { testing = d }, modifier = Modifier.semantics { contentDescription = "Test ${d.name}" }) { Text("Test") }
                TextButton(
                    enabled = !busy && !removing, onClick = { confirmRemove = d },
                    modifier = Modifier.semantics { contentDescription = "Remove ${d.name}" }
                ) { Text("Remove") }
            }
        }
    }
    testing?.let { d -> LegacyTestDialog(d) { testing = null } }
    confirmRemove?.let { d ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text("Remove ${d.name}?") },
            text = { Text("It is taken off this list, and CamDeck's rules are taken off the switch itself. You can add it again later.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = null
                    removing = true
                    note = "Removing ${d.name}\u2026"
                    scope.launch {
                        note = try {
                            LegacyTools.forget(d)
                        } catch (e: Exception) {
                            "${d.name} was taken off the list, but its CamDeck rules couldn't be removed (${e.message}). " +
                                "Add it again and press Remove when it can be reached."
                        }
                        LightSync.requestSync()
                        removing = false
                    }
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun LegacyTestDialog(d: LightDevice, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var bri by remember { mutableIntStateOf(30) }
    var dump by remember { mutableStateOf("") }
    fun go(block: suspend () -> String) {
        working = true
        result = "Working\u2026"
        scope.launch {
            result = try { block() } catch (e: Exception) { e.message ?: "Failed" }
            working = false
        }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.padding(24.dp).trackTouches()) {
            Column(
                Modifier.widthIn(max = 760.dp).verticalScroll(rememberScrollState()).padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Test ${d.name}", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
                RHint("${d.model} \u00B7 ${d.ip} \u00B7 port 9999")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !working, onClick = { go { LegacyTools.check(d) } }) { Text("Check connection") }
                    OutlinedButton(enabled = !working, onClick = { go { LegacyTools.setPower(d, true, bri) } }) { Text("On $bri%") }
                    OutlinedButton(enabled = !working, onClick = { go { LegacyTools.setPower(d, false, bri) } }) { Text("Off") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Brightness:", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 8.dp))
                    listOf(10, 30, 60, 100).forEach { b -> RChip("$b%", bri == b) { bri = b } }
                }
                if (result.isNotBlank()) Text(result, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(enabled = !working, onClick = {
                    working = true
                    dump = "Reading\u2026"
                    scope.launch {
                        dump = try { LegacyTools.dump(d) } catch (e: Exception) { e.message ?: "Failed" }
                        working = false
                    }
                }) { Text("Show the rules on the switch (read only)") }
                if (dump.isNotBlank()) {
                    SelectionContainer {
                        Text(
                            dump, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                            modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())
                                .clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(10.dp)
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

// ------------------------------------------------------------------ rules

@Composable
internal fun LightRulesSection(cfg: LightConfig) {
    val rules by LightStore.rules.collectAsState()
    var editing by remember { mutableStateOf<SmartRule?>(null) }
    var deleting by remember { mutableStateOf<SmartRule?>(null) }
    RCard("2. Rules") {
        RHint(
            "Like Smart Actions: pick the switches, what each one does, and when. Rules for one particular Shabbos or Yom Tov " +
                "override the every-Shabbos / every-Yom-Tov rules for the switches they name, that day only; a Yom Tov rule overrides " +
                "a Shabbos rule. Use \"Skip\" to leave a switch out on one day."
        )
        if (rules.isEmpty()) RHint("No rules yet.")
        rules.forEach { r ->
            val rn = r.name.ifBlank { "Unnamed rule" }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(rn, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    RHint(rScope(r.scope) + " \u00B7 " + rTime(r.time.base, r.time.minutes, rIsEve(r.scope)) + if (r.backup) " \u00B7 backup on the switch" else "")
                    Text(rActions(r, cfg.devices), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                // Named by the rule alone: TalkBack adds "switch" and on / off by itself.
                Switch(
                    checked = r.enabled, onCheckedChange = { v -> saveRule(r.copy(enabled = v)) },
                    modifier = Modifier.semantics { contentDescription = rn }
                )
                TextButton(onClick = { editing = r }, modifier = Modifier.semantics { contentDescription = "Edit $rn" }) { Text("Edit") }
                TextButton(
                    onClick = { editing = r.copy(id = UUID.randomUUID().toString(), name = (r.name.ifBlank { "Rule" }) + " (copy)") },
                    modifier = Modifier.semantics { contentDescription = "Copy $rn" }
                ) { Text("Copy") }
                TextButton(onClick = { deleting = r }, modifier = Modifier.semantics { contentDescription = "Delete $rn" }) { Text("Delete") }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                editing = SmartRule(UUID.randomUUID().toString(), "", RuleScope.AllShabbos(DayPart.EVE), RuleTime(TimeBase.CANDLES, 0), emptyList())
            }) { Text("+ Add a rule") }
            OutlinedButton(onClick = {
                val next = upcomingHoly(LightSync.planner(), 1).firstOrNull() ?: LocalDate.now()
                editing = SmartRule(UUID.randomUUID().toString(), "", RuleScope.OneHoly(next, DayPart.EVE), RuleTime(TimeBase.CANDLES, 0), emptyList())
            }) { Text("+ Change one Shabbos / Yom Tov") }
            OutlinedButton(onClick = {
                editing = SmartRule(UUID.randomUUID().toString(), "", RuleScope.Once(LocalDate.now()), RuleTime(TimeBase.CLOCK, 21 * 60 + 30), emptyList())
            }) { Text("+ Any date") }
        }
        if (cfg.devices.isEmpty()) RHint("Add switches first, then choose them in each rule.")
    }
    editing?.let { r ->
        RuleEditorDialog(r, cfg.devices, onSave = { saveRule(it); editing = null }, onDismiss = { editing = null })
    }
    deleting?.let { r ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete this rule?") },
            text = {
                Text("\"${r.name.ifBlank { "Unnamed rule" }}\" will be deleted. CamDeck takes its orders off the switches at the next sync.")
            },
            confirmButton = {
                TextButton(onClick = {
                    LightStore.updateRules { l -> l.filter { it.id != r.id } }
                    LightSync.requestSync()
                    deleting = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun RuleEditorDialog(start: SmartRule, devices: List<LightDevice>, onSave: (SmartRule) -> Unit, onDismiss: () -> Unit) {
    val s0 = start.scope
    val planner = remember { LightSync.planner() }
    val holyDays = remember { upcomingHoly(planner, 16) }
    val opened = remember { LocalDateTime.now() }
    var name by remember { mutableStateOf(start.name) }
    var kind by remember {
        mutableStateOf(
            when (s0) {
                is RuleScope.Weekly -> RKind.WEEKLY
                is RuleScope.Once -> RKind.ONCE
                is RuleScope.AllShabbos -> RKind.SHABBOS
                is RuleScope.AllYomTov -> RKind.YOMTOV
                is RuleScope.OneHoly -> RKind.ONE
            }
        )
    }
    var days by remember { mutableStateOf((s0 as? RuleScope.Weekly)?.days ?: setOf(DayOfWeek.FRIDAY)) }
    var exceptHoly by remember { mutableStateOf((s0 as? RuleScope.Weekly)?.exceptHoly ?: true) }
    var date by remember {
        mutableStateOf(
            when (s0) {
                is RuleScope.Once -> s0.date
                is RuleScope.OneHoly -> s0.date
                else -> holyDays.firstOrNull() ?: LocalDate.now()
            }
        )
    }
    var part by remember {
        mutableStateOf(
            when (s0) {
                is RuleScope.AllShabbos -> s0.part
                is RuleScope.AllYomTov -> s0.part
                is RuleScope.OneHoly -> s0.part
                else -> DayPart.EVE
            }
        )
    }
    var ytDay by remember { mutableIntStateOf((s0 as? RuleScope.AllYomTov)?.day ?: 0) }
    var base by remember { mutableStateOf(start.time.base) }
    var minutes by remember { mutableIntStateOf(start.time.minutes) }
    var actions by remember { mutableStateOf(start.actions) }
    var backup by remember { mutableStateOf(start.backup) }
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    val holyKind = kind == RKind.SHABBOS || kind == RKind.YOMTOV || kind == RKind.ONE
    val eve = holyKind && part == DayPart.EVE
    val canSkip = kind == RKind.ONE || kind == RKind.YOMTOV

    /** [override] replaces the chosen switches (the preview uses a stand-in so it works before any switch is picked). */
    fun build(override: List<RuleAction>? = null): SmartRule? {
        val scope: RuleScope = when (kind) {
            RKind.WEEKLY -> if (days.isEmpty()) return null else RuleScope.Weekly(days, exceptHoly)
            RKind.ONCE -> RuleScope.Once(date)
            RKind.SHABBOS -> RuleScope.AllShabbos(part)
            RKind.YOMTOV -> RuleScope.AllYomTov(part, ytDay)
            RKind.ONE -> RuleScope.OneHoly(date, part)
        }
        val acts = override ?: actions.filter { !it.skip || canSkip }
        if (acts.isEmpty()) return null
        val m = if (base == TimeBase.CLOCK) ((minutes % 1440) + 1440) % 1440 else minutes.coerceIn(-720, 720)
        return SmartRule(start.id, name.trim(), scope, RuleTime(base, m), acts, start.enabled, backup)
    }

    // Exactly when this rule will run (day, date, AM/PM), from the same compiler the switches get their orders from.
    val nextTimes = remember(kind, days, exceptHoly, date, part, ytDay, base, minutes) {
        val probe = build(listOf(RuleAction("preview", on = true)))?.copy(enabled = true)
        if (probe == null) emptyList() else try {
            RuleCompiler.compile(listOf(probe), PlannerCalendar(planner), opened, opened.plusDays(60)).events
                .map { it.at }.distinct().sorted().take(3)
        } catch (_: Exception) {
            emptyList()
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.padding(24.dp).trackTouches()) {
            Column(
                Modifier.widthIn(max = 900.dp).verticalScroll(rememberScrollState()).padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Rule", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
                OutlinedTextField(name, { name = it }, label = { Text("Name, e.g. Friday night dining") }, singleLine = true, modifier = Modifier.fillMaxWidth())

                Text("When", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
                FlowRowSimple(RKind.entries.map { k -> @Composable { RChip(k.label, kind == k) { kind = k } } })
                when (kind) {
                    RKind.WEEKLY -> {
                        FlowRowSimple(RDAYS.map { d ->
                            @Composable { RChip(rDay(d), d in days) { days = if (d in days) days - d else days + d } }
                        })
                        SwitchRow("Not on Shabbos / Yom Tov", null, exceptHoly) { exceptHoly = it }
                        if (days.isEmpty()) RNote("Pick at least one day.", warn = true)
                    }
                    RKind.ONCE -> Row(verticalAlignment = Alignment.CenterVertically) {
                        RChip("\u22127", false) { date = date.minusDays(7) }
                        RChip("\u22121", false) { date = date.minusDays(1) }
                        Text(date.format(DateTimeFormatter.ofPattern("EEEE, MMM d, yyyy", Locale.US)), color = MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 10.dp))
                        RChip("+1", false) { date = date.plusDays(1) }
                        RChip("+7", false) { date = date.plusDays(7) }
                        RChip("Pick a date\u2026", false) { pickDate = true }
                    }
                    RKind.ONE -> {
                        RHint("Which day (the Shabbos or Yom Tov day itself):")
                        FlowRowSimple((holyDays + listOf(date)).distinct().sortedBy { it.toEpochDay() }.map { d ->
                            @Composable { RChip(holyLabel(planner, d), d == date) { date = d } }
                        })
                    }
                    RKind.YOMTOV -> FlowRowSimple(listOf(0 to "Every day", 1 to "First days", 2 to "Second days").map { (v, l) ->
                        @Composable { RChip(l, ytDay == v) { ytDay = v } }
                    })
                    RKind.SHABBOS -> Unit
                }
                if (holyKind) {
                    FlowRowSimple(DayPart.entries.map { p ->
                        @Composable {
                            val l = if (p == DayPart.EVE) (if (kind == RKind.SHABBOS) "Friday night" else "The night before") else (if (kind == RKind.SHABBOS) "Shabbos day" else "The day")
                            RChip(l, part == p) {
                                part = p
                                if (p == DayPart.EVE && base == TimeBase.SUNRISE) { base = TimeBase.CLOCK; minutes = 21 * 60 + 30 }
                            }
                        }
                    })
                }

                Text("Time", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
                FlowRowSimple(TimeBase.entries.filter { !(eve && it == TimeBase.SUNRISE) }.map { b ->
                    @Composable {
                        RChip(rBase(b), base == b) {
                            if (base != b) {
                                base = b
                                minutes = if (b == TimeBase.CLOCK) 21 * 60 + 30 else 0
                            }
                        }
                    }
                })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    fun bump(d: Int) {
                        minutes = if (base == TimeBase.CLOCK) ((minutes + d) % 1440 + 1440) % 1440 else (minutes + d).coerceIn(-720, 720)
                    }
                    listOf(-60, -15, -5, -1).forEach { d -> RChip(if (d == -60) "\u22121h" else "\u2212${-d}", false) { bump(d) } }
                    Text(
                        rTime(base, minutes, eve), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 10.dp)
                    )
                    listOf(1, 5, 15, 60).forEach { d -> RChip(if (d == 60) "+1h" else "+$d", false) { bump(d) } }
                }
                if (base == TimeBase.CLOCK) RChip("Pick a time\u2026", false) { pickTime = true }
                LightWhenPreview(nextTimes, if (base == TimeBase.CLOCK) minutes else null)

                Text("Switches", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
                if (devices.isEmpty()) RHint("No switches yet: add them under Switches first.")
                devices.forEach { d ->
                    // A "Skip" left from a rule type that has Skip is not shown (and is dropped on save) when this type has none.
                    val a = actions.firstOrNull { it.deviceId == d.id }?.takeIf { !it.skip || canSkip }
                    fun set(n: RuleAction?) {
                        actions = actions.filter { it.deviceId != d.id } + listOfNotNull(n)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            d.name, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.width(170.dp)
                        )
                        RChip("\u2014", a == null) { set(null) }
                        RChip("Off", a != null && !a.skip && !a.on) { set(RuleAction(d.id, on = false)) }
                        RChip("On", a != null && !a.skip && a.on) { set(RuleAction(d.id, true, a?.brightness ?: 100)) }
                        if (canSkip) RChip("Skip", a?.skip == true) { set(RuleAction(d.id, skip = true)) }
                        if (a != null && a.on && !a.skip) {
                            val b = a.brightness ?: 100
                            RChip("\u221210", false) { set(a.copy(brightness = (b - 10).coerceAtLeast(1))) }
                            Text("$b%", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 6.dp))
                            RChip("+10", false) { set(a.copy(brightness = (b + 10).coerceAtMost(100))) }
                        }
                    }
                }

                SwitchRow(
                    "Backup on the switch",
                    "Also keeps a weekly rule in the switch itself, so it runs even when this tablet is off. Works for weekly and " +
                        "every-Shabbos rules at a set time, shkiah or candle lighting before Shabbos; on/off only (the level stays as last set).",
                    backup
                ) { backup = it }

                val built = build()
                if (built == null) RNote("Choose at least one switch (and a day for weekly rules).", warn = true)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Button(enabled = built != null, onClick = { built?.let(onSave) }) { Text("Save") }
                }
            }
        }
    }
    if (pickDate) LightDatePickerDialog(date, onPick = { date = it; pickDate = false }, onDismiss = { pickDate = false })
    if (pickTime) LightTimePickerDialog(minutes, onPick = { minutes = it; pickTime = false }, onDismiss = { pickTime = false })
}

// ------------------------------------------------------------------ preview

@Composable
internal fun LightRulesPreviewSection(cfg: LightConfig) {
    val rules by LightStore.rules.collectAsState()
    val planner = remember(cfg, rules) { LightSync.planner() }
    val now = remember(cfg, rules) { LocalDateTime.now() }
    val comp = remember(cfg, rules) { RuleCompiler.compile(rules, PlannerCalendar(planner), now, now.plusDays(21)) }
    val bk = remember(rules) { RuleCompiler.backups(rules, Prefs.current.candleMinutes) }
    RCard("Coming up (next 3 weeks)") {
        if (!planner.hasLocation && rules.any { it.time.base != TimeBase.CLOCK }) {
            RNote("Set your town in Settings \u2192 Weather so the zmanim can be worked out.", warn = true)
        }
        val names = rules.associate { it.id to it.name }
        comp.clashes.forEach { c ->
            val dn = cfg.devices.firstOrNull { it.id == c.deviceId }?.name ?: c.deviceId
            RNote(
                "$dn: " + c.ruleIds.joinToString(" and ") { "\"" + (names[it]?.ifBlank { null } ?: "unnamed") + "\"" } +
                    " give different orders at ${c.at.format(DateTimeFormatter.ofPattern("EEE MMM d h:mm a", Locale.US))}. The more specific one is used.",
                warn = true
            )
        }
        comp.unresolved.forEach { RNote(it, warn = true) }
        bk.cannot.forEach { RNote(it, warn = false) }
        RHint("The switches hold the coming 7 days; the rest is written as the days come closer.")
        if (comp.events.isEmpty()) RHint("Nothing planned yet.")
        val dayF = DateTimeFormatter.ofPattern("EEEE, MMM d", Locale.US)
        val timeF = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
        comp.events.groupBy { it.at.toLocalDate() }.forEach { (day, list) ->
            Text(day.format(dayF), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
            list.forEach { e ->
                val dn = cfg.devices.firstOrNull { it.id == e.deviceId }?.name ?: e.deviceId
                val what = if (!e.on) "off" else if (e.brightness != null) "on ${e.brightness}%" else "on"
                val rn = names[e.ruleId].orEmpty()
                val line = "${e.at.format(timeF)}   $dn \u2192 $what" + if (rn.isNotBlank()) "   \u00B7 $rn" else ""
                if (LightWhen.nearMidnight(e.at)) RNote("$line   (near midnight)", warn = true)
                else Text(line, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

// ------------------------------------------------------------------ the screen

/** Opened from the lighting tile: the rules screen in rules mode, otherwise the older plan screen. */
@Composable
internal fun LightingDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    remember { LightStore.init(context); true }
    val rulesMode by LightStore.rulesMode.collectAsState()
    if (rulesMode) RulesLightingDialog(onDismiss) else ShabbosLightingDialog(onDismiss)
}

@Composable
private fun RulesLightingDialog(onDismiss: () -> Unit) {
    val fullCfg by LightStore.config.collectAsState()
    val cfg = fullCfg.copy(devices = fullCfg.devices.filter { it.legacy })
    val others = fullCfg.devices.size - cfg.devices.size
    val report by LightSync.report.collectAsState()
    val busy by LightSync.busy.collectAsState()
    val log by LightStore.log.collectAsState()
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    ReturnWhenIdle(900) { onDismiss() }

    fun clearAll() {
        note = "Removing\u2026"
        val targets = cfg.devices
        scope.launch {
            LightStore.update { it.copy(enabled = false) }
            RuleSync.cancelPresets()
            val lines = ArrayList<String>()
            for (d in targets) {
                lines += try { LegacyTools.clearDevice(d) } catch (e: Exception) { "${d.name}: ${e.message ?: "failed"}" }
            }
            lines += "\"Keep the switches up to date\" is now off, so CamDeck won't write rules again. Turn it back on to write them."
            note = lines.joinToString("\n")
        }
    }

    // Rounded like the other dialogs and cards (it used to fill the screen with square corners).
    LightSheet(onDismiss) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Shabbos lighting", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("Close") }
            }
            RHint(
                "CamDeck writes the coming 7 days into each switch as one-time rules (plus any backup rules) and reads them back. " +
                    "It sets the brightness of the next ON while the light is off. It writes no rules from an hour before candle lighting until " +
                    "after Shabbos or Yom Tov. Testing phase: keep your Tapo Smart Actions until this has worked for a few weeks, then turn the matching ones off."
            )
            RCard("Status") {
                SwitchRow("Keep the switches up to date", "After every change here and every 3 hours.", cfg.enabled) { v ->
                    LightStore.update { it.copy(enabled = v) }
                    LightSync.requestSync()
                }
                val r = report
                if (r != null) {
                    Text(r.summary, color = if (r.ok) MaterialTheme.colorScheme.onSurface else Palette.Warn, style = MaterialTheme.typography.bodyMedium)
                    r.devices.values.forEach { d ->
                        val n = cfg.devices.firstOrNull { it.id == d.deviceId }?.name ?: d.deviceId
                        Text("\u2022 $n: ${d.message}", color = if (d.ok) MaterialTheme.colorScheme.onSurface else Palette.Warn, style = MaterialTheme.typography.bodyMedium)
                        d.planned.forEach { RHint(it, Modifier.padding(start = 16.dp)) }
                        d.notes.forEach { w -> RNote(w, warn = false, modifier = Modifier.padding(start = 16.dp)) }
                    }
                    r.notes.forEach { w -> RNote(w, warn = true) }
                } else if (LightStore.lastText().isNotBlank()) {
                    Text(LightStore.lastText(), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(enabled = !busy, onClick = { LightSync.launch { LightSync.runOnce() } }) {
                        Text(if (busy) "Writing\u2026" else "Write and check now")
                    }
                    OutlinedButton(enabled = !busy && cfg.devices.isNotEmpty(), onClick = { confirmClear = true }) {
                        Text("Remove CamDeck's rules from all switches")
                    }
                }
                if (note.isNotBlank()) RHint(note)
            }
            LightModeSection(true)
            LegacySwitchesSection(cfg, others)
            LightRulesSection(cfg)
            LightRulesPreviewSection(cfg)
            RCard("History") {
                if (log.isEmpty()) RHint("Nothing yet.")
                SelectionContainer {
                    Column {
                        log.asReversed().take(30).forEach {
                            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }
            Spacer(Modifier.padding(bottom = 24.dp))
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Remove CamDeck's rules from all switches?") },
            text = {
                Text(
                    "The lights will stop following CamDeck's rules, including Shabbos. \"Keep the switches up to date\" is turned off too, " +
                        "so nothing is written again until you turn it back on."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    clearAll()
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

// ------------------------------------------------------------------ pieces

@Composable
private fun RCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
        content()
    }
}

@Composable
private fun RHint(text: String, modifier: Modifier = Modifier) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = modifier)
}

/** A warning (a warning icon, in the warning color) or a note (an info icon) with its text. The icon says which it is. */
@Composable
private fun RNote(text: String, warn: Boolean, modifier: Modifier = Modifier) {
    val color = if (warn) Palette.Warn else MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier, verticalAlignment = Alignment.Top) {
        Icon(
            if (warn) Icons.Filled.Warning else Icons.Filled.Info, contentDescription = if (warn) "Warning" else "Note",
            tint = color, modifier = Modifier.padding(top = 2.dp).size(16.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(text, color = color, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

/** A Material 3 filter chip: a 48 dp touch area, a button role, and "selected" for TalkBack (it was bare clickable text, about 31 dp tall). */
@Composable
private fun RChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(label, maxLines = 1) }, modifier = Modifier.padding(end = 6.dp))
}
