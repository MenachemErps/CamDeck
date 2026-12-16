package app.camdeck.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.camdeck.AppState
import app.camdeck.data.KeyVault
import app.camdeck.data.KeyVaultCrypto
import app.camdeck.data.SecretStatus
import app.camdeck.protect.ProtectPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

private const val MAX_FILE_BYTES = 1_000_000

/**
 * Settings \u2192 Backup \u2192 API key backup: the keys in one file locked with a passphrase, so they survive an uninstall or a
 * new tablet (the tablet's own lock on them doesn't). The file goes wherever the Android file picker is pointed: Downloads,
 * Drive, a USB stick. What is in it and how it is locked: docs/secrets.md.
 *
 * A warning line appears only when the tablet's key store couldn't lock a key (review SC-1); otherwise this card looks as before.
 *
 * Material 3 pass (Dec 16): "Forget them" asks first (it deletes the keys that couldn't be unlocked, and a restart or a key backup could
 * still have given them back), and the text uses the theme's type roles.
 */
@Composable
fun KeyVaultSettings() {
    val context = LocalContext.current
    remember { ProtectPrefs.init(context); true }
    val scope = rememberCoroutineScope()
    val locked by SecretStatus.unreadable.collectAsState()
    val notSaved by SecretStatus.notSaved.collectAsState()
    var pass by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<String?>(null) }
    var confirmForget by remember { mutableStateOf(false) }
    val count = remember(locked, message) { KeyVault.count() }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val text = pending
        pending = null
        if (uri == null || text == null) {
            message = "Cancelled. Nothing was saved."
        } else {
            scope.launch {
                message = try {
                    withContext(Dispatchers.IO) {
                        val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw IllegalStateException("no stream")
                        out.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                    }
                    "Key backup saved. Keep the passphrase: without it the file can't be opened."
                } catch (e: Exception) {
                    "Couldn't save the file (" + e.javaClass.simpleName + ")."
                }
            }
        }
    }

    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            message = "Cancelled."
        } else {
            scope.launch {
                busy = true
                message = "Unlocking\u2026"
                message = restoreFrom(context, uri, pass)
                busy = false
            }
        }
    }

    SectionHeader(
        "API key backup",
        "Your API keys are kept locked on this tablet. That lock goes when the app is uninstalled, so keep a backup file to put them back."
    )
    SettingsCard {
        if (notSaved > 0) {
            Text(
                "The tablet's key store couldn't lock a key just now, so it wasn't saved (it is never saved unlocked). It still works until " +
                    "the app restarts, and every change in Settings tries again. If this stays, restart the tablet, then save a key backup below.",
                color = Palette.Warn, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 4.dp)
            )
        }
        if (locked > 0) {
            Text(
                "$locked saved key(s) couldn't be unlocked on this tablet. They are kept as they are, in case this was only a hiccup: a restart tries again. " +
                    "After a reinstall or on a new tablet, restore your key backup below, or enter the keys again.",
                color = Palette.Warn, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 4.dp)
            )
            TextButton(onClick = { confirmForget = true }) { Text("Forget them") }
        }
        Text(
            if (count == 0) "No keys saved yet." else "$count key(s) would be saved: the AI keys, the Google weather key, the update token and the UniFi Protect key.",
            color = Palette.Text, style = MaterialTheme.typography.bodyLarge
        )
        OutlinedTextField(
            pass, { pass = it; AppState.touch() }, label = { Text("Passphrase (at least ${KeyVaultCrypto.MIN_PASSPHRASE} characters)") },
            singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
        )
        OutlinedTextField(
            again, { again = it; AppState.touch() }, label = { Text("Type it again (only needed to save)") },
            singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
        )
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = {
                    busy = true
                    message = "Locking the backup\u2026"
                    scope.launch {
                        val text = try {
                            withContext(Dispatchers.Default) { KeyVault.payload()?.let { KeyVaultCrypto.seal(it, pass) } }
                        } catch (e: Exception) {
                            busy = false
                            message = "Couldn't make the backup (" + e.javaClass.simpleName + ")."
                            return@launch
                        }
                        busy = false
                        if (text == null) {
                            message = "There are no keys to back up yet."
                        } else {
                            pending = text
                            message = null
                            // The picker is another screen: don't let the auto-return pull this one back while it is open.
                            AppState.suppressAutoReturn(5 * 60_000L)
                            try {
                                save.launch("CamDeck-keys.cdkeys")
                            } catch (e: Exception) {
                                pending = null
                                message = "Couldn't open the file picker (" + e.javaClass.simpleName + ")."
                            }
                        }
                    }
                },
                enabled = !busy && count > 0 && KeyVaultCrypto.validPassphrase(pass) && pass == again
            ) { Text("Save key backup\u2026") }
            OutlinedButton(
                onClick = {
                    AppState.suppressAutoReturn(5 * 60_000L)
                    try {
                        open.launch(arrayOf("*/*"))
                    } catch (e: Exception) {
                        message = "Couldn't open the file picker (" + e.javaClass.simpleName + ")."
                    }
                },
                enabled = !busy && pass.isNotEmpty()
            ) { Text("Restore from a backup\u2026") }
        }
        message?.let { Text(it, color = Palette.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
        Hint(
            "The file is locked with your passphrase. CamDeck can't recover a forgotten one, so write it down somewhere safe. " +
                "To restore, type the passphrase above first, then choose the file. Restoring only fills in keys that are in the file. " +
                "Camera logins are in the normal settings backup; the Kasa, CD ripper (which the Zemer NAS copy also uses), music share and Immich logins aren't in this file yet."
        )
    }
    if (confirmForget) {
        AlertDialog(
            onDismissRequest = { confirmForget = false },
            title = { Text("Forget $locked saved key(s)?") },
            text = {
                Text(
                    "They are deleted from this tablet and can't be brought back. If you have a key backup, restore it below instead; " +
                        "otherwise you will have to enter those keys again."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmForget = false
                    KeyVault.discardUnreadable()
                    message = "Forgot the keys that couldn't be unlocked."
                }) { Text("Forget") }
            },
            dismissButton = { TextButton(onClick = { confirmForget = false }) { Text("Keep them") } },
        )
    }
}

/** Reads the chosen file, unlocks it with [pass] and puts the keys back. The answer is for the screen. Never throws. */
private suspend fun restoreFrom(context: Context, uri: Uri, pass: String): String = withContext(Dispatchers.Default) {
    try {
        val bytes = context.contentResolver.openInputStream(uri)?.use { ins ->
            val buf = ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            var total = 0
            while (true) {
                val n = ins.read(chunk)
                if (n < 0) break
                total += n
                if (total > MAX_FILE_BYTES) return@use null
                buf.write(chunk, 0, n)
            }
            buf.toByteArray()
        } ?: return@withContext "Couldn't read that file."
        when (val r = KeyVaultCrypto.open(String(bytes, Charsets.UTF_8), pass)) {
            is KeyVaultCrypto.Result.NotAVault -> "That isn't a CamDeck key backup."
            is KeyVaultCrypto.Result.WrongPassphrase -> "Wrong passphrase, or the file is damaged."
            is KeyVaultCrypto.Result.Ok -> {
                val n = KeyVault.restore(r.payload)
                when {
                    n < 0 -> "That file opened, but it isn't a CamDeck key backup."
                    n == 0 -> "The file opened, but it had no keys to restore."
                    else -> "Restored $n key(s)."
                }
            }
        }
    } catch (e: Exception) {
        "Couldn't restore (" + e.javaClass.simpleName + ")."
    }
}
