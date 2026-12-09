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

/** The colored blocks on the clock tile that have their own color and strength setting. */
enum class TintSlot(val key: String, val title: String, val hint: String, val sample: String) {
    TIME("time", "Time and date", "The block with the clock.", "2:20 pm"),
    HEBREW("hebrew", "Hebrew date", "The block with the Hebrew date, parsha and holiday.", "Hebrew date"),
    EVENT("event", "Events", "The block that shows your next event.", "7:30 pm Wedding"),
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

private fun TintSlot.auto(c: ColorScheme): Pair<Color, Color> = when (this) {
    TintSlot.TIME -> c.primaryContainer to c.onPrimaryContainer
    TintSlot.HEBREW -> c.tertiaryContainer to c.onTertiaryContainer
    TintSlot.EVENT -> c.errorContainer to c.onErrorContainer
}

/**
 * The fill and text color of a clock-tile block: the color chosen in Settings \u2192 Colors, or the theme's own
 * container color, at the chosen strength. Below 100% the fill lets the tile behind it show through, and the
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
    val shown = fill.compositeOver(scheme.surfaceContainer)
    val ink = when {
        chosen == null && strength >= 0.99f -> autoInk
        shown.luminance() > 0.5f -> Color(0xFF111418)
        else -> Color(0xFFF4F7FB)
    }
    return BlockColors(fill, ink)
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
    SectionHeader("Colors", "Choose the color of each block on the clock tile and how strong it is. Below 100% the tile behind it shows through.")
    TintSlot.entries.forEach { slot ->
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
    SettingsCard {
        OutlinedButton(onClick = { ExtraPrefs.update { it.copy(tintColors = emptyMap(), tintStrength = emptyMap()) } },
            modifier = Modifier.padding(vertical = 6.dp)) { Text("Reset all colors") }
    }
    Hint("These colors apply to the clock tile. The preview sits on the same background as the tile.")
}
