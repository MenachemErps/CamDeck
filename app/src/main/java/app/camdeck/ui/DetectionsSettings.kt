package app.camdeck.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.data.AppSettings
import app.camdeck.motion.LocalMotionPrefs
import app.camdeck.protect.CrossPick
import app.camdeck.protect.DetectionCrossMerge
import app.camdeck.protect.DetectionCrossPrefs
import app.camdeck.protect.DetectionGroupPrefs
import app.camdeck.protect.ProtectEvents
import app.camdeck.protect.ProtectPrefs

/**
 * Settings \u2192 Cameras \u2192 Detections: everything the detection strip does that is the same whether the pictures come from UniFi Protect, from this
 * tablet's own movement detection, or both. Before, it was split: the side, keep time, how many are shown and the close time were on the UniFi page (and
 * only shown on the movement page when UniFi was off), the "one visit" choice was on the UniFi page only, and there was nothing for the two sources
 * together. Now this page has all of it once, and the UniFi page and the movement page keep only what belongs to them (the connection and the key; the
 * cameras' zones, sensitivity and naming).
 *
 * All of these are saved where they always were; moving them here changes nothing that was chosen.
 */
@Composable
fun DetectionsSettings(s: AppSettings) {
    val context = LocalContext.current
    remember { ProtectPrefs.init(context); LocalMotionPrefs.init(context); DetectionGroupPrefs.load(); DetectionCrossPrefs.load(); true }
    val cfg by ProtectPrefs.config.collectAsState()
    val motion by LocalMotionPrefs.config.collectAsState()
    val cams by ProtectEvents.cameras.collectAsState()
    val status by ProtectEvents.status.collectAsState()
    val crossOn by DetectionCrossPrefs.on.collectAsState()
    val crossSec by DetectionCrossPrefs.windowSec.collectAsState()
    val crossPick by DetectionCrossPrefs.pick.collectAsState()
    val tabletCameras = s.cameras.count { motion[it.id]?.enabled == true }
    // Cameras with both sources on whose UniFi detections can't be told apart from another Protect camera's yet.
    val unmatched = if (cfg.ready) {
        s.cameras.filter { c -> motion[c.id]?.enabled == true && cfg.linkFor(c.id) == "*" && !DetectionCrossMerge.canMatch("*", cams.size) }.map { it.name }
    } else {
        emptyList()
    }

    SectionHeader(
        "Detections",
        "The detection strip beside the camera, for UniFi Protect, for this tablet's own movement detection, or both. The settings they share are here; the connection to UniFi and the zones for movement detection are on their own pages."
    )
    SettingsCard {
        Text("Sources", color = Palette.Text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        SwitchRow("Show UniFi detections", "Off: CamDeck doesn't connect to UniFi Protect at all. The console address, API key and the Protect camera for each CamDeck camera are on the UniFi detections page.", cfg.enabled) { v ->
            ProtectPrefs.update { it.copy(enabled = v) }
        }
        Hint(
            "UniFi: " + when {
                !cfg.enabled -> "off."
                !cfg.ready -> "on, but the console address and the API key are not both set yet."
                else -> status
            }
        )
        Hint(
            "This tablet: " + if (tabletCameras == 0) {
                "movement detection is off for every camera. It is switched on for each camera on the Movement detection on this tablet page."
            } else {
                "movement detection is on for $tabletCameras of ${s.cameras.size} camera(s)."
            }
        )
        ThinDivider()
        SwitchRow("People only", "UniFi's detections: off also shows vehicles, animals, packages, doorbell rings and plain motion. What this tablet's movement detection shows is set under What moved on its page.", cfg.peopleOnly) { v ->
            ProtectPrefs.update { it.copy(peopleOnly = v) }
        }
    }
    SettingsCard {
        Text("The strip", color = Palette.Text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        DetectionStripSettings()
    }
    if (cfg.enabled) {
        SettingsCard {
            Text("Video clips", color = Palette.Text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            ClipSettings()
        }
    }
    SettingsCard {
        Text("One visit, several pictures", color = Palette.Text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        DetectionGroupSettings()
    }
    SettingsCard {
        Text("The same moment from UniFi and this tablet", color = Palette.Text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        SwitchRow(
            "Show one picture when both see the same moment",
            "When UniFi and this tablet's movement detection both report something within a few seconds of each other, only one of them is shown.",
            crossOn
        ) { v -> DetectionCrossPrefs.setOn(v) }
        if (crossOn) {
            SliderRow("Count them as the same moment when they are within", crossSec, DetectionCrossMerge.WINDOW_RANGE, 1, { "$it s" }) { v -> DetectionCrossPrefs.setWindow(v) }
            ChoiceRow(
                "Show",
                listOf(CrossPick.UNIFI to "UniFi's", CrossPick.TABLET to "The tablet's", CrossPick.FIRST to "Whichever came first"),
                crossPick
            ) { v -> DetectionCrossPrefs.setPick(v) }
        }
        Hint(
            "This only does anything for a camera that has both on. If the one that is shown has no picture (a snapshot that didn't come) and the other one has, it shows the other one's picture. " +
                "Detections of the same kind never hide each other here: UniFi's own detections of one visit are combined by the option above, and the tablet's have their quiet time. " +
                "The hidden detection is still kept on the tablet; this only chooses what the strip shows."
        )
        if (unmatched.isNotEmpty()) {
            Text(
                "Not compared yet for " + unmatched.joinToString(", ") + ": UniFi's detections on these cameras come from all of Protect's cameras, and CamDeck can't tell which one is this camera's. " +
                    "Choose the Protect camera for each of them under Detections on <camera> on the UniFi detections page (Test connection first), and they are compared.",
                color = Palette.Warn, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
    Hint("Tap a detection in the strip to see it larger. If something doesn't show, the live status on the UniFi detections page says what the console sends and why events were skipped.")
}
