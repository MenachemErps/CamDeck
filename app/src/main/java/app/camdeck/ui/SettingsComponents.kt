@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.camdeck.data.ExtraPrefs
import app.camdeck.data.Placement
import kotlin.math.roundToInt

/*
 * The parts every Settings page is built from, in the style of Material 3 and of the Pixel's Settings app (see docs/settings-material.md):
 * grouped content sits in rounded containers (24 dp, the same big corner as the page list, [SettingsLook.OUTER_DP]) on the plain background; a section
 * title is small and in the primary color; a switch shows a check in its thumb while it is on; a slider shows its value in a small pill. The names and
 * parameters of these functions are what every page calls, so they did not change: only how they look.
 *
 * Dec 16: a status row ([CheckRow]) shows its state as an icon with a spoken label (a check, a warning, an info mark) and not as a colored dot
 * alone, which colour-blind users and TalkBack could not tell apart; a slider with many steps ([SliderRow]) is continuous, with no tick for every
 * step (it still snaps to its step).
 */

/** The most steps a slider shows tick marks for. A slider with more is drawn without ticks (M3 shows ticks only for a few choices). */
private const val MAX_TICKS = 12

/** A section title, as in a Material 3 list: small, in the primary color, with an optional line of explanation under it. */
@Composable
fun SectionHeader(title: String, subtitle: String? = null) {
    Column(Modifier.padding(start = 8.dp, top = 16.dp, bottom = 4.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { heading() })
        if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A group of settings in one rounded container (a filled card with no shadow), like a block of rows in the Pixel's Settings. */
@Composable
fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(SettingsLook.OUTER_DP.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface)) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), content = content)
    }
}

/** A switch row: the name, an optional explanation, and a Material 3 switch that shows a check while it is on. The whole row toggles it. */
@Composable
fun SwitchRow(title: String, subtitle: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
        .heightIn(min = 56.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(16.dp))
        Switch(
            checked = checked, onCheckedChange = null,
            thumbContent = if (checked) {
                { Icon(Icons.Filled.Check, contentDescription = null, Modifier.size(SwitchDefaults.IconSize)) }
            } else null
        )
    }
}

/**
 * A slider row: the name, the chosen value in a small pill (the secondary container), and the slider. The value is saved when the finger is lifted.
 * With more than [MAX_TICKS] steps the slider has no tick marks (one dot per step was a long row of dots); it still snaps to [step].
 */
@Composable
fun SliderRow(title: String, value: Int, range: IntRange, step: Int = 1,
    format: (Int) -> String = { it.toString() }, onChange: (Int) -> Unit) {
    var v by remember(value, range) { mutableFloatStateOf(value.coerceIn(range).toFloat()) }
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer) {
                Text(format(v.roundToInt()), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
            }
        }
        val allSteps = ((range.last - range.first) / step - 1).coerceAtLeast(0)
        val steps = if (allSteps > MAX_TICKS) 0 else allSteps
        Slider(value = v,
            onValueChange = { v = (((it - range.first) / step).roundToInt() * step + range.first).coerceIn(range).toFloat() },
            onValueChangeFinished = { onChange(v.roundToInt()) },
            valueRange = range.first.toFloat()..range.last.toFloat(), steps = steps)
    }
}

@Composable
fun <T> ChoiceRow(title: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    // Placement is the classic dashboard's Side/Above/Below/Hidden enum. Other choices,
    // including Zmanim field destinations (ZSpot), remain available in grid mode.
    if (selected is Placement && ExtraPrefs.current.homeGrid) {
        Hint("$title: move or remove the tile in Edit home screen. Classic placement is kept for when you switch back.")
        return
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(8.dp))
        FlowRowSimple(options.map { (value, label) ->
            @Composable {
                val isSel = value == selected
                FilterChip(selected = isSel, onClick = { onSelect(value) }, label = { Text(label) },
                    leadingIcon = if (isSel) {
                        { Icon(Icons.Filled.Check, contentDescription = null, Modifier.size(FilterChipDefaults.IconSize)) }
                    } else null)
            }
        })
    }
}

/** Minimal wrapping row, with logical start/end placement for RTL. */
@Composable
fun FlowRowSimple(items: List<@Composable () -> Unit>) {
    androidx.compose.ui.layout.Layout(content = { items.forEach { it() } }) { measurables, constraints ->
        val gap = 8.dp.roundToPx()
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        var x = 0
        var y = 0
        var rowH = 0
        var width = constraints.minWidth
        val positions = placeables.map { p ->
            if (x > 0 && x + p.width > constraints.maxWidth) {
                x = 0
                y += rowH + gap
                rowH = 0
            }
            val pos = x to y
            width = maxOf(width, x + p.width)
            x += p.width + gap
            rowH = maxOf(rowH, p.height)
            pos
        }
        val measuredWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else width
        layout(measuredWidth, (y + rowH).coerceIn(constraints.minHeight, constraints.maxHeight)) {
            placeables.forEachIndexed { i, p -> p.placeRelative(positions[i].first, positions[i].second) }
        }
    }
}

/**
 * A status row: [ok] true = fine (a check), false = a problem (a warning), null = not known yet or needs a look (an info mark). The state is the
 * icon's shape and its spoken label as well as its color, so it is not lost to color blindness or a screen reader.
 */
@Composable
fun CheckRow(title: String, detail: String, ok: Boolean?, button: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        val color = when (ok) {
            true -> Palette.Good
            false -> MaterialTheme.colorScheme.error
            null -> Palette.Warn
        }
        val icon = when (ok) {
            true -> Icons.Filled.CheckCircle
            false -> Icons.Filled.Warning
            null -> Icons.Filled.Info
        }
        val state = when (ok) {
            true -> "OK"
            false -> "Problem"
            null -> "Needs a look"
        }
        Icon(icon, contentDescription = state, tint = color, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (button != null) {
            Spacer(Modifier.width(10.dp))
            FilledTonalButton(onClick = onClick) { Text(button) }
        }
    }
}

/** A thin line between rows of one container, softer than before so it doesn't cut the rounded block into pieces. */
@Composable
fun ThinDivider() { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)) }

@Composable
fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 6.dp))
}

@Composable
fun SpacerV(h: Int) = Spacer(Modifier.height(h.dp))
