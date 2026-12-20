package app.camdeck.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import app.camdeck.protect.ClipPrefs
import app.camdeck.protect.ProtectClips

/**
 * Settings \u2192 Cameras \u2192 Detections \u2192 Video clips: the "Watch video" button in the big picture of a UniFi detection. Off by default.
 * Rules and limits are in [app.camdeck.protect.ClipRules]; how it works is in docs/clips.md.
 */
@Composable
fun ClipSettings() {
    val context = LocalContext.current
    remember { ClipPrefs.load(); true }
    val on by ClipPrefs.on.collectAsState()
    val sec by ClipPrefs.seconds.collectAsState()
    SwitchRow(
        "Watch the video of a UniFi detection",
        "Adds a Watch video button to the big picture of a UniFi detection. The recording is fetched from the console only when you tap it, and deleted when the picture closes.",
        on
    ) { v ->
        ClipPrefs.setOn(v)
        if (!v) ProtectClips.wipe(context)
    }
    if (on) {
        ChoiceRow(
            "Clip length",
            listOf(10 to "10 s", 20 to "20 s", 30 to "30 s", 60 to "60 s"),
            sec
        ) { v -> ClipPrefs.setSeconds(v) }
    }
    Hint(
        "The clip starts 3 seconds before the detection. The tablet waits a few seconds after the end for the console to finish the recording, then downloads it " +
            "(one at a time, at most 80 MB, and only while the tablet has free space to spare). Clips are never kept: they are deleted when the picture closes, " +
            "anything older than 10 minutes is swept every minute, and all of them are deleted when the app starts. This uses a part of UniFi that is not in its " +
            "documented API; if the console refuses the API key for it, the picture says so and CamDeck stops asking after three tries."
    )
}
