package app.camdeck.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.camdeck.AppState
import app.camdeck.data.AppSettings
import app.camdeck.lights.LightPin
import app.camdeck.lights.LightStore
import app.camdeck.lights.LightSync
import app.camdeck.util.EventLog
import kotlinx.coroutines.delay

/** The TP-Link apps the "Set Shabbos lighting" tile can open: Kasa and Tapo. */
object KasaShortcut {
    data class LightApp(val name: String, val pkg: String)

    val APPS = listOf(
        LightApp("Kasa", "com.tplink.kasa_android"),
        LightApp("Tapo", "com.tplink.iot"),
    )
    const val PACKAGE = "com.tplink.kasa_android"

    // Built with Uri.Builder and a host in pieces: some upload paths replace anything that looks
    // like a web address in source files with a placeholder, which fails the build's URL check
    // (see scripts/restore-urls.py). This way the file contains no web address at all.
    private val STORE_HOST = listOf("play", "google", "com").joinToString(".")

    private fun storeWebPage(pkg: String): Uri = Uri.Builder()
        .scheme("https")
        .authority(STORE_HOST)
        .path("store/apps/details")
        .appendQueryParameter("id", pkg)
        .build()

    fun installed(activity: Activity, pkg: String = PACKAGE): Boolean =
        try { activity.packageManager.getLaunchIntentForPackage(pkg) != null } catch (_: Exception) { false }

    fun installedApps(activity: Activity): List<LightApp> = APPS.filter { installed(activity, it.pkg) }

    /**
     * Opens [app], or its Play Store page when it isn't installed. The app is started with an
     * "open this package's main screen" request rather than looked up first, so it works for
     * Tapo too without listing it in the manifest (Android hides other apps from lookups, but
     * not from being started).
     */
    fun open(activity: Activity, app: LightApp = APPS.first()): Boolean {
        val pkg = app.pkg
        val launch = (try { activity.packageManager.getLaunchIntentForPackage(pkg) } catch (_: Exception) { null })
            ?: Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg)
        val store = Intent(Intent.ACTION_VIEW, Uri.Builder().scheme("market").authority("details").appendQueryParameter("id", pkg).build())
        val web = Intent(Intent.ACTION_VIEW, storeWebPage(pkg))
        // Setting up lights takes a while: don't let auto-return pull the screen back mid-way.
        AppState.suppressAutoReturn(15 * 60_000L)
        try { activity.stopLockTask() } catch (_: Exception) {}
        for (i in listOfNotNull(launch, store, web)) {
            try {
                activity.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                EventLog.log("Shortcut", if (i === launch) "Opened ${app.name}" else "${app.name} not installed, opened the store")
                return true
            } catch (_: Exception) {
            }
        }
        EventLog.log("Shortcut", "Could not open ${app.name}")
        return false
    }
}

/**
 * "Set Shabbos lighting": a home-screen tile that asks for the lighting PIN, then offers CamDeck's own
 * schedule screen (saved on the Kasa switches) or opening Kasa / Tapo.
 * The lighting PIN is its own PIN, set in Settings \u2192 Always on (see docs/pins.md); until one is set the tile asks for the
 * Settings PIN instead. With neither set it refuses, so the lights can't be changed by anyone passing by.
 * When CamDeck's schedules are on, the tile also shows whether the switches were checked
 * recently, so a problem is seen before Shabbos without opening anything.
 */
@Composable
internal fun KasaTile(activity: MainActivity, settings: AppSettings, modifier: Modifier) {
    val context = LocalContext.current
    remember { LightStore.init(context); LightPin.init(context); true }
    var askPin by remember { mutableStateOf(false) }
    var choose by remember { mutableStateOf(false) }
    var plan by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val cfg by LightStore.config.collectAsState()
    val rep by LightSync.report.collectAsState()
    val minute by produceState(0L) {
        while (true) {
            value = System.currentTimeMillis() / 60_000
            delay(60_000)
        }
    }

    LaunchedEffect(note) {
        if (note != null) {
            delay(5_000)
            note = null
        }
    }

    // Readiness of CamDeck's schedules, from the last time every switch was actually read back.
    val lights: Pair<String, Color>? = remember(cfg.enabled, rep, minute) {
        if (!cfg.enabled) {
            null
        } else {
            val at = LightStore.realAt()
            when {
                at == 0L -> "\u26A0 Lights not checked yet" to Palette.Warn
                !LightStore.realOk() -> "\u26A0 Shabbos lighting needs attention" to Palette.Bad
                System.currentTimeMillis() - at > LightSync.STALE_MS -> "\u26A0 Lights last checked ${lightAgo(at)}" to Palette.Warn
                else -> "\u2713 Lights checked ${lightAgo(at)}" to Palette.Good
            }
        }
    }

    val shape = RoundedCornerShape(24.dp)
    BoxWithConstraints(
        modifier
            .clip(shape)
            .background(Brush.linearGradient(listOf(Palette.CardHi, Palette.Card)))
            .border(1.dp, if (lights != null && lights.second != Palette.Good) lights.second.copy(alpha = 0.7f) else Palette.Stroke.copy(alpha = 0.6f), shape)
            .clickable {
                if (!LightPin.hasPin() && settings.pin.isBlank()) note = "Set a lighting PIN in Settings first" else askPin = true
            }
    ) {
        val density = LocalDensity.current
        val wide = maxWidth > maxHeight * 1.6f
        val iconSp = with(density) { minOf(maxHeight * (if (wide) 0.45f else 0.3f), 56.dp).toSp() }
        val titleSp = with(density) { minOf(maxHeight * (if (wide) 0.2f else 0.14f), 24.dp).coerceAtLeast(13.dp).toSp() }
        val subSp = with(density) { (titleSp.toDp() * 0.62f).coerceAtLeast(11.dp).toSp() }
        val sub = note ?: lights?.first ?: "\uD83D\uDD12 PIN \u00B7 schedules, Kasa or Tapo"
        val subColor = when {
            note != null -> Palette.Bad
            lights != null -> lights.second
            else -> Palette.TextDim
        }

        @Composable
        fun Texts(center: Boolean) {
            Column(horizontalAlignment = if (center) Alignment.CenterHorizontally else Alignment.Start) {
                Text(
                    "Set Shabbos lighting", color = Palette.Text, fontSize = titleSp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Text(sub, color = subColor, fontSize = subSp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        if (wide) {
            Row(
                Modifier.fillMaxSize().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("\uD83D\uDCA1", fontSize = iconSp)
                Spacer(Modifier.width(12.dp))
                Texts(center = false)
            }
        } else {
            Column(
                Modifier.fillMaxSize().padding(12.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("\uD83D\uDCA1", fontSize = iconSp)
                Texts(center = true)
            }
        }
    }

    if (askPin) {
        ReturnWhenIdle(60) { askPin = false }
        val unlocked: () -> Unit = {
            askPin = false
            choose = true
        }
        if (LightPin.hasPin()) {
            LightPinDialog(length = LightPin.length(), onSuccess = unlocked, onDismiss = { askPin = false })
        } else {
            PinDialog(expected = settings.pin, onSuccess = unlocked, onDismiss = { askPin = false })
        }
    }

    if (choose) {
        ReturnWhenIdle(60) { choose = false }
        LightAppPicker(
            onPlan = {
                choose = false
                plan = true
            },
            onPick = { app ->
                choose = false
                if (!KasaShortcut.open(activity, app)) note = "Couldn't open ${app.name}"
            },
            onDismiss = { choose = false }
        )
    }

    if (plan) {
        // Long enough to set things up; the screen also closes itself when left alone.
        LaunchedEffect(Unit) { AppState.suppressAutoReturn(15 * 60_000L) }
        LightingDialog { plan = false }
    }
}

/** After the PIN: CamDeck's own schedules first, then the Kasa and Tapo apps. */
@Composable
private fun LightAppPicker(onPlan: () -> Unit, onPick: (KasaShortcut.LightApp) -> Unit, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.trackTouches()) {
            Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Set Shabbos lighting", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
                Text("Where do you want to set it?", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(
                        Modifier
                            .width(150.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(MaterialTheme.colorScheme.tertiaryContainer)
                            .clickable { onPlan() }
                            .padding(vertical = 18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("\uD83D\uDD6F\uFE0F", fontSize = 30.sp)
                        Text("CamDeck", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onTertiaryContainer)
                        Text("Schedules on the switches", fontSize = 12.sp, color = MaterialTheme.colorScheme.onTertiaryContainer)
                    }
                    KasaShortcut.APPS.forEach { app ->
                        Column(
                            Modifier
                                .width(150.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer)
                                .clickable { onPick(app) }
                                .padding(vertical = 18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("\uD83D\uDCA1", fontSize = 30.sp)
                            Text(app.name, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            Text("Open \u00B7 or install", fontSize = 12.sp, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                }
            }
        }
    }
}
