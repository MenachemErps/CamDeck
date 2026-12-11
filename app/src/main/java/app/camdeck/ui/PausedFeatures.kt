package app.camdeck.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Features that are built but not finished or tested on a real device. Each one stays hidden until it is switched on in
 * Settings \u2192 Paused features. Switching one off only hides it: nothing is deleted, and work that is already running in the
 * background (for example a disc being saved to the network) carries on.
 *
 * Kept in its own small preferences file so it needs no change to the settings format, the export or the backup.
 */
object PausedFeatures {
    private const val FILE = "paused_features"
    private const val KEY_RIP = "rip_cds"
    private val rip = MutableStateFlow(false)
    @Volatile private var loaded = false

    /** True when the CD ripper (the player's Rip CDs tab and its settings) is switched on. Off by default. */
    fun ripCds(context: Context): StateFlow<Boolean> {
        load(context)
        return rip.asStateFlow()
    }

    fun setRipCds(context: Context, on: Boolean) {
        load(context)
        rip.value = on
        prefs(context).edit().putBoolean(KEY_RIP, on).apply()
    }

    private fun load(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            rip.value = prefs(context).getBoolean(KEY_RIP, false)
            loaded = true
        }
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}

/** Whether Rip CDs is switched on; redraws the caller when it changes. */
@Composable
internal fun rememberRipCdsOn(): Boolean {
    val context = LocalContext.current
    val flow = remember { PausedFeatures.ripCds(context) }
    val on by flow.collectAsState()
    return on
}

/** Settings \u2192 Paused features. The settings of a feature appear only while it is switched on. */
@Composable
internal fun PausedFeaturesSection() {
    val context = LocalContext.current
    val rip = rememberRipCdsOn()
    SectionHeader("Paused features", "Built, but not finished or tested yet. They stay out of the way until you switch them on here.")
    SettingsCard {
        SwitchRow("Rip CDs", "Adds a Rip CDs tab to the music player, and its settings below. Needs a USB CD drive.", rip) { v ->
            PausedFeatures.setRipCds(context, v)
        }
        Hint(
            "Switching it off only hides it. Nothing that was ripped is deleted, and a disc that is already being ripped or saved " +
                "carries on with its notification. Switch it back on to see it."
        )
    }
    if (rip) RipSettings()
}
