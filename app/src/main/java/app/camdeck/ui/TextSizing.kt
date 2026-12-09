package app.camdeck.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import app.camdeck.data.ExtraPrefs

internal enum class TextArea(val label: String) {
    DASHBOARD("Dashboard text"), SETTINGS("Settings text"),
}

@Composable
internal fun DeckTextSize(area: TextArea, content: @Composable () -> Unit) {
    val base = LocalDensity.current
    val percent = ExtraPrefs.current.textSizes[area.name] ?: 100
    val adjusted = remember(base, percent) {
        if (percent == 100) base else Density(base.density, base.fontScale * percent / 100f)
    }
    CompositionLocalProvider(LocalDensity provides adjusted, content = content)
}

@Composable
internal fun TextSizeSettings() {
    val sizes = ExtraPrefs.current.textSizes
    SectionHeader("Text size", "Change dashboard and settings text independently. This doesn't resize tiles or change text drawn by Android widgets.")
    SettingsCard {
        TextArea.entries.forEach { area ->
            ChoiceRow(area.label, listOf(90 to "Smaller", 100 to "Default", 110 to "Larger", 120 to "Largest"), sizes[area.name] ?: 100) { percent ->
                ExtraPrefs.update { current ->
                    current.copy(textSizes = if (percent == 100) current.textSizes - area.name else current.textSizes + (area.name to percent))
                }
            }
        }
        Hint("If larger text is clipped in a small grid tile, enlarge the tile from Edit home screen.")
    }
}
