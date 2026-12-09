package app.camdeck.ui

import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import app.camdeck.data.ExtraPrefs

internal enum class TextArea(val label: String) {
    DASHBOARD("Dashboard text"), SETTINGS("Settings text"), FACT("Daily fact"), VORT("Friday vort"),
    EVENT_DETAILS("Calendar event details"), PHOTO_VIEWER("Photo viewer"),
    FORECAST("Full weather forecast"), CALENDAR("Full calendar"), EVENT_EDITOR("Add or edit an event"),
}

internal enum class ClockText(val label: String) {
    TIME("Time"), DATE("Civil date"), HEBREW("Hebrew date"), PARSHA("Parsha and holidays"),
    EVENTS("Upcoming events"), ZMANIM("Zmanim");
    val key: String get() = "clock:$name"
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

internal fun ClockText.scale(sizes: Map<String, Int>): Float = (sizes[key] ?: 100).coerceIn(90, 120) / 100f

@Composable
internal fun ClockLineTextSize(line: ClockText, content: @Composable () -> Unit) {
    ScaledText(line.key, LocalDensity.current, content)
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
            ResetSizes("Reset tile text sizes", "tile:", x.textSizes)
        }
        var expanded by remember { mutableStateOf(false) }
        SectionHeader("Grid clock text", "Adjust individual lines in both clock tile shapes. Classic mode uses the dashboard text size.")
        SettingsCard {
            SwitchRow("Show individual clock text controls", null, expanded) { expanded = it }
            if (expanded) {
                ClockText.entries.forEach { line -> SizeChoice(line.key, line.label, x.textSizes) }
                ResetSizes("Reset clock line sizes", "clock:", x.textSizes)
            }
        }
    }
}

@Composable
private fun ResetSizes(label: String, prefix: String, sizes: Map<String, Int>) {
    if (sizes.keys.any { it.startsWith(prefix) }) OutlinedButton(onClick = {
        ExtraPrefs.update { current -> current.copy(textSizes = current.textSizes.filterKeys { !it.startsWith(prefix) }) }
    }) { Text(label) }
}

@Composable
private fun SizeChoice(key: String, label: String, sizes: Map<String, Int>) {
    ChoiceRow(label, sizeOptions, sizes[key] ?: 100) { percent ->
        ExtraPrefs.update { current -> current.copy(textSizes = if (percent == 100) current.textSizes - key else current.textSizes + (key to percent)) }
    }
}
