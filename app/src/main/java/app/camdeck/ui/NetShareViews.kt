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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.AppState
import app.camdeck.music.NetShare
import app.camdeck.music.NetShares
import kotlinx.coroutines.launch

/** Settings \u2192 Music \u2192 Network music: saved SMB shares and the add / edit form. Zemer's settings follow right after (the CD ripper has its own section). */
@Composable
fun NetShareSettings() {
    remember { NetShares.load(); true }
    val shares by NetShares.shares.collectAsState()
    val status by NetShares.status.collectAsState()
    var editing by remember { mutableStateOf<NetShare?>(null) }
    val cs = MaterialTheme.colorScheme
    SectionHeader("Network music", "Play music from a shared folder on a PC or NAS on your network (Windows file sharing / SMB).")
    SettingsCard {
        if (shares.isEmpty()) Hint("No network shares yet.")
        shares.sortedBy { it.label.lowercase() }.forEach { s ->
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(Bidi.ltrLine(s.label), color = cs.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Text(
                        Bidi.ltrLine(s.display) + "  \u00B7  " + (if (s.encrypt) "SMB 3, encrypted" else "signed, not encrypted") +
                            (if (!NetShares.hasPassword(s.id)) "  \u00B7  password needed" else ""),
                        color = cs.onSurfaceVariant, fontSize = 12.sp
                    )
                }
                TextButton(onClick = { editing = s }) { Text("Edit") }
            }
            ThinDivider()
        }
        if (status.isNotBlank()) Text(status, color = Palette.Warn, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
        Button(onClick = { editing = NetShare() }, modifier = Modifier.padding(vertical = 8.dp)) {
            Icon(Icons.Filled.Add, null)
            Spacer(Modifier.width(8.dp))
            Text("Add network share")
        }
        Hint("After adding one, tap Refresh in the music library. Folders inside the share are searched too (up to 5,000 files).")
        Hint(
            "Security: uses smbj, the open-source SMB library behind Material Files and SambaLite. Never uses the old SMB1; " +
                "every message is signed; with \"Require encryption\" only encrypted SMB 3 is allowed. The music player only reads files from " +
                "these shares and never changes anything on them (the CD ripper, in Settings \u2192 Rip CDs, has its own, separate login for saving). " +
                "Passwords are locked with the tablet's secure key store and are never " +
                "shown, logged, exported or backed up. Tip: give CamDeck its own read-only account on the PC or NAS."
        )
    }
    editing?.let { s -> NetShareDialog(s, isNew = shares.none { it.id == s.id }) { editing = null } }
    ZemerSettings()
}

@Composable
private fun NetShareDialog(initial: NetShare, isNew: Boolean, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var s by remember { mutableStateOf(initial) }
    var pw by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val saved = !isNew && NetShares.hasPassword(initial.id)
    fun edit(f: (NetShare) -> NetShare) {
        s = f(s)
        result = null
        AppState.touch()
    }
    val canSave = s.host.isNotBlank() && s.share.isNotBlank() && s.user.isNotBlank() && (pw.isNotEmpty() || saved)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "Add network share" else "Edit network share") },
        text = {
            Column(Modifier.trackTouches().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(s.name, { v -> edit { it.copy(name = v) } }, label = { Text("Name (shown in the library)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    s.host, { v -> edit { it.copy(host = v.trim()) } }, label = { Text("Server name or IP address") },
                    placeholder = { Text("192.168.1.20 or my-nas") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                )
                OutlinedTextField(s.share, { v -> edit { it.copy(share = v) } }, label = { Text("Share name") }, placeholder = { Text("Music") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(s.folder, { v -> edit { it.copy(folder = v) } }, label = { Text("Folder inside the share (optional)") }, placeholder = { Text("Nigunim/Shabbos") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(s.user, { v -> edit { it.copy(user = v.trim()) } }, label = { Text("Username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    pw, { v -> pw = v; result = null; AppState.touch() },
                    label = { Text(if (saved) "Password (saved; type to change)" else "Password") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(s.domain, { v -> edit { it.copy(domain = v.trim()) } }, label = { Text("Domain or workgroup (usually blank)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                SwitchRow(
                    "Require encryption (SMB 3)",
                    "Recommended. Windows 8 / Server 2012 and newer, current Samba, Synology and QNAP support it. Turn off only for an old server on your own network; messages are still signed.",
                    s.encrypt
                ) { v -> edit { it.copy(encrypt = v) } }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        onClick = {
                            busy = true
                            result = "Connecting\u2026"
                            val chars = pw.toCharArray()
                            scope.launch {
                                result = NetShares.test(s, chars)
                                chars.fill('\u0000')
                                busy = false
                            }
                        },
                        enabled = !busy && s.host.isNotBlank() && s.share.isNotBlank() && s.user.isNotBlank()
                    ) { Text("Test") }
                }
                result?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp) }
                if (confirmDelete) {
                    Text("Remove this share and its saved password? Nothing on the server is touched.", color = Palette.Warn, fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                NetShares.save(s, pw.toCharArray())
                pw = ""
                onDismiss()
            }, enabled = canSave && !busy) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (!isNew) TextButton(onClick = {
                    if (confirmDelete) {
                        NetShares.remove(initial.id)
                        onDismiss()
                    } else confirmDelete = true
                }) { Text(if (confirmDelete) "Yes, remove" else "Remove", color = Palette.Bad) }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}
