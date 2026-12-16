package app.camdeck.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.PersistableBundle
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import app.camdeck.AppState
import app.camdeck.data.AutoBackup
import app.camdeck.data.ExtraPrefs
import app.camdeck.data.Prefs
import app.camdeck.info.EventStore
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Portable settings export including the newer Extras. Deliberately excludes API keys, tokens, the Settings PIN,
 * Android widgets and SMB passwords. Camera logins are kept on purpose (this copy is for moving to another tablet),
 * so the user is warned before sharing the text. The same format can be restored using Restore from a backup file.
 *
 * It holds the settings and the extras (layout, music, Shabbos lock, zmanim, vort, colors and transparencies) but not the "more" part of
 * a backup file ([AutoBackup]): the detection strip and UniFi choices, movement zones, the Zemer approved artists and the color shade and
 * text choices. Those are only in the automatic backup file.
 */
private fun portableSettings(): String = JSONObject()
    .put("app", "CamDeck")
    .put("schema", 3)
    .put("settings", Prefs.current.copy(
        widgets = emptyList(), updateToken = "", googleWeatherKey = "", visionKey = "", pin = ""
    ).toJson())
    .put("extras", ExtraPrefs.current.toJson())
    .toString(2)

/**
 * Settings → Backup: automatic backup file on the tablet, back up now, restore from a file.
 *
 * Material 3 pass (Dec 16): choosing a file to restore asks first (it replaces the cameras, events, layout and more as soon as it is
 * picked), and what the restore did is shown in a box you close, not a toast: the text names the cameras that need their password typed
 * again, and a toast was gone before it could be read. The copied settings are marked sensitive for Android's clipboard (Android 13 and
 * newer hides them from the clipboard preview), since they hold camera logins.
 */
@Composable
fun AutoBackupSettings(activity: MainActivity) {
    val scope = rememberCoroutineScope()
    val tick by AutoBackup.tick.collectAsState()
    val on = remember(tick) { AutoBackup.fileBackupOn() }
    val last = remember(tick) { AutoBackup.lastLine() }
    val err = remember(tick) { AutoBackup.lastError() }
    var pendingRestore by remember { mutableStateOf<Uri?>(null) }
    var restoreResult by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        AppState.suppressAutoReturn(0L)
        if (uri != null) pendingRestore = uri
    }
    SettingsCard {
        SwitchRow(
            "Automatic backup file on this tablet",
            "Saves settings and events to Download/CamDeck/ (newest 7 kept) whenever they change. " +
                "The file stays even if CamDeck is uninstalled, and can be copied to a PC over USB.",
            on
        ) { v -> AutoBackup.setFileBackup(activity, v) }
        Hint(if (last.isNotBlank()) "Last backup: $last" else "No backup file written yet.")
        if (err.isNotBlank()) Text("Last attempt failed: $err", color = Palette.Warn, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(vertical = 6.dp)) {
            OutlinedButton(onClick = {
                scope.launch {
                    val msg = try { "Saved " + AutoBackup.backupNow(activity, force = true) } catch (e: Exception) { "Backup failed: ${e.message}" }
                    Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                }
            }) { Text("Back up now") }
            OutlinedButton(onClick = {
                AppState.suppressAutoReturn(5 * 60_000L)
                picker.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
            }) { Text("Restore from a backup file") }
        }
        OutlinedButton(onClick = {
            try {
                val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText("CamDeck settings", portableSettings())
                // Holds camera logins: Android 13 and newer leaves a sensitive clip out of the clipboard preview (older versions ignore this).
                try { clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) } } catch (_: Exception) {}
                clipboard.setPrimaryClip(clip)
                Toast.makeText(activity, "Settings copied, including music and Shabbos options", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(activity, "Couldn't copy settings: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }) { Text("Copy full settings (including music)") }
        Hint(
            "The copied JSON can be saved as a .json file and restored above. It includes your cameras, events, layout, colors, music tile, Shabbos lock, " +
                "zmanim and vort options. It leaves out the detection strip and UniFi choices, movement zones, the Zemer approved artists and the color " +
                "shade and text choices: those are only in the automatic backup file. No API keys, GitHub token, PIN, widgets or network-share passwords are in either."
        )
        Hint("Private: camera stream URLs may contain usernames or passwords. Don't paste the export into public chats or issues. Android clipboard contents may be visible to other apps until cleared.")
    }
    pendingRestore?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingRestore = null },
            title = { Text("Restore this backup?") },
            text = {
                Text(
                    "The cameras, events, layout, colors and other settings in the file replace the ones saved on this tablet. " +
                        "This tablet keeps its own PINs, keys, update settings and camera passwords. " +
                        "Tap Back up now first if you may want the current settings back."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingRestore = null
                    restoreResult = try { AutoBackup.restore(activity, uri) } catch (e: Exception) { "Couldn't restore: ${e.message ?: e.javaClass.simpleName}" }
                }) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { pendingRestore = null }) { Text("Cancel") } },
        )
    }
    restoreResult?.let { msg ->
        AlertDialog(
            onDismissRequest = { restoreResult = null },
            title = { Text("Restore result") },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { restoreResult = null }) { Text("OK") } },
        )
    }
}

/** Settings → Calendar & events: keep CamDeck's events synced to the tablet calendar. */
@Composable
fun CalendarSyncSettings(activity: MainActivity) {
    val tick by AutoBackup.tick.collectAsState()
    val resume by AppState.resumeTick.collectAsState()
    val on = remember(tick) { AutoBackup.calendarSyncOn() }
    val canWrite = remember(resume) { EventStore.canWrite(activity) }
    SettingsCard {
        SwitchRow(
            "Sync CamDeck events to the calendar automatically",
            "Every add, edit and delete is copied to the calendar picked above, and once a day everything is checked again " +
                "(copies deleted elsewhere are put back). Pick a Google calendar above to also have them online.",
            on
        ) { v -> AutoBackup.setCalendarSync(activity, v) }
        if (on && !canWrite) Hint("Calendar access is off, so nothing can be synced yet: tap Allow above.")
        if (on && canWrite) {
            OutlinedButton(onClick = {
                EventStore.syncAll(activity)
                Toast.makeText(activity, "Syncing all events…", Toast.LENGTH_SHORT).show()
            }, modifier = Modifier.padding(vertical = 6.dp)) { Text("Sync now") }
        }
    }
}
