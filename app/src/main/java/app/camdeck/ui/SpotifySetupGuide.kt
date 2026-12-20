package app.camdeck.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import app.camdeck.AppState
import app.camdeck.spotify.Problem
import app.camdeck.spotify.SetupInputs
import app.camdeck.spotify.SetupStep
import app.camdeck.spotify.SpotifyApp
import app.camdeck.spotify.SpotifyAuth
import app.camdeck.spotify.SpotifyHosts
import app.camdeck.spotify.SpotifyLibrary
import app.camdeck.spotify.SpotifyPrefs
import app.camdeck.spotify.SpotifyRemote
import app.camdeck.spotify.SpotifySetup
import kotlinx.coroutines.launch

private val setupInstructions = listOf(
    "On a phone or computer, open the Spotify developer dashboard and sign in with the Spotify account you will use here. It has to be a Premium account.",
    "Press Create app.",
    "Name: CamDeck. Description: Home display. (Any text is fine.)",
    "Redirect URI: copy the address in the box below, paste it, and press Add. It must match exactly.",
    "Tick Web API, accept Spotify's terms, and press Save.",
    "Open your new app, then Settings → User Management. Add your name and the email address of your Spotify account. (Spotify only lets people you add use the app.)",
    "On the app's Settings page, copy the Client ID and paste it back here.",
)

/** The seven setup rows, composed only inside the PIN-protected Spotify management card. Ticks are derived from live inputs. */
@Composable
fun SpotifySetupGuide() {
    val context = LocalContext.current
    val cfg by SpotifyPrefs.config.collectAsState()
    val login by SpotifyAuth.login.collectAsState()
    val problem by SpotifyAuth.problem.collectAsState()
    val scope = rememberCoroutineScope()
    var refreshKey by remember { mutableIntStateOf(0) }
    // Match the existing lifecycle observer in ImmichVideoPage without adding lifecycle-compose.
    val owner = remember(context) {
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .firstOrNull { it is LifecycleOwner } as? LifecycleOwner
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshKey++
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }
    val installed = remember(refreshKey, context) {
        try { context.packageManager.getLaunchIntentForPackage(SpotifyApp.PACKAGE) != null }
        catch (_: Exception) { false }
    }
    val inputs = SetupInputs(installed, cfg.clientId, login == SpotifyAuth.Login.SIGNED_IN, cfg.hasDevice, cfg.approved.size)
    val done = SpotifySetup.done(inputs)
    val next = SpotifySetup.next(inputs)

    var showInstructions by rememberSaveable { mutableStateOf(false) }
    var showArtists by rememberSaveable { mutableStateOf(false) }
    var lastPressed by rememberSaveable { mutableStateOf(SetupStep.SIGN_IN) }
    var appMessage by remember { mutableStateOf<String?>(null) }
    var testMessage by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    // An already completed setup may have been switched off deliberately. Only auto-enable on
    // the first transition to DONE while this guide is in use, never on a later visit to Manage.
    var handledDone by rememberSaveable { mutableStateOf(next == SetupStep.DONE) }
    var justEnabled by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(next, cfg.enabled) {
        if (next == SetupStep.DONE && !handledDone) {
            if (cfg.enabled || SpotifyPrefs.update { it.copy(enabled = true) }) {
                handledDone = true
                justEnabled = true
            }
        }
    }

    fun detail(step: SetupStep, text: String): String = if (next == step) "Next · " + text else text
    val problemStep = when (problem) {
        Problem.NONE -> null
        Problem.BAD_CLIENT -> SetupStep.CLIENT_ID
        Problem.CANCELLED, Problem.LOGIN_EXPIRED, Problem.NOT_REGISTERED -> SetupStep.SIGN_IN
        Problem.NO_PREMIUM, Problem.NO_DEVICE, Problem.BUSY, Problem.NETWORK -> lastPressed
    }
    val help = SpotifySetup.helpFor(problem)

    Text("Set up Spotify", style = MaterialTheme.typography.titleMedium)
    Hint("Spotify needs a Premium account. Setting it up takes about 5 minutes, once. CamDeck will show what is done and what is next.")
    CheckRow("Spotify app on this tablet", detail(SetupStep.APP_INSTALLED, if (installed) "Installed" else "Install the Spotify app"),
        SetupStep.APP_INSTALLED in done, if (installed) "Open Spotify" else "Get Spotify") {
        AppState.touch()
        appMessage = if (installed) SpotifyApp.open(context) else getSpotify(context)
    }
    appMessage?.let { Hint(it) }
    ThinDivider()
    CheckRow("Register CamDeck with Spotify (once, free)", detail(SetupStep.REGISTER,
        if (SetupStep.REGISTER in done) "Client ID saved" else "Create your own free developer app"),
        SetupStep.REGISTER in done, "Show me how") {
        AppState.touch()
        showInstructions = true
    }
    ThinDivider()
    CheckRow("Client ID", detail(SetupStep.CLIENT_ID, if (SetupStep.CLIENT_ID in done) "Client ID saved" else "Paste your app's Client ID"),
        SetupStep.CLIENT_ID in done, null) {}
    ClientIdField()
    if (problemStep == SetupStep.CLIENT_ID) Hint(help)
    ThinDivider()
    CheckRow("Sign in to Spotify", detail(SetupStep.SIGN_IN, if (SetupStep.SIGN_IN in done) "Signed in" else "Not signed in"),
        SetupStep.SIGN_IN in done, null) {}
    SignInButtons { lastPressed = SetupStep.SIGN_IN }
    if (problemStep == SetupStep.SIGN_IN) Hint(help)
    ThinDivider()
    CheckRow("Choose this tablet's Spotify", detail(SetupStep.DEVICE, if (cfg.hasDevice) "Device chosen" else "Find this tablet"),
        SetupStep.DEVICE in done, null) {}
    DevicePicker { lastPressed = SetupStep.DEVICE }
    if (problemStep == SetupStep.DEVICE) Hint(help)
    ThinDivider()
    CheckRow("Approve artists", detail(SetupStep.ARTISTS, if (cfg.approved.isEmpty()) "No artists approved yet." else "Artists approved"),
        SetupStep.ARTISTS in done, if (showArtists) null else "Add an artist") {
        AppState.touch()
        showArtists = true
    }
    if (showArtists) AddArtistCard()
    ThinDivider()
    val canTest = next == SetupStep.DONE && cfg.enabled && !testing
    CheckRow("Play a test", detail(SetupStep.DONE, "Play the first song from the first approved artist"),
        null, if (canTest) "Play a test" else null) {
        AppState.touch()
        val artistId = cfg.approved.firstOrNull()?.id ?: return@CheckRow
        testing = true
        testMessage = null
        lastPressed = SetupStep.DONE
        SpotifyAuth.reportProblem(Problem.NONE)
        scope.launch {
            try {
                val albums = SpotifyLibrary.albumsResult(artistId)
                val album = albums.rows.firstOrNull()
                testMessage = if (album == null) {
                    if (albums.failed) "Couldn't load albums. Try again." else "No albums available."
                } else {
                    SpotifyRemote.playAlbum(album.id, null) ?: "Playing. Check the Spotify tab in the music player."
                }
            } finally { testing = false }
        }
    }
    if (!canTest) OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(if (testing) "Playing test…" else "Play a test")
    }
    testMessage?.let { Hint(it) }
    if (problemStep == SetupStep.DONE) Hint(help)
    if (justEnabled && cfg.enabled && next == SetupStep.DONE) {
        Hint("Spotify is on. Open the music player and tap the Spotify tab.")
    }

    SectionHeader("Before you hand the tablet over")
    SettingsCard {
        Text("Use a Spotify account that only this tablet uses. Anyone else playing from that account could send songs here.", style = MaterialTheme.typography.bodyMedium)
        SpacerV(8)
        Text("In Android Settings → Apps → Spotify → Notifications, turn notifications off, so song names don't show in the notification shade.", style = MaterialTheme.typography.bodyMedium)
        SpacerV(8)
        Text("In the Spotify app, turn Autoplay off (Settings → Playback), so it doesn't continue into other songs.", style = MaterialTheme.typography.bodyMedium)
        SpacerV(8)
        Text("CamDeck pauses anything that isn't on your list within a couple of seconds, but can't hide the Spotify app's own screen.", style = MaterialTheme.typography.bodyMedium)
    }
    if (showInstructions) SpotifyInstructions { showInstructions = false }
}

/** The Play Store, then its HTTPS page if no app can handle the market intent. Always return a fixed error instead of throwing. */
private fun getSpotify(context: Context): String? = try {
    val market = "market" + "://details?id=com.spotify.music"
    val web = "https://" + listOf("play", "google", "com").joinToString(".") + "/store/apps/details?id=" + SpotifyApp.PACKAGE
    SpotifyApp.openExternal(context, Intent(Intent.ACTION_VIEW, Uri.parse(market)))
        ?.let { SpotifyApp.openExternal(context, Intent(Intent.ACTION_VIEW, Uri.parse(web))) }
} catch (_: Exception) {
    "Couldn't open that. Try again."
}

/** The exact setup instructions, with a copyable redirect address and no secret data in the share intent. */
@Composable
private fun SpotifyInstructions(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var message by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Register CamDeck with Spotify (once, free)") },
        text = {
            Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                setupInstructions.forEachIndexed { index, step ->
                    Text("${index + 1}. $step", style = MaterialTheme.typography.bodyMedium)
                    if (index == 3) {
                        Column(Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small)
                            .padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(SpotifyHosts.REDIRECT, style = MaterialTheme.typography.titleMedium)
                            OutlinedButton(onClick = {
                                AppState.touch()
                                message = try {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("Redirect URI", SpotifyHosts.REDIRECT))
                                    "Address copied."
                                } catch (_: Exception) { "Couldn't copy that. Try again." }
                            }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Copy address") }
                        }
                    }
                }
                Text("Spotify may change its wording. If something looks different, look for the closest match.", style = MaterialTheme.typography.bodyMedium)
                message?.let { Hint(it) }
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = {
                    AppState.touch()
                    val dashboard = "https://" + listOf("developer", "spotify", "com").joinToString(".") + "/dashboard"
                    message = try {
                        SpotifyApp.openExternal(context, Intent(Intent.ACTION_VIEW, Uri.parse(dashboard)))
                    } catch (_: Exception) { "Couldn't open that. Try again." }
                }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Open Spotify dashboard") }
                TextButton(onClick = {
                    AppState.touch()
                    val steps = setupInstructions.mapIndexed { i, text -> "${i + 1}. $text" }.joinToString("\n") +
                        "\n\nRedirect URI: " + SpotifyHosts.REDIRECT
                    message = try {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, steps)
                        SpotifyApp.openExternal(context, Intent.createChooser(send, "Send steps"))
                    } catch (_: Exception) { "Couldn't open that. Try again." }
                }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Send these steps to my phone or computer") }
                TextButton(onClick = { AppState.touch(); onDismiss() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Close") }
            }
        },
    )
}
