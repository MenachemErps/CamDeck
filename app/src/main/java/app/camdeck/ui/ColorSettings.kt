@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.camdeck.AppState
import app.camdeck.data.ExtraPrefs

/**
 * The colored parts of the home screen that have their own color and strength setting. The [key] of a slot is what is saved (in the
 * extra settings: a color and a strength per key), so a key is never renamed or reused: a saved choice would then land on another part.
 */
enum class TintSlot(val key: String, val group: String, val title: String, val hint: String, val sample: String) {
    TIME("time", "Clock tile", "Time and date", "The block with the clock.", "2:20 pm"),
    HEBREW("hebrew", "Clock tile", "Hebrew date", "The block with the Hebrew date, parsha and holiday.", "Hebrew date"),
    EVENT("event", "Clock tile", "Events", "The block that shows your next event.", "7:30 pm Wedding"),
    CAL_TILE("calTile", "Month calendar tile", "Tile background", "The background of the month calendar. Automatic uses the theme's accent, like the Zmanim card. The text color adjusts so it stays readable.", "December 2026"),
    CAL_DAYS("calDays", "Month calendar tile", "Holiday days", "The tiles behind days with a holiday or Rosh Chodesh in the month grid. Days already past are shown a little softer.", "Chanukah"),
    CAL_SHABBOS("calShabbos", "Month calendar tile", "Shabbos days", "The tile behind each Saturday in the month grid. Automatic is a soft shade of the text color; choose a color to make it stand out, and lower Strength to make it more see-through.", "Shabbos"),
    CAL_TODAY("calToday", "Month calendar tile", "Today", "The tile behind today's date in the month grid.", "13"),
    ZMAN_TILE("zmanTile", "Zmanim card", "Card background", "The background of the Zmanim card.", "Zmanim"),
    ZMAN_CHIPS("zmanChips", "Zmanim card", "Time boxes", "The box around each zman.", "5:40 AM"),
    ZMAN_NEXT("zmanNext", "Zmanim card", "Next time", "The box of the next zman coming up.", "4:28 PM"),
}

/** The fill and the text color to use for one block. */
internal class BlockColors(val fill: Color, val ink: Color)

/** Colors people can pick with one tap. No purple, on purpose. */
private val TINT_CHOICES: List<Pair<String, Color>> = listOf(
    "Blue" to Color(0xFF3D7BD9),
    "Teal" to Color(0xFF1FA89A),
    "Green" to Color(0xFF3FA356),
    "Amber" to Color(0xFFE0A526),
    "Orange" to Color(0xFFE5782F),
    "Red" to Color(0xFFD5453F),
    "Pink" to Color(0xFFD9548F),
    "Slate" to Color(0xFF6B7C93),
    "Gray" to Color(0xFF8A8F98),
)

/**
 * The theme's own colors for a slot when nothing is chosen. The month calendar tile's background is the theme's secondary container (like the
 * Zmanim card), no longer the plain surface it used to be; choose Gray in Settings \u2192 Colors for a neutral tile.
 *
 * The Shabbos day tile is a shade of the text color over the tile (22%), made into one solid color: before, it was a 10% tint of the text color, which
 * on the theme's accent was almost invisible. It is computed from the scheme it is drawn in, so inside the calendar tile it follows the tile's colors.
 */
private fun TintSlot.auto(c: ColorScheme): Pair<Color, Color> = when (this) {
    TintSlot.TIME -> c.primaryContainer to c.onPrimaryContainer
    TintSlot.HEBREW -> c.tertiaryContainer to c.onTertiaryContainer
    TintSlot.EVENT -> c.errorContainer to c.onErrorContainer
    TintSlot.CAL_TILE -> c.secondaryContainer to c.onSecondaryContainer
    TintSlot.CAL_DAYS -> c.tertiaryContainer to c.onTertiaryContainer
    TintSlot.CAL_SHABBOS -> c.onSurface.copy(alpha = 0.22f).compositeOver(c.surfaceContainer.copy(alpha = 1f)) to c.onSurface
    TintSlot.CAL_TODAY -> c.primaryContainer to c.onPrimaryContainer
    TintSlot.ZMAN_TILE -> c.secondaryContainer to c.onSecondaryContainer
    TintSlot.ZMAN_CHIPS -> c.surfaceContainerHigh to c.onSurface
    TintSlot.ZMAN_NEXT -> c.tertiaryContainer to c.onTertiaryContainer
}

/** What the slot is drawn on, which decides whether the text should be dark or light when the fill is see-through. */
private fun TintSlot.backdrop(c: ColorScheme): Color = when (this) {
    TintSlot.CAL_TILE, TintSlot.ZMAN_TILE -> c.background
    TintSlot.ZMAN_CHIPS, TintSlot.ZMAN_NEXT -> c.secondaryContainer
    else -> c.surfaceContainer
}

/** True when a color or a strength below 100% has been chosen for [slot]; otherwise the theme decides. */
internal fun tintCustom(slot: TintSlot): Boolean {
    val x = ExtraPrefs.current
    return x.tintColors.containsKey(slot.key) || (x.tintStrength[slot.key] ?: 100) < 100
}

/**
 * The fill and text color of a block: the color chosen in Settings \u2192 Colors, or the theme's own
 * container color, at the chosen strength. Below 100% the fill lets what is behind it show through, and the
 * text switches to dark or light by how bright the result really is, so it stays readable.
 */
@Composable
internal fun blockColors(slot: TintSlot): BlockColors {
    val scheme = MaterialTheme.colorScheme
    val x = ExtraPrefs.current
    val chosen = x.tintColors[slot.key]?.let { Color(it) }
    val strength = (x.tintStrength[slot.key] ?: 100).coerceIn(10, 100) / 100f
    val (autoFill, autoInk) = slot.auto(scheme)
    val fill = (chosen ?: autoFill).copy(alpha = strength)
    val shown = fill.compositeOver(slot.backdrop(scheme))
    val ink = when {
        chosen == null && strength >= 0.99f -> autoInk
        shown.luminance() > 0.5f -> Color(0xFF111418)
        else -> Color(0xFFF4F7FB)
    }
    return BlockColors(fill, ink)
}

/**
 * Wraps the month calendar tile. The tile always gets its own color scheme now: the tile surface (the color chosen for it, or the theme's accent
 * by default), the text colors that sit on it (dark text on a light tile and the other way round), the soft band behind the weekday names and
 * Shabbos, and, when a color is chosen for them, the holiday cells. Nothing outside the tile changes (its dialogs are drawn outside it). The
 * Shabbos and today tiles take their colors themselves, in the day cell ([TintSlot.CAL_SHABBOS], [TintSlot.CAL_TODAY]).
 *
 * Tonal buttons (the previous / next month arrows, the scan button) get their background from the secondary container, which is also the tile's own
 * default color, so on the default they would have no visible shape. Inside the tile the secondary container is therefore a soft shade of the text
 * color, which is visible on any tile color, chosen or not.
 */
@Composable
internal fun CalendarTint(content: @Composable () -> Unit) {
    val tile = blockColors(TintSlot.CAL_TILE)
    var scheme = MaterialTheme.colorScheme.copy(
        surfaceContainer = tile.fill, onSurface = tile.ink, onSurfaceVariant = tile.ink.copy(alpha = 0.72f),
        surfaceContainerHigh = tile.ink.copy(alpha = 0.10f),
        secondaryContainer = tile.ink.copy(alpha = 0.16f), onSecondaryContainer = tile.ink,
    )
    if (tintCustom(TintSlot.CAL_DAYS)) {
        val c = blockColors(TintSlot.CAL_DAYS)
        scheme = scheme.copy(tertiaryContainer = c.fill, onTertiaryContainer = c.ink)
    }
    MaterialTheme(colorScheme = scheme, typography = MaterialTheme.typography, shapes = MaterialTheme.shapes, content = content)
}

private fun setColor(slot: TintSlot, argb: Int?) = ExtraPrefs.update {
    it.copy(tintColors = if (argb == null) it.tintColors - slot.key else it.tintColors + (slot.key to argb))
}

private fun setStrength(slot: TintSlot, percent: Int) = ExtraPrefs.update {
    it.copy(tintStrength = if (percent >= 100) it.tintStrength - slot.key else it.tintStrength + (slot.key to percent))
}

@Composable
private fun Swatch(color: Color, name: String, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(color)
            .border(if (selected) 3.dp else 1.dp, if (selected) scheme.onSurface else scheme.outlineVariant, CircleShape)
            .clickable(role = Role.RadioButton, onClickLabel = "Use $name", onClick = onClick)
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center
    ) {
        if (selected) Icon(Icons.Filled.Check, null, Modifier.size(20.dp), tint = if (color.luminance() > 0.5f) Color.Black else Color.White)
    }
}

@Composable
fun ColorSettings() {
    val x = ExtraPrefs.current
    SectionHeader("Colors", "Choose the color of each part and how strong it is. Below 100% what is behind it shows through. Automatic keeps the theme color.")
    TintSlot.entries.groupBy { it.group }.forEach { (group, slots) ->
        SectionHeader(group)
        slots.forEach { slot ->
            val chosen = x.tintColors[slot.key]
            val strength = x.tintStrength[slot.key] ?: 100
            SettingsCard {
                Text(slot.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(top = 6.dp))
                Hint(slot.hint)
                FlowRowSimple(
                    listOf<@Composable () -> Unit>({
                        FilterChip(selected = chosen == null, onClick = { setColor(slot, null) }, label = { Text("Automatic") })
                    }) + TINT_CHOICES.map { (name, color) ->
                        @Composable {
                            val rgb = color.toArgb() and 0xFFFFFF
                            Swatch(color, name, chosen != null && (chosen and 0xFFFFFF) == rgb) {
                                setColor(slot, 0xFF000000.toInt() or rgb)
                            }
                        }
                    }
                )
                var hex by remember(chosen) { mutableStateOf(chosen?.let { String.format("%06X", it and 0xFFFFFF) } ?: "") }
                OutlinedTextField(
                    hex,
                    { v ->
                        val t = v.filter { it.isLetterOrDigit() }.take(6).uppercase()
                        hex = t
                        if (t.length == 6) t.toIntOrNull(16)?.let { rgb -> setColor(slot, 0xFF000000.toInt() or rgb) }
                        AppState.touch()
                    },
                    label = { Text("Custom color, hex (for example 2E86AB)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                )
                SliderRow("Strength", strength, 10..100, 5, { "$it%" }) { v -> setStrength(slot, v) }
                val c = blockColors(slot)
                Surface(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(56.dp), shape = MaterialTheme.shapes.large, color = c.fill, contentColor = c.ink) {
                    Box(contentAlignment = Alignment.Center) { Text(slot.sample, fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    }
    SettingsCard {
        OutlinedButton(onClick = { ExtraPrefs.update { it.copy(tintColors = emptyMap(), tintStrength = emptyMap()) } },
            modifier = Modifier.padding(vertical = 6.dp)) { Text("Reset all colors") }
    }
    Hint("The Zmanim colors apply to the Zmanim card. Zmanim shown next to the clock or under the camera keep the theme colors.")
}
