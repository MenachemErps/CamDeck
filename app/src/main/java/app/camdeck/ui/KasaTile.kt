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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.camdeck.AppState
import app.camdeck.data.AppSettings
import app.camdeck.util.EventLog
import kotlinx.coroutines.delay

/** Opens the TP-Link Kasa app (or its Play Store page if it isn't installed). */
object KasaShortcut {
    const val PACKAGE = "com.tplink.kasa_android"

    // Built with Uri.Builder and a host in pieces: some upload paths replace anything that looks
    // like a web address in source files with a placeholder, which fails the build's URL check
    // (see scripts/restore-urls.py). This way the file contains no web address at all.
    private val STORE_HOST = listOf("play", "google", "com").joinToString(".")

    private fun storeWebPage(): Uri = Uri.Builder()
        .scheme("https")
        .authority(STORE_HOST)
        .path("store/apps/details")
        .appendQueryParameter("id", PACKAGE)
        .build()

    fun installed(activity: Activity): Boolean =
        try { activity.packageManager.getLaunchIntentForPackage(PACKAGE) != null } catch (_: Exception) { false }

    fun open(activity: Activity): Boolean {
        val launch = try { activity.packageManager.getLaunchIntentForPackage(PACKAGE) } catch (_: Exception) { null }
        val store = Intent(Intent.ACTION_VIEW, Uri.Builder().scheme("market").authority("details").appendQueryParameter("id", PACKAGE).build())
        val web = Intent(Intent.ACTION_VIEW, storeWebPage())
        // Setting up lights takes a while: don't let auto-return pull the screen back mid-way.
        AppState.suppressAutoReturn(15 * 60_000L)
        try { activity.stopLockTask() } catch (_: Exception) {}
        for (i in listOfNotNull(launch, store, web)) {
            try {
                activity.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                EventLog.log("Shortcut", if (i === launch) "Opened Kasa" else "Kasa not installed, opened the store")
                return true
            } catch (_: Exception) {
            }
        }
        EventLog.log("Shortcut", "Could not open Kasa")
        return false
    }
}

/**
 * "Set Shabbos lighting": a home-screen tile that asks for the PIN and then opens the Kasa app.
 * With no PIN set it refuses, so the lights can't be changed by anyone passing by.
 */
@Composable
internal fun KasaTile(activity: MainActivity, settings: AppSettings, modifier: Modifier) {
    var askPin by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    // Re-checked each time CamDeck comes back, so installing Kasa updates the tile.
    val resumeTick by AppState.resumeTick.collectAsState()
    val installed = remember(resumeTick) { KasaShortcut.installed(activity) }

    LaunchedEffect(note) {
        if (note != null) {
            delay(5_000)
            note = null
        }
    }

    val shape = RoundedCornerShape(24.dp)
    BoxWithConstraints(
        modifier
            .clip(shape)
            .background(Brush.linearGradient(listOf(Palette.CardHi, Palette.Card)))
            .border(1.dp, Palette.Stroke.copy(alpha = 0.6f), shape)
            .clickable {
                if (settings.pin.isBlank()) note = "Set a PIN in Settings first" else askPin = true
            }
    ) {
        val density = LocalDensity.current
        val wide = maxWidth > maxHeight * 1.6f
        val iconSp = with(density) { minOf(maxHeight * (if (wide) 0.45f else 0.3f), 56.dp).toSp() }
        val titleSp = with(density) { minOf(maxHeight * (if (wide) 0.2f else 0.14f), 24.dp).coerceAtLeast(13.dp).toSp() }
        val subSp = with(density) { (titleSp.toDp() * 0.62f).coerceAtLeast(11.dp).toSp() }
        val sub = note ?: if (installed) "\uD83D\uDD12 PIN \u00B7 opens Kasa" else "Kasa isn't installed \u00B7 opens the Play Store"
        val subColor = if (note != null) Palette.Bad else Palette.TextDim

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
        PinDialog(
            expected = settings.pin,
            onSuccess = {
                askPin = false
                if (!KasaShortcut.open(activity)) note = "Couldn't open Kasa"
            },
            onDismiss = { askPin = false }
        )
    }
}
