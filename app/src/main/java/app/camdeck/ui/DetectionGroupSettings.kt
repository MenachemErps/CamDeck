package app.camdeck.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import app.camdeck.protect.DetectionGroupPrefs
import app.camdeck.protect.DetectionGrouping
import app.camdeck.protect.GroupMode

/**
 * Settings \u2192 Cameras \u2192 Detections: what to show when Protect sends more than one detection for one visit. Rows for the Detections page's
 * "One visit, several pictures" card. See [DetectionGrouping] for what counts as one visit. (UniFi's against this tablet's is the next card,
 * [DetectionCrossPrefs].)
 */
@Composable
fun DetectionGroupSettings() {
    remember { DetectionGroupPrefs.load(); true }
    val mode by DetectionGroupPrefs.mode.collectAsState()
    val sec by DetectionGroupPrefs.windowSec.collectAsState()
    ChoiceRow(
        "Several detections for one visit",
        listOf(
            GroupMode.ALL to "Show all of them",
            GroupMode.FIRST to "Show only the first",
            GroupMode.LATEST to "Show only the latest",
        ),
        mode
    ) { v -> DetectionGroupPrefs.setMode(v) }
    if (mode != GroupMode.ALL) {
        SliderRow(
            "Count detections as one visit when they are within", sec, DetectionGrouping.WINDOW_RANGE, 10,
            { if (it % 60 == 0) "${it / 60} min" else "$it s" }
        ) { v -> DetectionGroupPrefs.setWindow(v) }
    }
    Hint(
        "Protect often sends two or more detections of the same camera a few seconds apart for one person walking by, each with its own picture. " +
            "With only the first or only the latest, UniFi's detections of one camera within the time above count as one visit and one picture is shown, " +
            "and the Most shown at once number counts visits, not pictures. Different cameras are never combined. This is about UniFi's detections " +
            "among themselves; the next card is about UniFi's against this tablet's."
    )
}
