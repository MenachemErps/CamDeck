package app.camdeck.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.BuildConfig
import app.camdeck.kiosk.KioskHelper

// Built from pieces, like the other addresses in this project, so an upload tool can't mangle it.
private val FEEDBACK_EMAIL: String = "erpssmenachem" + "@" + listOf("gmail", "com").joinToString(".")

/** The email that opens in the tablet's mail app, already addressed and carrying the version and device. */
private fun feedbackIntent(): Intent {
    val subject = "CamDeck feedback (" + BuildConfig.VERSION_NAME + ")"
    val body = "\n\n\u2014\nCamDeck " + BuildConfig.VERSION_NAME + " (build " + BuildConfig.VERSION_CODE + ")\n" +
        "Android " + Build.VERSION.RELEASE + ", " + Build.MANUFACTURER + " " + Build.MODEL + "\n"
    return Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + FEEDBACK_EMAIL))
        .putExtra(Intent.EXTRA_EMAIL, arrayOf(FEEDBACK_EMAIL))
        .putExtra(Intent.EXTRA_SUBJECT, subject)
        .putExtra(Intent.EXTRA_TEXT, body)
}

private fun copyAddress(activity: MainActivity, prefix: String = "") {
    try {
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("CamDeck feedback address", FEEDBACK_EMAIL))
        Toast.makeText(activity, prefix + "Address copied: " + FEEDBACK_EMAIL, Toast.LENGTH_LONG).show()
    } catch (_: Exception) {
        Toast.makeText(activity, prefix + FEEDBACK_EMAIL, Toast.LENGTH_LONG).show()
    }
}

private fun sendFeedback(activity: MainActivity) {
    try {
        KioskHelper.openExternal(activity, feedbackIntent())
    } catch (_: Exception) {
        copyAddress(activity, "No email app found. ")
    }
}

/** Settings \u2192 About: what CamDeck is, how to send feedback, what it's built on and what it contacts. */
@Composable
fun AboutContent(activity: MainActivity) {
    SectionHeader("About CamDeck", "Version " + BuildConfig.VERSION_NAME + " (build " + BuildConfig.VERSION_CODE + ")")

    SettingsCard {
        Text("What CamDeck is", color = Palette.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Hint(
            "An always-on display for a tablet: your live cameras, with the time, Hebrew date, zmanim, weather, calendar, " +
                "photos and music around them. It is built to be left running for days and to come back by itself."
        )
    }

    SettingsCard {
        Text("Feedback", color = Palette.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Hint(
            "Found a bug, want a feature, or something looks wrong on your tablet? Write to " + FEEDBACK_EMAIL + ". " +
                "The email opens with your CamDeck version and tablet model filled in, which helps a lot. " +
                "If you're asked for a log, use Settings \u2192 Diagnostics \u2192 Share log."
        )
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { sendFeedback(activity) }) { Text("Send feedback") }
            OutlinedButton(onClick = { copyAddress(activity) }) { Text("Copy email address") }
        }
    }

    SettingsCard {
        Text("Built with", color = Palette.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Hint("Video: libVLC (VideoLAN, LGPL-2.1-or-later) and Media3 ExoPlayer (Apache-2.0), used as published libraries.")
        Hint("Network: OkHttp for UniFi Protect and smbj for music shares, both Apache-2.0.")
        Hint("Music: the optional Convert to MP3 for the Zemer copy uses the LAME encoder (LGPL) through TAndroidLame (GPL-3.0).")
        Hint("Weather: US National Weather Service, Google Weather API or Open-Meteo (CC BY 4.0).")
        Hint("Jewish calendar and zmanim: Hebcal (CC BY 4.0) and Chabad.org, with an offline sunrise and sunset calculation (US Naval Observatory algorithm) as the fallback.")
        Hint("Photos: your own Immich server. Optional on-device picture and text checks use Google ML Kit.")
        Hint("Detections and cameras: the local UniFi Protect API on your own console. Video clips (when switched on) use the console's own video export, which isn't in the documented API and may need a local UniFi user.")
        Hint("The full list, with licenses, is in NOTICE.md in the project's repository.")
    }

    SettingsCard {
        Text("Privacy", color = Palette.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Hint(
            "No ads or analytics. CamDeck contacts your camera streams, chosen weather source, Hebcal, Chabad, GitHub for updates, " +
                "and your AI provider when you scan an invitation or ask for a fact or vort. Music comes from your tablet or network shares. " +
                "Photos come from your Immich server. If you turn on UniFi detections or add cameras from Protect, it also contacts your UniFi console. " +
                "Movement detection on this tablet looks at the picture on the tablet and sends nothing anywhere. " +
                "API keys and camera passwords are saved locked with the tablet's key store and are left out of settings exports; " +
                "Settings \u2192 Backup \u2192 API key backup keeps a passphrase-locked copy."
        )
    }

    SettingsCard {
        Text("This tablet", color = Palette.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Hint("Android " + Build.VERSION.RELEASE + " \u00B7 " + Build.MANUFACTURER + " " + Build.MODEL)
    }
}
