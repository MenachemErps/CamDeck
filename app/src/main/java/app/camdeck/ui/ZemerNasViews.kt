package app.camdeck.ui

import android.app.Activity
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import app.camdeck.AppState
import app.camdeck.music.ZemerNasCopy
import app.camdeck.rip.RipDest
import app.camdeck.rip.RipNas
import app.camdeck.rip.RipPrefs
import app.camdeck.util.EventLog
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Material 3 pass (Dec 16): the status lines use the theme's type roles (bodyMedium, bodySmall) instead of fixed 13 / 12 sp, counts say
// "1 song" / "2 songs" instead of "song(s)", and the line next to Copy now takes the space left, so a long date no longer squeezes the button.
//
// Dec 16: "Check the NAS for missing songs" ([ZemerNasCopy.recheckNas]): CamDeck remembers which songs it copied and never asked the NAS
// again, so files removed from the NAS by hand still counted as copied. The button asks the NAS and forgets the songs that are gone.
//
// Dec 16: with Convert to MP3 on, a song that can't be made into an MP3 is no longer copied as Ogg. It waits on the tablet, the card says how
// many, and "Try them again" tries them once more. "Copy the Ogg when a song can't be made into an MP3" brings the old behaviour back.
//
// Dec 16: "Add covers to MP3s that have none" ([ZemerNasCopy.addMissingCovers]): an MP3 made while no picture could be found for its album
// has none inside it. The button, after a question, adds the picture to those whose album has one now.

/** "1 song" / "3 songs". */
private fun count(n: Int, one: String, many: String): String = "$n " + if (n == 1) one else many

/**
 * Settings \u2192 Music \u2192 Zemer downloads to the NAS ([ZemerNasCopy]). Off by default. The NAS login is the same saved login the CD ripper
 * writes with (one that is allowed to write), editable here too because the ripper's own page is hidden while it is paused.
 *
 * Removing songs from the tablet after they are copied is a second switch, off by default. Android doesn't let one app delete another
 * app's files quietly, so CamDeck asks Android, and Android shows its own box to confirm, once for the whole batch. Only songs whose NAS
 * copy was read back and matched, that are unchanged on the tablet, and that the NAS still has at the right size are offered (the
 * count is [ZemerNasCopy.Status.deletable], which leaves out songs copied with Quick check).
 *
 * Recopy as MP3: songs copied before Convert to MP3 was on are on the NAS as Ogg. The button redoes the ones still on the tablet as
 * MP3s ([ZemerNasCopy.recopyAsMp3]); a box asks first whether the old Ogg files should be removed from the NAS or kept.
 *
 * Quick check (with Convert to MP3 on, off by default): MP3s aren't read back from the NAS after they are written.
 */
@Composable
fun ZemerNasSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    remember { ZemerNasCopy.load(); RipPrefs.load(); ZemerNasCopy.refreshCounts(context); true }
    val cfg by ZemerNasCopy.config.collectAsState()
    val st by ZemerNasCopy.status.collectAsState()
    val dest by RipPrefs.dest.collectAsState()
    val cs = MaterialTheme.colorScheme
    val note = MaterialTheme.typography.bodyMedium
    var editLogin by remember { mutableStateOf(false) }
    var deleteMsg by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var pendingCount by remember { mutableIntStateOf(0) }
    // Check the NAS for missing songs: what it found, and whether it is asking right now.
    var recheckMsg by remember { mutableStateOf("") }
    var rechecking by remember { mutableStateOf(false) }
    var refreshingDownloads by remember { mutableStateOf(false) }
    var refreshDownloadsMsg by remember { mutableStateOf("") }
    // Add covers to MP3s that have none: the question first, whether it is running, and what it did.
    var askCovers by remember { mutableStateOf(false) }
    var addingCovers by remember { mutableStateOf(false) }
    var coversMsg by remember { mutableStateOf("") }
    // After Copy now with removal on: ask Android once, when the copy finishes.
    var askAfterCopy by remember { mutableStateOf(false) }
    var askRecopy by remember { mutableStateOf(false) }
    val deleteLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) {
            ZemerNasCopy.afterDelete(context, pendingCount)
            deleteMsg = ""
        } else {
            deleteMsg = "Nothing was removed."
        }
    }
    val canDelete = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    fun askToDelete() {
        if (!canDelete || checking) return
        checking = true
        deleteMsg = "Checking the NAS copies\u2026"
        scope.launch {
            try {
                val uris: List<Uri> = ZemerNasCopy.deletable(context)
                if (uris.isEmpty()) {
                    deleteMsg = "Nothing to remove yet: no song has a copy on the NAS that was read back and matched."
                } else {
                    pendingCount = uris.size
                    val pi = MediaStore.createDeleteRequest(context.contentResolver, uris)
                    deleteLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                    deleteMsg = ""
                }
            } catch (e: Exception) {
                deleteMsg = "Couldn't ask Android to remove them (" + e.javaClass.simpleName + ")."
                EventLog.log("ZemerNAS", "Delete request failed: " + e.javaClass.simpleName)
            } finally {
                checking = false
            }
        }
    }
    fun recheck() {
        if (rechecking) return
        rechecking = true
        recheckMsg = "Asking the NAS\u2026"
        AppState.touch()
        scope.launch {
            try {
                recheckMsg = ZemerNasCopy.recheckNas(context)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                recheckMsg = "Couldn't check the NAS (" + e.javaClass.simpleName + ")."
                EventLog.log("ZemerNAS", "NAS recheck failed: " + e.javaClass.simpleName)
            } finally {
                rechecking = false
            }
        }
    }
    fun refreshDownloads() {
        if (refreshingDownloads || st.running) return
        refreshingDownloads = true
        refreshDownloadsMsg = "Checking Zemer downloads\u2026"
        AppState.touch()
        scope.launch {
            try {
                refreshDownloadsMsg = ZemerNasCopy.refreshDownloads(context)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                refreshDownloadsMsg = "Couldn't refresh Zemer downloads (" + e.javaClass.simpleName + ")."
                EventLog.log("ZemerNAS", "Download refresh failed: " + e.javaClass.simpleName)
            } finally {
                refreshingDownloads = false
            }
        }
    }
    fun addCovers() {
        if (addingCovers) return
        askCovers = false
        addingCovers = true
        coversMsg = "Looking at the MP3s on the NAS\u2026"
        AppState.touch()
        scope.launch {
            try {
                coversMsg = ZemerNasCopy.addMissingCovers(context)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                coversMsg = "Couldn't add covers (" + e.javaClass.simpleName + "). No file was changed."
                EventLog.log("ZemerNAS", "Adding covers failed: " + e.javaClass.simpleName)
            } finally {
                addingCovers = false
            }
        }
    }
    LaunchedEffect(st.running, askAfterCopy) {
        if (askAfterCopy && !st.running) {
            askAfterCopy = false
            if (cfg.deleteAfter && st.deletable > 0) askToDelete()
        }
    }
    fun startRecopy(dropOld: Boolean) {
        askRecopy = false
        AppState.touch()
        ZemerNasCopy.recopyAsMp3(context, dropOld)
    }
    if (askRecopy) {
        AlertDialog(
            onDismissRequest = { askRecopy = false },
            title = { Text("Recopy as MP3") },
            text = {
                Text(
                    "${count(st.ogg, "song is", "songs are")} on the NAS as Ogg files. Each one is made into a 256 kbps MP3 with its tags and cover, and " +
                        "copied into its album folder. Songs already removed from the tablet can't be redone. It starts now and " +
                        "carries on in the background.\n\nRemove the old Ogg files from the NAS once each MP3 is checked? An Ogg file " +
                        "is only removed when it is still exactly the file that was copied, and never when Quick check is on. Keeping " +
                        "them means each of these songs is on the NAS twice."
                )
            },
            confirmButton = { TextButton(onClick = { startRecopy(dropOld = true) }) { Text("Remove Ogg") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { askRecopy = false }) { Text("Cancel") }
                    TextButton(onClick = { startRecopy(dropOld = false) }) { Text("Keep Ogg") }
                }
            },
        )
    }
    if (askCovers) {
        AlertDialog(
            onDismissRequest = { askCovers = false },
            title = { Text("Add covers to MP3s?") },
            text = {
                Text(
                    "Some MP3s were made while no picture could be found for their album, so they have none inside. CamDeck looks at each MP3 it made. " +
                        "For one with no picture whose album has one now, it writes a new copy with the picture added, reads that copy back from the NAS " +
                        "and compares its sound with the original's, byte for byte. Only if they match does the new copy replace the original, in one step. " +
                        "Anything else is left exactly as it is.\n\nOnly the MP3s that need a cover are read and written, so it can take a while on Wi-Fi, " +
                        "and it stops at Shabbos. It won't run while a copy is running."
                )
            },
            confirmButton = { TextButton(onClick = { addCovers() }) { Text("Start") } },
            dismissButton = { TextButton(onClick = { askCovers = false }) { Text("Cancel") } },
        )
    }

    SectionHeader(
        "Zemer downloads to the NAS",
        "Optional. Copies the songs Zemer downloaded on this tablet to your NAS, one album folder each with its cover, and checks every copy."
    )
    SettingsCard {
        SwitchRow("Copy Zemer downloads to the NAS", "Every 6 hours, and when you tap Copy now. Off: nothing is copied.", cfg.on) { v ->
            ZemerNasCopy.update { it.copy(on = v) }
            if (v) ZemerNasCopy.start(context)
        }
        Text(
            if (dest.ready) "NAS: " + dest.display + (if (cfg.folder.isNotBlank()) "\\" + cfg.folder else "") else "NAS: no login set yet",
            color = cs.onSurfaceVariant, style = note, modifier = Modifier.padding(top = 4.dp)
        )
        TextButton(onClick = { editLogin = !editLogin; AppState.touch() }) { Text(if (editLogin) "Hide the NAS login" else "Set the NAS login") }
        if (editLogin) NasLoginFields(dest)
        if (cfg.on) {
            var folder by remember(cfg.folder) { mutableStateOf(cfg.folder) }
            OutlinedTextField(
                folder, { folder = it; AppState.touch() }, label = { Text("Folder for Zemer music on the NAS") }, placeholder = { Text("Zemer") },
                singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
            )
            if (folder.trim() != cfg.folder) {
                TextButton(onClick = { ZemerNasCopy.update { it.copy(folder = RipDest.cleanPath(folder).ifBlank { "Zemer" }) } }) { Text("Save folder") }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                Button(enabled = !st.running && dest.ready, onClick = {
                    if (ZemerNasCopy.runNow(context) != null && cfg.deleteAfter) askAfterCopy = true
                }) { Text(if (st.running) "Copying\u2026" else "Copy now") }
                val last = if (st.lastRun > 0) SimpleDateFormat("MMM d, h:mm a", Locale.US).format(Date(st.lastRun)) else ""
                Text(
                    "${st.copied} of ${st.onTablet} on the NAS" + if (last.isNotEmpty()) " \u00B7 last $last" else "",
                    color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f)
                )
            }
            OutlinedButton(enabled = !st.running && !refreshingDownloads, onClick = { refreshDownloads() }) {
                Text(if (refreshingDownloads) "Refreshing\u2026" else "Refresh Zemer downloads")
            }
            if (refreshDownloadsMsg.isNotBlank()) Text(refreshDownloadsMsg, color = cs.onSurfaceVariant, style = note)
            if (st.text.isNotBlank()) Text(st.text, color = cs.onSurfaceVariant, style = note)
            // Songs held back because no MP3 could be made of them: they stay on the tablet, and can be tried again.
            if (cfg.mp3 && !cfg.oggFallback && st.noMp3 > 0) {
                Text(
                    "${count(st.noMp3, "song couldn't be made into an MP3 and is", "songs couldn't be made into MP3s and are")} waiting on the tablet. " +
                        "The reason for each is in Settings \u2192 Diagnostics.",
                    color = Palette.Warn, style = note, modifier = Modifier.padding(top = 4.dp)
                )
                OutlinedButton(enabled = !st.running && dest.ready, onClick = { ZemerNasCopy.retryMp3(context); AppState.touch() }) { Text("Try them again") }
            }
            // Files removed from the NAS by hand: ask the NAS and forget the songs that are gone, so the next copy sends them again.
            OutlinedButton(enabled = !st.running && !rechecking && dest.ready, onClick = { recheck() }) {
                Text(if (rechecking) "Checking\u2026" else "Check the NAS for missing songs")
            }
            if (recheckMsg.isNotBlank()) Text(recheckMsg, color = cs.onSurfaceVariant, style = note)
            Hint(
                "CamDeck remembers every song it copied and doesn't ask the NAS again. If you removed or moved files on the NAS (the Ogg " +
                    "files, an album folder), tap this: it asks the NAS about each copied song, forgets the ones that are gone, and the next " +
                    "copy sends them again. Files that are still there are not touched, and nothing is written to the NAS."
            )
            ThinDivider()
            SwitchRow(
                "Convert to MP3",
                "Makes each song a 256 kbps MP3 with its title, artist, album artist, album, track number and cover inside, so any player " +
                    "shows them. Songs already copied as Ogg stay as they are until you tap Recopy as MP3. Slower than a plain copy.",
                cfg.mp3,
            ) { v -> ZemerNasCopy.update { it.copy(mp3 = v) } }
            // Why MP3 isn't being used (encoder missing on this tablet, or it stopped during the last copy). Shown only while it is on.
            if (cfg.mp3 && st.mp3Note.isNotBlank()) Text(st.mp3Note, color = Palette.Warn, style = note)
            if (cfg.mp3) {
                SwitchRow(
                    "Copy the Ogg when a song can't be made into an MP3",
                    "Off: such a song stays on the tablet until an MP3 can be made of it, so the NAS only gets MP3s. On: its original Ogg file " +
                        "is copied instead, and it stays Ogg until you tap Recopy as MP3.",
                    cfg.oggFallback,
                ) { v -> ZemerNasCopy.update { it.copy(oggFallback = v) } }
                SwitchRow(
                    "Quick check for MP3s",
                    "Doesn't read each MP3 back from the NAS after writing it (the NAS still confirms its size), so each one uses half the " +
                        "Wi-Fi. Songs copied this way are never offered for removal from the tablet, and their old Ogg files are kept.",
                    cfg.quickCheck,
                ) { v -> ZemerNasCopy.update { it.copy(quickCheck = v) } }
            }
            // Songs copied before MP3 was on: redo them as MP3s (the button), or show how far the recopy is and let it be stopped.
            if (cfg.recopy) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Recopying as MP3: ${count(st.ogg, "song", "songs")} still Ogg on the NAS" +
                            (if (cfg.dropOld) "; each old Ogg file is removed once its MP3 is checked." else "; the old Ogg files are kept."),
                        color = cs.onSurfaceVariant, style = note, modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { ZemerNasCopy.stopRecopy() }) { Text("Stop") }
                }
            } else if (st.ogg > 0) {
                OutlinedButton(enabled = !st.running && dest.ready, onClick = { askRecopy = true; AppState.touch() }) {
                    Text("Recopy ${count(st.ogg, "Ogg song", "Ogg songs")} as MP3")
                }
            }
            // MP3s made while no picture could be found for their album: put the picture in them now that there is one.
            if (cfg.mp3) {
                OutlinedButton(enabled = !st.running && !addingCovers && dest.ready, onClick = { askCovers = true; AppState.touch() }) {
                    Text(if (addingCovers) "Adding covers\u2026" else "Add covers to MP3s that have none")
                }
                if (coversMsg.isNotBlank()) Text(coversMsg, color = cs.onSurfaceVariant, style = note)
                Hint(
                    "An MP3 made while no picture could be found for its album has none inside it (the folder's cover.jpg is added by itself once one is " +
                        "found, but the MP3 isn't changed). This adds the picture to those MP3s. Each is checked before it replaces the original."
                )
            }
            ThinDivider()
            SwitchRow(
                "Remove from the tablet after copying",
                "Only songs whose NAS copy was read back and checked byte for byte. Android asks you to confirm each time.",
                cfg.deleteAfter,
            ) { v -> ZemerNasCopy.update { it.copy(deleteAfter = v) } }
            if (cfg.deleteAfter) {
                if (!canDelete) {
                    Hint("This needs Android 11 or newer.")
                } else {
                    OutlinedButton(enabled = !checking && !st.running && st.deletable > 0, onClick = { askToDelete() }) {
                        Text(if (st.deletable > 0) "Remove ${count(st.deletable, "copied song", "copied songs")} from the tablet" else "Nothing copied yet")
                    }
                }
                if (deleteMsg.isNotBlank()) Text(deleteMsg, color = cs.onSurfaceVariant, style = note)
            }
        }
        Hint(
            "Refresh Zemer downloads checks the current MediaStore list and skips files that Android still lists but CamDeck can no longer open. It doesn't remove anything from the NAS. " +
                "Songs go to Folder \\ Album artist \\ Album \\ 01 Title.ogg (or 01 Title.mp3 with Convert to MP3 on), with cover.jpg in each album folder (the picture inside a song, or the " +
                "cover CamDeck already has for that album in Zemer). A song without an album artist gets the main artist of its album, so a " +
                "guest song stays in its album's folder. Each file is written under a temporary name, renamed only when the NAS " +
                "kept every byte, then read back and compared. A file already on the NAS is never overwritten. One file at a time, slowed " +
                "down so the cameras keep their Wi-Fi, and not during the Shabbos / Yom Tov lock. Zemer still lists removed songs as " +
                "downloaded until it notices they are gone. To play them from the NAS, add that share in Network music below; an album " +
                "then plays from the tablet when the tablet has all of it, else from the NAS, else from Zemer."
        )
    }
}

/** The write login, the same one the CD ripper uses ([RipPrefs]). Test writes and removes a tiny file. */
@Composable
private fun NasLoginFields(dest: RipDest) {
    val scope = rememberCoroutineScope()
    var host by remember(dest) { mutableStateOf(dest.host) }
    var share by remember(dest) { mutableStateOf(dest.share) }
    var folder by remember(dest) { mutableStateOf(dest.folder) }
    var user by remember(dest) { mutableStateOf(dest.user) }
    var domain by remember(dest) { mutableStateOf(dest.domain) }
    var encrypt by remember(dest) { mutableStateOf(dest.encrypt) }
    var pw by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val hasPw = remember(dest, result) { RipPrefs.hasPassword() }
    fun draft() = RipDest(host.trim(), share.trim(), folder.trim(), user.trim(), domain.trim(), encrypt)
    fun touched() { result = ""; AppState.touch() }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 6.dp)) {
        OutlinedTextField(
            host, { host = it; touched() }, label = { Text("Server name or IP address") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
        )
        OutlinedTextField(share, { share = it; touched() }, label = { Text("Share name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(folder, { folder = it; touched() }, label = { Text("Folder inside the share (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(user, { user = it; touched() }, label = { Text("Username (allowed to write)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(
            pw, { pw = it; touched() }, label = { Text(if (hasPw) "Password (saved; type to change)" else "Password") },
            singleLine = true, visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(domain, { domain = it; touched() }, label = { Text("Domain or workgroup (usually blank)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    }
    SwitchRow("Require encryption (SMB 3)", "Recommended. Turn off only for an old server on your own network.", encrypt) { v -> encrypt = v; touched() }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(enabled = !busy && draft().ready && (pw.isNotEmpty() || hasPw), onClick = {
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
        }) { Text("Test") }
        Button(enabled = !busy && draft().ready && (pw.isNotEmpty() || hasPw), onClick = {
            RipPrefs.save(draft(), pw.toCharArray())
            pw = ""
            result = "Saved."
        }) { Text("Save") }
    }
    if (result.isNotBlank()) Text(result, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    Hint("The same login the CD ripper uses. The password is locked with the tablet's secure key store and never shown, logged or backed up.")
}
