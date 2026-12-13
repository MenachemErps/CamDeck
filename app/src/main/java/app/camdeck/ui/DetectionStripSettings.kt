package app.camdeck.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import app.camdeck.protect.DetectionLimits
import app.camdeck.protect.ProtectPrefs
import app.camdeck.protect.StripSide

/**
 * The settings of the detection strip, shared by the UniFi detections card and the movement-detection card so they can't drift apart:
 * which side, how long a detection is kept (30 minutes up to 24 hours), how many are shown (2 to 30) and when the big picture closes.
 * Needs [ProtectPrefs.init] to have run (both cards do it).
 *
 * Longer and bigger costs memory and storage, so both are bounded by [DetectionLimits]: at most 48 MB of pictures are held in memory (the
 * oldest are dropped first if a long list of big pictures doesn't fit) and at most 120 are saved on the tablet.
 */
@Composable
fun DetectionStripSettings() {
    val cfg by ProtectPrefs.config.collectAsState()
    ChoiceRow("Strip on the", listOf(StripSide.LEFT to "Left", StripSide.RIGHT to "Right"), cfg.side) { v ->
        ProtectPrefs.update { it.copy(side = v) }
    }
    ChoiceRow(
        "Keep each detection for",
        DetectionLimits.keepChoices(cfg.keepMinutes).map { it to DetectionLimits.keepLabel(it) },
        cfg.keepMinutes
    ) { v -> ProtectPrefs.update { it.copy(keepMinutes = v) } }
    SliderRow("Most shown at once", cfg.maxShown, DetectionLimits.MIN_SHOWN..DetectionLimits.MAX_SHOWN, 1) { v ->
        ProtectPrefs.update { it.copy(maxShown = v) }
    }
    SliderRow("Close the big picture after", cfg.closeSeconds, 5..300, 5, { if (it % 60 == 0) "${it / 60} min" else "$it s" }) { v ->
        ProtectPrefs.update { it.copy(closeSeconds = v) }
    }
    Hint(
        "Up to 30 detections per camera can show, scrolling, and they can be kept for up to 24 hours, so you can see who came while you were out. " +
            "The strip scrolls back to the newest by itself after the time above. Keeping a lot uses memory and some storage on this tablet: at most 48 MB of " +
            "pictures are held in memory (the oldest are let go first if a long list of big pictures doesn't fit) and at most 120 are saved, roughly 5 to 15 MB " +
            "(an estimate). With one picture per visit chosen below, the number counts visits."
    )
}
