@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.AppState
import app.camdeck.data.AiBackup
import app.camdeck.data.AiKeys
import app.camdeck.data.AiRoute
import app.camdeck.data.AiUsage
import app.camdeck.data.AppSettings
import app.camdeck.data.ExtraPrefs
import app.camdeck.data.Prefs
import app.camdeck.data.VisionProvider
import app.camdeck.info.InviteScanner
import app.camdeck.info.TorahBits
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/**
 * Settings -> AI & API keys: everything that uses an AI service in one place.
 *  1. The main service (provider, model, key) - the same settings the invitation scanner always used.
 *  2. Backup keys, tried in order when the main one fails.
 *  3. Limits on invitation scans.
 *
 * Dec 16: deleting a backup key asks first (it was one tap, and a key can't be shown again to copy it back); the move and edit buttons of
 * each backup say which one they are for TalkBack (they all said just "Move up", "Move down" and "Edit").
 */
@Composable
fun AiSettingsSection(s: AppSettings) {
    SectionHeader(
        "AI & API keys",
        "Used by the invitation scanner, the fact of the day and the Friday vort. Keys stay on this tablet: never shown again, never written to the log, and left out of backups and settings exports."
    )
    InviteScannerSettings(s)
    AiBackupsSettings(s)
    AiLimitsSettings()
}

@Composable
private fun AiBackupsSettings(s: AppSettings) {
    val backups by AiKeys.backups.collectAsState()
    val restTick by AiKeys.restTick.collectAsState()
    var editing by remember { mutableStateOf<AiBackup?>(null) }

    SectionHeader(
        "Backup keys",
        "Tried in order when the main service fails: out of credits, quota used up, key refused, server down or an answer that can't be read. A backup can be a second key for the same service or a different service."
    )
    SettingsCard {
        val main = remember(s, restTick) { AiKeys.routes(s).firstOrNull { it.name == "Main" } }
        if (main == null) {
            Hint(if (backups.isEmpty()) "No main key and no backups yet." else "No main key: the first backup is used first.")
        } else {
            val rest = remember(main, restTick) { AiKeys.restingFor(main) }
            Text(
                "Main: ${main.provider.label} \u00B7 ${main.modelOrDefault}" + if (rest != null) "  \u00B7  resting: $rest" else "",
                color = if (rest != null) Palette.Warn else Palette.TextDim, fontSize = 13.sp
            )
        }
        if (backups.isNotEmpty()) ThinDivider()
        backups.forEachIndexed { i, b ->
            if (i > 0) ThinDivider()
            val route = AiRoute("Backup ${i + 1}", b.provider, b.model, b.key)
            val rest = remember(b, restTick) { AiKeys.restingFor(route) }
            val who = "backup ${i + 1}, ${b.provider.label}"
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "${i + 1}. ${b.provider.label}" + if (!b.enabled) "  (off)" else "",
                        color = if (b.enabled) Palette.Text else Palette.TextDim, fontSize = 16.sp, fontWeight = FontWeight.Medium
                    )
                    Text("Model: ${route.modelOrDefault} \u00B7 key ${AiKeys.mask(b.key)}", color = Palette.TextDim, fontSize = 12.sp)
                    if (rest != null) Text("Resting: $rest", color = Palette.Warn, fontSize = 12.sp)
                }
                IconButton(onClick = { AiKeys.move(b.id, -1) }, enabled = i > 0) {
                    Icon(Icons.Filled.KeyboardArrowUp, "Move $who up", tint = Palette.TextDim)
                }
                IconButton(onClick = { AiKeys.move(b.id, 1) }, enabled = i < backups.size - 1) {
                    Icon(Icons.Filled.KeyboardArrowDown, "Move $who down", tint = Palette.TextDim)
                }
                IconButton(onClick = { editing = b }) { Icon(Icons.Filled.Edit, "Edit $who", tint = Palette.Accent) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
            Button(onClick = { editing = AiBackup() }, enabled = backups.size < AiKeys.MAX) {
                Icon(Icons.Filled.Add, null)
                Spacer(Modifier.width(8.dp))
                Text("Add backup")
            }
            val anyRest = remember(restTick) { AiKeys.anyResting() }
            if (anyRest) OutlinedButton(onClick = { AiKeys.clearRests() }) { Text("Use all keys again now") }
        }
        Hint(
            "A key that runs out of credits rests for 6 hours, a used-up quota for 1 hour, a refused key for 30 minutes and a busy " +
                "or broken server for a minute or two, so later requests skip straight to the next key. The last key is always tried."
        )
    }
    editing?.let { b -> AiBackupDialog(b, isNew = backups.none { it.id == b.id }) { editing = null } }
}

@Composable
private fun AiBackupDialog(initial: AiBackup, isNew: Boolean, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var provider by remember { mutableStateOf(initial.provider) }
    var model by remember { mutableStateOf(initial.model) }
    var keyDraft by remember { mutableStateOf("") }
    var enabled by remember { mutableStateOf(initial.enabled) }
    var test by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    // A saved key belongs to its service: switching the service needs a new key.
    val keepOld = !isNew && provider == initial.provider
    val key = keyDraft.ifBlank { if (keepOld) initial.key else "" }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "Add a backup key" else "Edit backup key") },
        text = {
            Column(Modifier.trackTouches().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceRow("Service", VisionProvider.entries.map { it to it.label }, provider) { v -> provider = v; test = null }
                OutlinedTextField(
                    keyDraft, { keyDraft = it.trim(); test = null; AppState.touch() },
                    label = { Text(if (keepOld) "New API key (blank = keep ${AiKeys.mask(initial.key)})" else "API key") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    model, { model = it.trim(); AppState.touch() },
                    label = { Text("Model (blank = ${provider.defaultModel})") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                Hint("Pick a model that can read photos, or invitation scans will fail on this backup. On OpenRouter, models ending in :free cost nothing but are often busy.")
                SwitchRow("Use this backup", null, enabled) { v -> enabled = v }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(enabled = key.isNotBlank() && !testing, onClick = {
                        testing = true
                        test = "Testing\u2026"
                        scope.launch {
                            test = try {
                                val n = InviteScanner.listModels(AiRoute("Backup", provider, model, key).applyTo(Prefs.current)).size
                                if (provider == VisionProvider.OPENROUTER) "\u2705 Reached OpenRouter ($n models). Its list is public, so the key itself is checked on the first real request."
                                else "\u2705 The key works ($n models)."
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                "\u274C " + (e.message ?: "The test failed.")
                            }
                            testing = false
                        }
                    }) { Text("Test key") }
                    Spacer(Modifier.width(12.dp))
                    test?.let { Text(it, color = Palette.TextDim, fontSize = 13.sp) }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                AiKeys.save(AiBackup(initial.id, provider, model, key, enabled))
                onDismiss()
            }, enabled = key.isNotBlank()) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (!isNew) TextButton(onClick = { confirmDelete = true }) {
                    Icon(Icons.Filled.Delete, null, tint = Palette.Bad)
                    Text(" Delete", color = Palette.Bad)
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this backup key?") },
            text = {
                Text(
                    "The ${initial.provider.label} key ${AiKeys.mask(initial.key)} is deleted from this tablet. A saved key can't be shown again, " +
                        "so keep it somewhere safe (or a key backup in Settings \u2192 Backup) if you may want it back."
                )
            },
            confirmButton = { TextButton(onClick = { confirmDelete = false; AiKeys.remove(initial.id); onDismiss() }) { Text("Delete", color = Palette.Bad) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Keep it") } },
        )
    }
}

@Composable
private fun AiLimitsSettings() {
    val x = ExtraPrefs.current
    val tick by AiUsage.tick.collectAsState()
    val today = remember(tick) { AiUsage.scansToday() }
    val month = remember(tick) { AiUsage.scansThisMonth() }
    val blocked = remember(tick, x) { AiUsage.blockedReason() }

    SectionHeader(
        "Limits",
        "Caps how many invitations can be scanned, so a paid key can't run up a bill. A scan counts once when an AI service answers it, even if it needed a backup; scans that fail everywhere don't count."
    )
    SettingsCard {
        SliderRow("Invitation scans per day", x.inviteDailyLimit, 0..50, 1, { if (it == 0) "No limit" else "$it" }) { v ->
            ExtraPrefs.update { it.copy(inviteDailyLimit = v) }
        }
        SliderRow("Invitation scans per month", x.inviteMonthlyLimit, 0..300, 5, { if (it == 0) "No limit" else "$it" }) { v ->
            ExtraPrefs.update { it.copy(inviteMonthlyLimit = v) }
        }
        Text("Used: $today today \u00B7 $month this month", color = Palette.Text, fontSize = 15.sp, modifier = Modifier.padding(top = 4.dp))
        if (blocked != null) Text(blocked, color = Palette.Warn, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(vertical = 6.dp)) {
            OutlinedButton(onClick = { AiUsage.resetToday() }, enabled = today > 0) { Text("Reset today") }
            OutlinedButton(onClick = { AiUsage.resetMonth() }, enabled = month > 0) { Text("Reset this month") }
        }
        ThinDivider()
        Hint("The fact of the day and the Friday vort have their own limit of ${TorahBits.DAILY_LIMIT} new requests each per day (Settings \u2192 Zmanim).")
    }
}
