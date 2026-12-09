package app.camdeck.ui

import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import app.camdeck.data.ExtraPrefs

internal enum class TextArea(val label: String) {
    DASHBOARD("Dashboard text"), SETTINGS("Settings text"), FACT("Daily fact"), VORT("Friday vort"),
    EVENT_DETAILS("Calendar event details"), PHOTO_VIEWER("Photo viewer"),
    FORECAST("Full weather forecast"), CALENDAR("Full calendar"),
}

private val tileAreas = listOf(
    "clock" to "Clock & Hebrew date", "weather" to "Weather", "month" to "Month calendar",
    "agenda" to "Upcoming events", "zmanim" to "Zmanim card", "music" to "Music player",
    "photos" to "Photos", "camera" to "Camera labels & overlays", "kasa" to "Lighting shortcut",
)
private val sizeOptions = listOf(90 to "Smaller", 100 to "Default", 110 to "Larger", 120 to "Largest")
private val LocalDeviceDensity = compositionLocalOf<Density?> { null }

@Composable
internal fun DeckTextSize(area: TextArea, content: @Composable () -> Unit) {
    val device = LocalDeviceDensity.current ?: LocalDensity.current
    CompositionLocalProvider(LocalDeviceDensity provides device) { ScaledText(area.name, device, content) }
}

@Composable
internal fun HomeTileTextSize(key: String, content: @Composable () -> Unit) {
    if (tileAreas.any { it.first == key }) ScaledText("tile:$key", LocalDensity.current, content) else content()
}

@Composable
private fun ScaledText(key: String, base: Density, content: @Composable () -> Unit) {
    val percent = ExtraPrefs.current.textSizes[key] ?: 100
    val adjusted = remember(base, percent) {
        if (percent == 100) base else Density(base.density, (base.fontScale * percent / 100f).coerceAtMost(maxOf(base.fontScale, 2.5f)))
    }
    CompositionLocalProvider(LocalDensity provides adjusted, content = content)
}

@Composable
internal fun TextSizeSettings() {
    val x = ExtraPrefs.current
    SectionHeader("Text size", "Change dashboard and settings text without resizing the tiles.")
    SettingsCard {
        listOf(TextArea.DASHBOARD, TextArea.SETTINGS).forEach { area -> SizeChoice(area.name, area.label, x.textSizes) }
    }
    SectionHeader("Detail view text", "Set the size for each detail view separately.")
    SettingsCard {
        TextArea.entries.filterNot { it == TextArea.DASHBOARD || it == TextArea.SETTINGS }
            .forEach { area -> SizeChoice(area.name, area.label, x.textSizes) }
    }
    if (x.homeGrid) {
        SectionHeader("Home tile text", "Fine-tune each built-in tile on top of the dashboard text size. Android widgets draw their own text.")
        SettingsCard {
            tileAreas.forEach { (key, label) -> SizeChoice("tile:$key", label, x.textSizes) }
            Hint("If larger text doesn't fit, enlarge the tile from Edit home screen.")
            if (x.textSizes.keys.any { it.startsWith("tile:") }) {
                OutlinedButton(onClick = { ExtraPrefs.update { it.copy(textSizes = it.textSizes.filterKeys { key -> !key.startsWith("tile:") }) } }) { Text("Reset tile text sizes") }
            }
        }
    }
}

@Composable
private fun SizeChoice(key: String, label: String, sizes: Map<String, Int>) {
    ChoiceRow(label, sizeOptions, sizes[key] ?: 100) { percent ->
        ExtraPrefs.update { current -> current.copy(textSizes = if (percent == 100) current.textSizes - key else current.textSizes + (key to percent)) }
    }
}
