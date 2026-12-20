package app.camdeck.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import app.camdeck.AppState
import androidx.compose.ui.platform.LocalConfiguration
import app.camdeck.data.ExpressiveLayout
import app.camdeck.data.DeckPreset
import app.camdeck.data.ExtraPrefs
import kotlinx.coroutines.delay

internal val expressive: Boolean get() = ExtraPrefs.current.expressive

/** Use the app window in dp so split screen, rotation and display scaling are respected. */
internal val standardExpressive: Boolean
    @Composable get() {
        val prefs = ExtraPrefs.current
        val window = LocalConfiguration.current
        return prefs.expressive && !prefs.expressiveLayout.compact(
            window.screenWidthDp, window.screenHeightDp, window.fontScale
        )
    }

/** Mix opaque tones from the preset without modifying any of the user's tile overrides. */
internal fun presetScheme(preset: DeckPreset, base: ColorScheme): ColorScheme {
    val (bg, accent) = when (preset) {
        DeckPreset.CURRENT -> return base
        DeckPreset.PIXEL_DARK -> Color(0xFF141318) to Color(0xFFD0BCFF)
        DeckPreset.OCEAN -> Color(0xFF061526) to Color(0xFF83D1FF)
        DeckPreset.FOREST -> Color(0xFF0A1813) to Color(0xFF85E4B4)
        DeckPreset.AMOLED -> Color.Black to Color(0xFFB6EBFF)
        DeckPreset.WARM -> Color(0xFF201512) to Color(0xFFFFBD97)
        DeckPreset.PIXEL_LIGHT -> Color(0xFFFCF8FF) to Color(0xFF4855A5)
    }
    fun tone(amount: Float) = lerp(bg, accent, amount)
    val light = preset == DeckPreset.PIXEL_LIGHT
    val ink = if (light) Color(0xFF191925) else Color(0xFFF6F4FA)
    val muted = lerp(bg, ink, 0.75f)
    return base.copy(
        background = bg, onBackground = ink, surface = bg, onSurface = ink,
        surfaceContainerLowest = bg, surfaceContainerLow = tone(.055f), surfaceContainer = tone(.10f),
        surfaceContainerHigh = tone(.15f), surfaceContainerHighest = tone(.20f),
        surfaceVariant = tone(.16f), onSurfaceVariant = muted,
        outline = lerp(bg, ink, .56f), outlineVariant = lerp(bg, ink, .28f),
        primary = accent, onPrimary = bg, primaryContainer = tone(.30f), onPrimaryContainer = ink,
        secondary = lerp(accent, ink, .4f), onSecondary = bg,
        secondaryContainer = tone(.19f), onSecondaryContainer = ink,
        tertiary = lerp(accent, ink, .2f), onTertiary = bg,
        tertiaryContainer = tone(.24f), onTertiaryContainer = ink, surfaceTint = accent
    )
}

@Composable
internal fun ExpressiveSettings() {
    val prefs = ExtraPrefs.current
    SwitchRow("Material 3 Expressive", "Turn off to restore your usual appearance.", prefs.expressive) { enabled ->
        ExtraPrefs.update { it.copy(expressive = enabled) }
    }
    if (!prefs.expressive) return
    ChoiceRow("Dashboard spacing", ExpressiveLayout.entries.map { it to it.title }, prefs.expressiveLayout) { layout ->
        ExtraPrefs.update { it.copy(expressiveLayout = layout) }
    }
    Hint(if (standardExpressive) "Standard uses wider spacing and a floating toolbar on the grid."
        else "Compact keeps the original spacing and clock sizes, separates the pencil and gear on the grid, and reduces motion.")
    ChoiceRow("Color preset", DeckPreset.entries.map { it to it.title }, prefs.expressivePreset) { preset ->
        ExtraPrefs.update { it.copy(expressivePreset = preset) }
    }
    val c = MaterialTheme.colorScheme
    Surface(color = c.background, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Surface(Modifier.weight(1f), color = c.primaryContainer, shape = MaterialTheme.shapes.medium) {
                Text("10:24", Modifier.padding(12.dp), style = MaterialTheme.typography.headlineMedium)
            }
            Surface(Modifier.weight(1f), color = c.primary, shape = MaterialTheme.shapes.medium) {
                Text("Next zman", Modifier.padding(12.dp), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
    ThinDivider()
}

/** A single entry transition. No outgoing camera or settings tree is kept alive. */
@Composable
internal fun Modifier.deckEntry(key: Any?, start: Float = .94f): Modifier {
    if (!standardExpressive) return this
    val fraction = remember(key) { Animatable(0f) }
    LaunchedEffect(fraction) { fraction.animateTo(1f, tween(210)) }
    return graphicsLayer {
        alpha = .4f + .6f * fraction.value
        scaleX = start + (1f - start) * fraction.value
        scaleY = scaleX
    }
}

@Composable
internal fun HomeTools(attention: Boolean, settings: () -> Unit, edit: () -> Unit, modifier: Modifier) {
    var idle by remember { mutableStateOf(false) }
    LaunchedEffect(attention) {
        idle = false
        while (!attention) {
            idle = AppState.idleMs() >= 6000
            delay(500)
        }
    }
    val opacity by animateFloatAsState(if (idle) .42f else 1f, tween(300), label = "Home tools")
    val c = MaterialTheme.colorScheme
    Surface(modifier.graphicsLayer { alpha = opacity }, shape = RoundedCornerShape(50),
        color = c.surfaceContainerHigh, shadowElevation = 3.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val interaction = remember { MutableInteractionSource() }
            val pressed by interaction.collectIsPressedAsState()
            val corner by animateIntAsState(if (pressed) 50 else 32, label = "Edit shape")
            FilledTonalIconButton(onClick = edit, interactionSource = interaction,
                shape = RoundedCornerShape(percent = corner)) {
                Icon(Icons.Filled.Edit, "Edit home screen")
            }
            GearButton(attention, settings)
        }
    }
}
