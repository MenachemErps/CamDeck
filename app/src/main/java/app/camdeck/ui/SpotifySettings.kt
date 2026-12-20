package app.camdeck.ui

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.camdeck.AppState
import app.camdeck.data.Prefs
import app.camdeck.spotify.ArtistRow
import app.camdeck.spotify.Problem
import app.camdeck.spotify.SpotifyApi
import app.camdeck.spotify.SpotifyApp
import app.camdeck.spotify.SpotifyArtist
import app.camdeck.spotify.SpotifyAuth
import app.camdeck.spotify.SpotifyPrefs
import app.camdeck.spotify.SpotifyRules
import app.camdeck.spotify.SpotifySetup
import app.camdeck.zemer.ZemerArt
import kotlinx.coroutines.launch

private const val BAD_CLIENT_ID = "That doesn't look like a Client ID. It is 32 letters and numbers."
private const val SAVE_FAILED = "Couldn't save that. Try again."

/**
 * Spotify management is only reached through Music Settings. Require a configured Settings PIN as well:
 * CamDeck otherwise permits opening Settings without one. Search results never leave this screen.
 */
@Composable
fun SpotifySettings() {
    val settings by Prefs.settings.collectAsState()
    val cfg by SpotifyPrefs.config.collectAsState()
    LaunchedEffect(Unit) { SpotifyPrefs.load() }
    SectionHeader("Spotify", "Play music from Spotify. Only artists you approve ever appear or play.")
    SettingsCard {
        if (settings.pin.isBlank()) {
            Hint("Set a Settings PIN in Settings → Always on → Pin & lock before managing Spotify.")
        } else {
            SpotifySetupGuide()
            ThinDivider()
            SectionHeader("Manage")
            SwitchRow("Spotify", "Adds a Spotify tab to the music player. Off: CamDeck doesn't check or pause anything in Spotify.", cfg.enabled) {
                AppState.touch()
                SpotifyPrefs.update { old -> old.copy(enabled = it) }
            }
            ThinDivider()
            ApprovedArtistsList()
            Hint("Anyone with this account can still start songs from the Spotify app on this tablet. CamDeck pauses anything not approved within a couple of seconds, but can't hide the Spotify app's own screen or notifications.")
        }
    }
}

/** Public client ID, not a secret; every edit is saved trimmed. Clipboard contents are never logged. */
@Composable
internal fun ClientIdField() {
    val context = LocalContext.current
    val cfg by SpotifyPrefs.config.collectAsState()
    var draft by remember(cfg.clientId) { mutableStateOf(cfg.clientId) }
    var message by remember { mutableStateOf<String?>(null) }
    fun save(text: String) {
        AppState.touch()
        draft = text.trim()
        message = if (SpotifyPrefs.update { it.copy(clientId = draft) }) null else SAVE_FAILED
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = draft, onValueChange = { save(it) },
            label = { Text("Client ID") }, singleLine = true,
            isError = draft.isNotBlank() && !SpotifySetup.isClientId(draft),
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        OutlinedButton(onClick = {
            AppState.touch()
            val pasted = try {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.primaryClip?.let { clip ->
                    if (clip.itemCount > 0) clip.getItemAt(0).text?.toString().orEmpty() else ""
                }.orEmpty()
            } catch (_: Exception) { "" }
            if (SpotifySetup.isClientId(pasted)) save(pasted) else message = BAD_CLIENT_ID
        }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Paste") }
    }
    if (draft.isNotBlank() && !SpotifySetup.isClientId(draft)) Hint(BAD_CLIENT_ID)
    message?.let { if (it != BAD_CLIENT_ID || SpotifySetup.isClientId(draft) || draft.isBlank()) Hint(it) }
}

/** Sign-in is delegated to the external browser; only fixed errors appear here. */
@Composable
internal fun SignInButtons(onAction: () -> Unit) {
    val context = LocalContext.current
    val cfg by SpotifyPrefs.config.collectAsState()
    val login by SpotifyAuth.login.collectAsState()
    var message by remember(login) { mutableStateOf<String?>(null) }
    val signedIn = login == SpotifyAuth.Login.SIGNED_IN
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(if (signedIn) "Signed in" else "Not signed in", modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge)
        OutlinedButton(onClick = {
            AppState.touch()
            onAction()
            message = SpotifyAuth.begin(context)
        }, enabled = SpotifySetup.isClientId(cfg.clientId), modifier = Modifier.heightIn(min = 48.dp)) { Text("Sign in") }
        if (signedIn) {
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = {
                AppState.touch()
                onAction()
                SpotifyAuth.signOut(context)
                message = null
            }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Sign out") }
        }
    }
    message?.let { Hint(it) }
    Hint("If Spotify's page says 'Invalid redirect URI', the address in your Spotify app doesn't match. Copy it again from step 4 of the instructions.")
}

/** Only a device explicitly selected by the admin is saved; never send a command from the picker. */
@Composable
internal fun DevicePicker(onAction: () -> Unit) {
    val cfg by SpotifyPrefs.config.collectAsState()
    val login by SpotifyAuth.login.collectAsState()
    key(cfg.clientId, login) { DeviceControls(login == SpotifyAuth.Login.SIGNED_IN, onAction) }
}

@Composable
private fun DeviceControls(signedIn: Boolean, onAction: () -> Unit) {
    val context = LocalContext.current
    val cfg by SpotifyPrefs.config.collectAsState()
    val scope = rememberCoroutineScope()
    var devices by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    Text("This tablet's Spotify", style = MaterialTheme.typography.titleSmall)
    Hint(if (cfg.hasDevice) "Chosen device: " + cfg.deviceName.ifBlank { "Saved device" } else "No device chosen.")
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = {
            AppState.touch()
            onAction()
            busy = true
            devices = emptyList()
            message = null
            SpotifyAuth.reportProblem(Problem.NONE)
            val clientId = cfg.clientId
            scope.launch {
                try {
                    val (code, rows) = SpotifyApi.devicesResult()
                    if (SpotifyPrefs.current().clientId != clientId ||
                        SpotifyAuth.login.value != SpotifyAuth.Login.SIGNED_IN) return@launch
                    devices = rows.distinctBy { it.first }
                    val problem = if (code == 200 && devices.isEmpty()) Problem.NO_DEVICE
                        else SpotifySetup.problemFromCode("devices", code, "")
                    SpotifyAuth.reportProblem(problem)
                    // The guide places known problems under their own rows.
                    message = if (problem == Problem.NONE && code != 200) "Couldn't find devices. Try again." else null
                } finally { busy = false }
            }
        }, enabled = signedIn && !busy, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(if (busy) "Finding devices…" else "Find devices")
        }
        Spacer(Modifier.width(8.dp))
        OutlinedButton(onClick = {
            AppState.touch()
            message = SpotifyApp.open(context)
        }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Open Spotify") }
    }
    devices.forEach { (id, name) ->
        key(id) {
            OutlinedButton(onClick = {
                AppState.touch()
                val saved = SpotifyPrefs.update { it.copy(deviceId = id, deviceName = name) }
                message = if (saved) null else SAVE_FAILED
                if (saved) {
                    devices = emptyList()
                    SpotifyAuth.reportProblem(Problem.NONE)
                }
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(name) }
        }
    }
    message?.let { Hint(it) }
}

/** Shows only the saved approved rows; removing one immediately changes the gate's approved IDs. */
@Composable
private fun ApprovedArtistsList() {
    val cfg by SpotifyPrefs.config.collectAsState()
    var message by remember { mutableStateOf<String?>(null) }
    Text("Approved artists", style = MaterialTheme.typography.titleSmall)
    if (cfg.approved.isEmpty()) Hint("No artists approved yet.")
    cfg.approved.forEach { artist ->
        key(artist.id) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                ApprovedArtistPicture(artist.thumb)
                Spacer(Modifier.width(12.dp))
                Text(artist.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = {
                    AppState.touch()
                    message = if (SpotifyPrefs.update { it.withoutId(artist.id) }) null else SAVE_FAILED
                }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Remove") }
            }
        }
    }
    message?.let { Hint(it) }
}

/** Reuses the HTTPS-only branch of the existing bounded music cover loader; no resource URI or unapproved art is loaded. */
@Composable
private fun ApprovedArtistPicture(uri: String) {
    val context = LocalContext.current
    val size = 48.dp
    val px = with(LocalDensity.current) { size.roundToPx() }.coerceIn(48, 400)
    key(uri, px) {
        val bitmap by produceState<Bitmap?>(null) {
            if (uri.startsWith("https" + "://")) value = ZemerArt.load(context, uri, px)
        }
        Box(Modifier.size(size).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center) {
            val image = bitmap
            if (image != null) Image(image.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit)
            else Icon(MusicIcons.Note, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Artist searches and their unapproved results live only in this settings composable, not in saved state. */
@Composable
internal fun AddArtistCard() {
    val cfg by SpotifyPrefs.config.collectAsState()
    val login by SpotifyAuth.login.collectAsState()
    key(cfg.clientId, login) { ArtistControls(login == SpotifyAuth.Login.SIGNED_IN) }
}

@Composable
private fun ArtistControls(signedIn: Boolean) {
    val cfg by SpotifyPrefs.config.collectAsState()
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(emptyList<ArtistRow>()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    fun approve(row: ArtistRow) {
        AppState.touch()
        if (SpotifyPrefs.update { it.withApproved(SpotifyArtist(row.id, row.name, row.thumb)) }) {
            results = emptyList()
            link = ""
            query = ""
            message = null
        } else message = SAVE_FAILED
    }
    Text("Add an artist", style = MaterialTheme.typography.titleSmall)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(link, { link = it; message = null; AppState.touch() },
            label = { Text("Paste a Spotify artist link") }, singleLine = true, enabled = !busy, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Button(onClick = {
            AppState.touch()
            val id = SpotifyRules.artistIdFrom(link)
            if (id == null) {
                message = "That isn't an artist link."
            } else {
                busy = true
                results = emptyList()
                message = null
                val clientId = cfg.clientId
                scope.launch {
                    try {
                        val artist = SpotifyApi.artist(id)
                        if (SpotifyPrefs.current().clientId != clientId ||
                            SpotifyAuth.login.value != SpotifyAuth.Login.SIGNED_IN) return@launch
                        if (artist == null || artist.id != id) message = "Couldn't find that artist. Try again."
                        else approve(artist)
                    } finally { busy = false }
                }
            }
        }, enabled = signedIn && !busy && link.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp)) { Text("Add") }
    }
    SpacerV(8)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(query, { query = it; results = emptyList(); message = null; AppState.touch() },
            label = { Text("Search") }, singleLine = true, enabled = !busy, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Button(onClick = {
            AppState.touch()
            busy = true
            message = null
            results = emptyList()
            val clientId = cfg.clientId
            val text = query
            scope.launch {
                try {
                    val rows = SpotifyApi.searchArtists(text)
                    if (SpotifyPrefs.current().clientId != clientId ||
                        SpotifyAuth.login.value != SpotifyAuth.Login.SIGNED_IN) return@launch
                    if (rows == null) message = "Couldn't search Spotify. Try again."
                    else if (rows.isEmpty()) message = "No artists found."
                    else results = rows.take(10).distinctBy { it.id }
                } finally { busy = false }
            }
        }, enabled = signedIn && !busy && query.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp)) { Text("Search") }
    }
    if (busy) Hint("Looking…")
    results.forEach { artist ->
        key(artist.id) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(artist.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (artist.id in cfg.approvedIds) Text("Approved", style = MaterialTheme.typography.bodySmall)
                else TextButton(onClick = { approve(artist) }, enabled = signedIn && !busy,
                    modifier = Modifier.heightIn(min = 48.dp)) { Text("Approve") }
            }
        }
    }
    message?.let { Hint(it) }
}
