@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import app.camdeck.rip.RipDest
import app.camdeck.rip.RipNas
import app.camdeck.rip.RipPrefs
import app.camdeck.rip.RipRunner
import kotlinx.coroutines.launch

/** Settings \u2192 Music \u2192 Rip CDs: where ripped music is saved, how discs are read, and the button that opens the Rip CDs screen. */
@Composable
fun RipSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    remember { RipPrefs.load(); RipRunner.resume(context); true }
    val dest by RipPrefs.dest.collectAsState()
    val cfg by RipPrefs.config.collectAsState()
    val jobs by RipRunner.jobs.collectAsState()
    var host by remember(dest) { mutableStateOf(dest.host) }
    var share by remember(dest) { mutableStateOf(dest.share) }
    var folder by remember(dest) { mutableStateOf(dest.folder) }
    var user by remember(dest) { mutableStateOf(dest.user) }
    var domain by remember(dest) { mutableStateOf(dest.domain) }
    var encrypt by remember(dest) { mutableStateOf(dest.encrypt) }
    var pw by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    val hasPw = remember(dest, result) { RipPrefs.hasPassword() }
    val cs = MaterialTheme.colorScheme
    fun draft() = RipDest(host.trim(), share.trim(), folder.trim(), user.trim(), domain.trim(), encrypt)
    fun touched() { result = ""; AppState.touch() }

    SectionHeader("Rip CDs", "Rip audio CDs from a USB CD drive to your network storage, in the background, with the names and the cover filled in.")
    SettingsCard {
        val working = jobs.count { it.stage.active }
        val waiting = jobs.count { it.needsAttention }
        Text(
            when {
                working > 0 -> "$working disc(s) in progress"
                waiting > 0 -> "$waiting disc(s) waiting for you to check the names"
                else -> "Nothing in progress"
            },
            color = cs.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)
        )
        Button(onClick = { open = true }, modifier = Modifier.padding(vertical = 8.dp)) { Text("Rip a CD") }
        Hint(
            "Take a photo of the case, put the disc in the drive and press Start. CamDeck rips it, finds the album (MusicBrainz first, " +
                "then your photo and the AI key from Settings \u2192 AI & API keys), and saves FLAC files to the network, even while the " +
                "camera display is showing or the screen is off."
        )
    }
    SectionHeader("Where ripped music is saved", "A separate login from the network music above, because this one has to be allowed to write.")
    SettingsCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 6.dp)) {
            OutlinedTextField(
                host, { host = it; touched() }, label = { Text("Server name or IP address") }, placeholder = { Text("192.168.1.20 or my-nas") },
                singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
            )
            OutlinedTextField(share, { share = it; touched() }, label = { Text("Share name") }, placeholder = { Text("Music") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(folder, { folder = it; touched() }, label = { Text("Folder inside the share (optional)") }, placeholder = { Text("Ripped CDs") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(user, { user = it; touched() }, label = { Text("Username (allowed to write)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                pw, { pw = it; touched() },
                label = { Text(if (hasPw) "Password (saved; type to change)" else "Password") },
                singleLine = true, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(domain, { domain = it; touched() }, label = { Text("Domain or workgroup (usually blank)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        SwitchRow(
            "Require encryption (SMB 3)",
            "Recommended. Turn off only for an old server on your own network; messages are still signed.",
            encrypt
        ) { v -> encrypt = v; touched() }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(vertical = 6.dp)) {
            OutlinedButton(
                enabled = !busy && draft().ready && (pw.isNotEmpty() || hasPw),
                onClick = {
                    val chars = if (pw.isNotEmpty()) pw.toCharArray() else RipPrefs.password()
                    if (chars == null) {
                        result = "The saved password can't be read. Type it again."
                    } else {
                        busy = true
                        result = "Connecting\u2026"
                        val d = draft()
                        scope.launch {
                            result = RipNas.test(d, chars)
                            busy = false
                        }
                    }
                }
            ) { Text("Test") }
            Button(
                enabled = !busy && draft().ready && (pw.isNotEmpty() || hasPw),
                onClick = {
                    RipPrefs.save(draft(), pw.toCharArray())
                    pw = ""
                    result = "Saved."
                }
            ) { Text("Save") }
        }
        if (result.isNotBlank()) Text(result, color = cs.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp))
        Hint(
            "Test connects, writes a tiny file and removes it, so a read-only login is caught here. The password is locked with the tablet's secure key " +
                "store and is never shown, logged, exported or backed up. Files are saved as Artist / Album (Year) / 01 - Title.flac, plus cover.jpg."
        )
    }
    SectionHeader("How discs are read")
    SettingsCard {
        SliderRow("Reading speed", cfg.speedX, 0..32, 1, { if (it == 0) "Fastest" else "${it}x" }) { v -> RipPrefs.saveConfig(cfg.copy(speedX = v)) }
        Hint("Slower is gentler and can read scratched discs better; 10x is a good start.")
        SwitchRow("Check for read errors (C2)", "Re-reads spots the drive flags as bad. Slower; some drives don't support it, and CamDeck turns it off by itself then.", cfg.useC2) { v ->
            RipPrefs.saveConfig(cfg.copy(useC2 = v))
        }
        SwitchRow("Open the tray when the disc is read", "So the next disc can go straight in.", cfg.ejectWhenDone) { v -> RipPrefs.saveConfig(cfg.copy(ejectWhenDone = v)) }
        SwitchRow("Use my photo as the cover if there is no official one", null, cfg.photoAsCover) { v -> RipPrefs.saveConfig(cfg.copy(photoAsCover = v)) }
        SliderRow("File size", cfg.flacLevel, 0..8, 1, { if (it <= 2) "Fast ($it)" else if (it >= 6) "Smallest ($it)" else "Balanced ($it)" }) { v -> RipPrefs.saveConfig(cfg.copy(flacLevel = v)) }
        Hint("Higher makes slightly smaller files but takes the tablet longer. The sound is identical at every level (FLAC is lossless).")
    }
    if (open) RipDialog { open = false }
}
