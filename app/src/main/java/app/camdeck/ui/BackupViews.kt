package app.camdeck.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.AppState
import app.camdeck.data.AutoBackup
import app.camdeck.info.EventStore
import kotlinx.coroutines.launch

/** Settings → Backup: automatic backup file on the tablet, back up now, restore from a file. */
@Composable
fun AutoBackupSettings(activity: MainActivity) {
    val scope = rememberCoroutineScope()
    val tick by AutoBackup.tick.collectAsState()
    val on = remember(tick) { AutoBackup.fileBackupOn() }
    val last = remember(tick) { AutoBackup.lastLine() }
    val err = remember(tick) { AutoBackup.lastError() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        AppState.suppressAutoReturn(0L)
        if (uri != null) {
            val msg = try { AutoBackup.restore(activity, uri) } catch (e: Exception) { "Couldn't restore: ${e.message ?: e.javaClass.simpleName}" }
            Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
        }
    }
    SettingsCard {
        SwitchRow(
            "Automatic backup file on this tablet",
            "Saves settings and events to Download/CamDeck/ (one file a day, newest 7 kept) whenever they change. " +
                "The file stays even if CamDeck is uninstalled, and can be copied to a PC over USB.",
            on
        ) { v -> AutoBackup.setFileBackup(activity, v) }
        Hint(if (last.isNotBlank()) "Last backup: $last" else "No backup file written yet.")
        if (err.isNotBlank()) Text("Last attempt failed: $err", color = Palette.Warn, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(vertical = 6.dp)) {
            OutlinedButton(onClick = {
                scope.launch {
                    val msg = try { "Saved " + AutoBackup.backupNow(activity, force = true) } catch (e: Exception) { "Backup failed: ${e.message}" }
                    Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                }
            }) { Text("Back up now") }
            OutlinedButton(onClick = {
                // The file picker is another app: don't let CamDeck pull itself back in front meanwhile.
                AppState.suppressAutoReturn(5 * 60_000L)
                picker.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
            }) { Text("Restore from a backup file") }
        }
        Hint("Like the export below, the file has your stream URLs, camera logins and events, but no API keys or GitHub token. Restoring keeps this tablet's keys and widgets.")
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
                Toast.makeText(activity, "Syncing all events\u2026", Toast.LENGTH_SHORT).show()
            }, modifier = Modifier.padding(vertical = 6.dp)) { Text("Sync now") }
        }
    }
}
