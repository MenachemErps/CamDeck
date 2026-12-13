package app.camdeck.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.AppState
import app.camdeck.data.AppSettings
import app.camdeck.protect.ProtectEvents
import app.camdeck.protect.ProtectPrefs
import app.camdeck.protect.StripSide
import kotlinx.coroutines.launch

/** Settings \u2192 Cameras \u2192 UniFi detections, then the small second camera. Everything is optional and off by default. */
@Composable
fun ProtectEventsSettings(s: AppSettings) {
    val context = LocalContext.current
    remember { ProtectPrefs.init(context) }
    val cfg by ProtectPrefs.config.collectAsState()
    val status by ProtectEvents.status.collectAsState()
    val cams by ProtectEvents.cameras.collectAsState()
    val scope = rememberCoroutineScope()
    var hostDraft by remember(cfg.host) { mutableStateOf(cfg.host) }
    var keyDraft by remember { mutableStateOf("") }
    var testResult by remember { mutableStateOf<String?>(null) }
    SectionHeader("UniFi detections", "Optional. Shows recent detections from UniFi Protect in a strip beside the camera, like the Protect app.")
    SettingsCard {
        SwitchRow("Show UniFi detections", "Off: CamDeck doesn't connect to UniFi Protect at all.", cfg.enabled) { v ->
            ProtectPrefs.update { it.copy(enabled = v) }
        }
        if (cfg.enabled) {
            ThinDivider()
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(hostDraft, { hostDraft = it.trim(); AppState.touch() }, label = { Text("Console address (for example 192.168.1.1)") },
                    singleLine = true, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                Spacer(Modifier.width(10.dp))
                Button(onClick = { ProtectPrefs.update { it.copy(host = hostDraft) } }, enabled = hostDraft != cfg.host) { Text("Save") }
            }
            Text(if (cfg.apiKey.isBlank()) "API key: not set" else "API key: saved", color = Palette.Text, fontSize = 15.sp,
                modifier = Modifier.padding(top = 8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(keyDraft, { keyDraft = it.trim(); AppState.touch() }, label = { Text("Protect API key") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.weight(1f))
                Spacer(Modifier.width(10.dp))
                Button(onClick = { ProtectPrefs.update { it.copy(apiKey = keyDraft) }; keyDraft = "" }, enabled = keyDraft.isNotBlank()) { Text("Save") }
                if (cfg.apiKey.isNotBlank()) {
                    Spacer(Modifier.width(6.dp))
                    TextButton(onClick = { ProtectPrefs.update { it.copy(apiKey = "") } }) { Text("Remove") }
                }
            }
            Hint("Create a local API key on your UniFi console and paste it here. It stays on this tablet and isn't included in settings exports.")
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = {
                    testResult = "Testing\u2026"
                    scope.launch { testResult = ProtectEvents.test(ProtectPrefs.config.value) }
                }) { Text("Test connection") }
                Spacer(Modifier.width(12.dp))
                testResult?.let { Text(it, color = Palette.TextDim, fontSize = 13.sp) }
            }
            if (cfg.ready) Hint("Live status: $status")
            ThinDivider()
            SwitchRow("People only", "Off: also vehicles, animals, packages, doorbell rings and plain motion.", cfg.peopleOnly) { v ->
                ProtectPrefs.update { it.copy(peopleOnly = v) }
            }
            ChoiceRow("Strip on the", listOf(StripSide.LEFT to "Left", StripSide.RIGHT to "Right"), cfg.side) { v ->
                ProtectPrefs.update { it.copy(side = v) }
            }
            SliderRow("Keep each detection for", cfg.keepMinutes, 10..240, 10, { if (it % 60 == 0) "${it / 60} h" else "$it min" }) { v ->
                ProtectPrefs.update { it.copy(keepMinutes = v) }
            }
            SliderRow("Most shown at once", cfg.maxShown, 2..8, 1) { v -> ProtectPrefs.update { it.copy(maxShown = v) } }
            SwitchRow("Accept the console's own certificate", "UniFi consoles use a self-signed certificate. Turn off only if yours has a trusted one.", cfg.trustSelfSigned) { v ->
                ProtectPrefs.update { it.copy(trustSelfSigned = v) }
            }
            if (s.cameras.isNotEmpty()) {
                ThinDivider()
                if (cams.isEmpty()) {
                    Hint("Test the connection to choose which Protect camera goes with each CamDeck camera. Until then, each camera shows detections from all cameras.")
                } else {
                    val options = listOf("*" to "All cameras", "" to "None") + cams.entries.sortedBy { it.value }.map { it.key to it.value }
                    s.cameras.forEach { c ->
                        ChoiceRow("Detections on ${c.name}", options, cfg.linkFor(c.id)) { v ->
                            ProtectPrefs.update { it.copy(links = it.links + (c.id to v)) }
                        }
                    }
                }
            }
            Hint("If the console can't be reached, the strip just stays empty and it tries again later. The video isn't affected.")
        }
    }
    PipSettings(s)
}
