package app.camdeck.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.camdeck.AppState
import app.camdeck.info.ImmichMemories
import app.camdeck.info.PhotoFiles
import app.camdeck.info.PhotoSource
import app.camdeck.info.PhotoSourceConfig
import app.camdeck.info.PhotoSourcePrefs
import app.camdeck.music.NetShare
import app.camdeck.music.NetShares
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings \u2192 Photos, first card: where the photo card gets its pictures ("Photo source"). Immich (the default), a folder on a network
 * share saved under Settings \u2192 Music, or a folder on this tablet. Only the chosen source is used; the others do nothing. The folder
 * sources are read-only, and everything they read is saved only as small copies in the app's cache (see [PhotoFiles]).
 *
 * Not to be confused with "Pictures from" further down, which is how wide the Immich Hebrew-date search is.
 *
 * Changing the source starts the list afresh. Changing a folder, the count or the subfolders switch only saves the choice, and the
 * list is updated once, a moment after the last change here, never once per step of the slider. When exactly one network share is
 * saved and none is chosen yet, that one is chosen for you.
 */
@Composable
fun PhotoSourceSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    remember { PhotoSourcePrefs.load(); NetShares.load(); true }
    val cfg by PhotoSourcePrefs.config.collectAsState()
    val shares by NetShares.shares.collectAsState()
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    var pathDraft by remember(cfg.netPath) { mutableStateOf(cfg.netPath) }

    LaunchedEffect(cfg.tag()) {
        delay(1_500)
        ImmichMemories.refresh(context)
    }

    // The only saved share is the obvious choice, so one step less to set up.
    LaunchedEffect(cfg.source, cfg.netShareId, shares) {
        if (cfg.source == PhotoSource.NETWORK && cfg.netShareId.isBlank() && shares.size == 1) {
            PhotoSourcePrefs.update { it.copy(netShareId = shares[0].id) }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            scope.launch {
                val name = withContext(Dispatchers.IO) {
                    try {
                        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    } catch (_: Exception) {
                    }
                    PhotoFiles.treeName(context, uri)
                }
                PhotoSourcePrefs.update { it.copy(deviceUri = uri.toString(), deviceName = name) }
                result = ""
            }
        }
    }

    SectionHeader("Photo source", "Where the photo card gets its pictures. Only the source you choose is used; the others do nothing.")
    SettingsCard {
        ChoiceRow(
            "Photo source",
            listOf(
                PhotoSource.IMMICH to "Immich",
                PhotoSource.NETWORK to "A folder on a network share",
                PhotoSource.DEVICE to "A folder on this tablet",
            ),
            cfg.source
        ) { v ->
            if (v != cfg.source) {
                PhotoSourcePrefs.update { it.copy(source = v) }
                result = ""
                scope.launch { ImmichMemories.switchSource(context) }
            }
        }

        if (cfg.source == PhotoSource.NETWORK) {
            ThinDivider()
            if (shares.isEmpty()) {
                Hint("No network share is saved yet. Add one under Settings \u2192 Music (server, share name and login). The photos use that same saved share, read-only. Then come back here to choose it.")
            } else {
                ChoiceRow("Share", shares.map { it.id to it.label }, cfg.netShareId) { v ->
                    PhotoSourcePrefs.update { it.copy(netShareId = v) }
                    result = ""
                }
                if (cfg.netShareId.isNotBlank() && shares.none { it.id == cfg.netShareId }) {
                    Hint("The share you chose isn't saved any more. Choose another one above, or add it again under Settings \u2192 Music.")
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                    OutlinedTextField(
                        pathDraft, { pathDraft = it; AppState.touch() }, singleLine = true, modifier = Modifier.weight(1f),
                        label = { Text("Folder in the share (empty = the whole share)") }, placeholder = { Text("Photos") }
                    )
                    Spacer(Modifier.width(10.dp))
                    Button(onClick = {
                        PhotoSourcePrefs.update { it.copy(netPath = NetShare.cleanPath(pathDraft)) }
                        result = ""
                    }, enabled = NetShare.cleanPath(pathDraft) != cfg.netPath) { Text("Use") }
                }
                val where = PhotoFiles.describe(cfg)
                if (where.isNotBlank()) Text("Reading from $where", color = Palette.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
            }
        }

        if (cfg.source == PhotoSource.DEVICE) {
            ThinDivider()
            Text(
                if (cfg.deviceUri.isBlank()) "No folder chosen." else "Folder: " + cfg.deviceName.ifBlank { "chosen" },
                color = Palette.Text, style = MaterialTheme.typography.bodyLarge
            )
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                Button(onClick = {
                    // The picker is another screen: don't let the auto-return pull this one back while it is open.
                    AppState.suppressAutoReturn(5 * 60_000L)
                    try {
                        picker.launch(null)
                    } catch (_: Exception) {
                        result = "Couldn't open the folder picker on this tablet."
                    }
                }) { Text(if (cfg.deviceUri.isBlank()) "Choose folder\u2026" else "Change folder\u2026") }
                if (cfg.deviceUri.isNotBlank()) {
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = {
                        PhotoSourcePrefs.update { it.copy(deviceUri = "", deviceName = "") }
                        result = ""
                    }) { Text("Forget it") }
                }
            }
        }

        if (cfg.source != PhotoSource.IMMICH) {
            ThinDivider()
            SliderRow("How many pictures", cfg.count, PhotoSourceConfig.COUNT_RANGE, 5, { "$it" }) { v ->
                PhotoSourcePrefs.update { it.copy(count = v) }
            }
            SwitchRow("Include subfolders", "Looks in the folders inside it too (up to 5 levels deep).", cfg.subfolders) { v ->
                PhotoSourcePrefs.update { it.copy(subfolders = v) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = {
                    testing = true
                    result = "Looking\u2026"
                    scope.launch {
                        try {
                            result = PhotoFiles.test(context, cfg)
                        } finally {
                            testing = false
                        }
                    }
                }, enabled = !testing && PhotoFiles.configured(cfg)) { Text("Test") }
            }
            if (result.isNotBlank()) Text(result, color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
            Hint(
                "CamDeck only reads: it never changes, moves or deletes anything in the folder. It reads jpg, png and webp pictures, looks at up to " +
                    "${PhotoFiles.scanLimit} of them, and picks a new random set once a day (the same set all day). Each picture is read when it is " +
                    "first needed, one at a time, and saved as smaller copies on this tablet, so the cameras keep their bandwidth. The photo " +
                    "viewer's Hide, the Photo check and Picture labels below work on these pictures too. The Immich settings are not used."
            )
        }
    }
}
