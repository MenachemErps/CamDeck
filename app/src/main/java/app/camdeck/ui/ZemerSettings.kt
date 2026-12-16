@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.camdeck.AppState
import app.camdeck.data.Prefs
import app.camdeck.zemer.PinHash
import app.camdeck.zemer.ZemerLibrary
import app.camdeck.zemer.ZemerLock
import app.camdeck.zemer.ZemerPrefs
import app.camdeck.zemer.ZemerRemote

/**
 * Settings \u2192 Music \u2192 Zemer: switch it on, the Zemer PIN, the approved artists, and the options. These are in Settings (behind the Settings
 * PIN) and not in the music player on purpose: the player only holds what you use while listening.
 *
 * Dec 16: the connection line says "connected" with a check icon and "not connected" with a warning icon, each with a spoken label (it used the
 * characters \u2705 and \u274C, which look different on every tablet font and say nothing to TalkBack); the text uses the theme's type roles.
 */
@Composable
fun ZemerSettings() {
    val context = LocalContext.current
    remember { ZemerPrefs.load(); true }
    val cfg by ZemerPrefs.config.collectAsState()
    val st by ZemerRemote.state.collectAsState()
    val libStatus by ZemerLibrary.status.collectAsState()
    val songs by ZemerLibrary.tracks.collectAsState()
    val sync by ZemerLibrary.sync.collectAsState()
    val cs = MaterialTheme.colorScheme
    var newPin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var pinMsg by remember { mutableStateOf("") }
    var sure by remember { mutableStateOf(false) }

    SectionHeader(
        "Zemer",
        "Use the Zemer music app inside the music player. CamDeck is only a remote: Zemer plays and keeps its own approved-artist list; CamDeck adds its own PIN in front."
    )
    SettingsCard {
        SwitchRow(
            "Use Zemer in the music player",
            "Your approved artists appear in the Library like any other music, and a Zemer tab (behind the Zemer PIN) opens the rest. The Zemer app must be installed on this tablet.",
            cfg.enabled
        ) { v ->
            ZemerPrefs.update { it.copy(enabled = v) }
            if (v) ZemerRemote.retry(context) else ZemerRemote.disconnect()
        }
        if (cfg.enabled) {
            val link = st.link
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.Top) {
                when (link) {
                    ZemerRemote.Link.CONNECTED -> Icon(Icons.Filled.CheckCircle, contentDescription = "Connected", tint = Palette.Good, modifier = Modifier.padding(top = 2.dp).size(18.dp))
                    ZemerRemote.Link.CONNECTING -> {}
                    else -> Icon(Icons.Filled.Warning, contentDescription = "Not connected", tint = Palette.Warn, modifier = Modifier.padding(top = 2.dp).size(18.dp))
                }
                if (link != ZemerRemote.Link.CONNECTING) Spacer(Modifier.width(8.dp))
                Text(
                    when (link) {
                        ZemerRemote.Link.CONNECTED -> "Connected to Zemer. " + songs.size + " songs by approved artists in the Library" + if (sync.syncing) " (syncing\u2026)" else "."
                        ZemerRemote.Link.CONNECTING -> "Connecting\u2026"
                        else -> st.message.ifBlank { "Not connected." }
                    },
                    color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f)
                )
            }
            if (libStatus.isNotBlank()) Text(libStatus, color = Palette.Warn, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                OutlinedButton(onClick = { ZemerRemote.retry(context) }) { Text("Test the connection") }
                OutlinedButton(onClick = { ZemerLibrary.refreshNow() }, enabled = !sync.syncing && st.link == ZemerRemote.Link.CONNECTED) {
                    Text(if (sync.syncing) "Syncing\u2026" else "Sync now")
                }
            }
        }
        Hint(
            "The Zemer app itself stays on the tablet, and CamDeck can't lock it: anyone can still open it directly. This PIN guards Zemer from CamDeck, " +
                "and stops playback started here at songs of artists you haven't approved. Turn on \"guard everything\" below to also pause those when playback " +
                "was started in the Zemer app, while CamDeck is running."
        )
    }

    SectionHeader("Zemer PIN", "A different PIN from the Settings PIN. It unlocks all of Zemer in the player and lets you approve artists. 4 to 8 digits; only a scrambled copy is kept.")
    SettingsCard {
        Text(
            if (cfg.hasPin) "A Zemer PIN is set (${cfg.pinLength} digits)." else "No Zemer PIN yet, so nobody can unlock all of Zemer. Approved artists need none.",
            color = cs.onSurface, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp)
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
            OutlinedTextField(
                newPin, { newPin = it.filter(Char::isDigit).take(8); pinMsg = ""; AppState.touch() },
                label = { Text(if (cfg.hasPin) "New PIN" else "PIN") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                confirm, { confirm = it.filter(Char::isDigit).take(8); pinMsg = ""; AppState.touch() },
                label = { Text("Type it again") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth()
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                enabled = newPin.isNotEmpty(),
                onClick = {
                    pinMsg = when {
                        !PinHash.validPin(newPin) -> "Use 4 to 8 digits."
                        newPin != confirm -> "The two PINs don't match."
                        // setPin is false when the saved Zemer settings haven't been read yet; before, this still said "Saved."
                        ZemerPrefs.setPin(newPin) -> { newPin = ""; confirm = ""; "Saved." }
                        else -> "Not saved: the Zemer settings are still loading. Try again in a moment."
                    }
                }
            ) { Text(if (cfg.hasPin) "Change PIN" else "Set PIN") }
            if (cfg.hasPin) TextButton(onClick = {
                if (sure) {
                    ZemerPrefs.clearPin()
                    ZemerLock.lock()
                    sure = false
                    pinMsg = "PIN removed."
                } else sure = true
            }) { Text(if (sure) "Yes, remove the PIN" else "Remove PIN", color = Palette.Bad) }
        }
        if (pinMsg.isNotBlank()) Text(pinMsg, color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
        if (Prefs.current.pin.isBlank()) {
            Hint("There is no Settings PIN, so anyone can open Settings and change this one. Set a Settings PIN too (Settings \u2192 Always on).")
        }
    }

    SectionHeader("Artists that play without the PIN", "Add artists in the music player: Zemer tab, enter the Zemer PIN, then Search (or Artists) and press Approve. Remove them here or there.")
    SettingsCard {
        if (cfg.approved.isEmpty()) Hint("No artists approved yet.")
        cfg.approved.forEach { a ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(Bidi.ltrLine(a.name), color = cs.onSurface, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = { ZemerPrefs.unapprove(a.id) }) { Text("Remove", color = Palette.Bad) }
            }
            ThinDivider()
        }
        Hint(
            "A song plays without the PIN only when every artist on it is approved. A song with a guest artist you haven't approved is left out of " +
                "the Library and is skipped if it comes up in a queue. The Library lists the songs found in the Zemer app's library and in Zemer's search " +
                "for each approved artist (the first page of results), so a very large catalogue may be listed only in part."
        )
    }

    SectionHeader("Options")
    SettingsCard {
        SliderRow("Lock again after", cfg.relockMinutes, 1..60, 1, { "$it min" }) { v -> ZemerPrefs.update { it.copy(relockMinutes = v) } }
        Hint("Minutes without a touch after which the PIN-unlocked Zemer tab locks again. It also locks when the music player is closed.")
        SwitchRow(
            "Guard everything in Zemer",
            "Also pause songs of unapproved artists when playback was started in the Zemer app, while CamDeck is running and Zemer is not unlocked here.",
            cfg.guardAll
        ) { v -> ZemerPrefs.update { it.copy(guardAll = v) } }
        Hint("Shabbos and Yom Tov: Zemer stops and can't be started during the same lock as CamDeck's own music player (above).")
    }
}
