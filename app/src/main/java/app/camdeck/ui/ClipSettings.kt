package app.camdeck.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.AppState
import app.camdeck.protect.ClipPrefs
import app.camdeck.protect.ProtectClips
import app.camdeck.protect.ProtectPrefs
import kotlinx.coroutines.launch

/**
 * Settings \u2192 Cameras \u2192 Detections \u2192 Video clips: the "Watch video" button in the big picture of a UniFi detection. Off by default.
 * Rules and limits are in [app.camdeck.protect.ClipRules]; how it works is in docs/clips.md.
 */
@Composable
fun ClipSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    remember { ClipPrefs.load(); ProtectPrefs.init(context); true }
    val on by ClipPrefs.on.collectAsState()
    val sec by ClipPrefs.seconds.collectAsState()
    val saved by ClipPrefs.login.collectAsState()
    val passHeld by ClipPrefs.passHeld.collectAsState()
    val protectCfg by ProtectPrefs.config.collectAsState()
    val matched = saved?.matches(protectCfg) == true
    var userDraft by remember(saved, protectCfg.host, protectCfg.trustSelfSigned) { mutableStateOf(saved?.user.orEmpty()) }
    var passDraft by remember(saved, protectCfg.host, protectCfg.trustSelfSigned) { mutableStateOf("") }
    var loginResult by remember(protectCfg.host, protectCfg.trustSelfSigned) { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    // A saved password can only be reused for the same console and username.
    val password = passDraft.ifEmpty { saved?.takeIf { matched && it.user == userDraft.trim() }?.password.orEmpty() }
    val valid = userDraft.isNotBlank() && password.isNotEmpty() && protectCfg.host.isNotBlank()

    SwitchRow(
        "Watch the video of a UniFi detection",
        "Adds a Watch video button to the big picture of a UniFi detection. The recording is fetched from the console only when you tap it, and deleted when the picture closes.",
        on
    ) { v ->
        ClipPrefs.setOn(v)
        if (!v) ProtectClips.wipe(context)
    }
    if (on) {
        ChoiceRow(
            "Clip length",
            listOf(10 to "10 s", 20 to "20 s", 30 to "30 s", 60 to "60 s"),
            sec
        ) { v -> ClipPrefs.setSeconds(v) }
        ThinDivider()
        Text(
            when {
                passHeld -> "Local user: password saved, but this tablet couldn't unlock it."
                saved != null && !matched -> "Local user: saved for another console or certificate setting. Re-enter the password."
                saved != null -> "Local user: saved (${saved?.user})"
                else -> "Local user: not set (CamDeck will try the API key)"
            },
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 15.sp,
            modifier = Modifier.padding(top = 8.dp)
        )
        if (protectCfg.trustSelfSigned) Hint("Certificate checks are disabled by your UniFi settings. Only enter a dedicated local user's password on a trusted network, or turn off that option and use a trusted certificate.")
        OutlinedTextField(
            userDraft,
            { userDraft = it; loginResult = null; AppState.touch() },
            label = { Text("UniFi local username") },
            singleLine = true, enabled = !testing,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
        )
        OutlinedTextField(
            passDraft,
            { passDraft = it; loginResult = null; AppState.touch() },
            label = { Text("UniFi local password") },
            singleLine = true, enabled = !testing,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
            Button(
                onClick = {
                    if (ClipPrefs.setLocalCredentials(protectCfg, userDraft, password)) {
                        passDraft = ""
                        loginResult = "Local user saved."
                    } else loginResult = "Couldn't securely save the login. The previous credentials were kept."
                },
                enabled = valid && !testing
            ) { Text("Save") }
            if (saved != null || passHeld) {
                Spacer(Modifier.width(6.dp))
                TextButton(enabled = !testing, onClick = {
                    if (ClipPrefs.clearLocalCredentials()) {
                        userDraft = ""
                        passDraft = ""
                        loginResult = "Local user removed."
                    } else loginResult = "Couldn't remove the saved login."
                }) { Text("Remove") }
            }
            Spacer(Modifier.width(6.dp))
            OutlinedButton(
                onClick = {
                    val testUser = userDraft
                    val testPass = password
                    testing = true
                    loginResult = "Testing…"
                    scope.launch {
                        try { loginResult = ProtectClips.testLocalLogin(protectCfg, testUser, testPass) }
                        finally { testing = false }
                    }
                },
                enabled = valid && !testing
            ) { Text("Test login") }
        }
        loginResult?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp) }
        Hint("Some consoles require a local Protect user for the undocumented video export endpoint. Use a dedicated account with only the recording permissions needed. The login is encrypted on this tablet and scoped to this console. A successful login test doesn't guarantee export permission.")

    }
    Hint(
        "The clip starts 3 seconds before the detection. The tablet waits a few seconds after the end for the console to finish the recording, then downloads it " +
            "(one at a time, at most 80 MB, and only while the tablet has free space to spare). Clips are never kept: they are deleted when the picture closes, " +
            "anything older than 10 minutes is swept every minute, and all of them are deleted when the app starts. This uses a part of UniFi that is not in its " +
            "documented API; if the console refuses the credentials for it, the picture says so and CamDeck stops asking after three tries."
    )
}
