@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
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

@Composable
fun SectionHeader(title: String, subtitle: String? = null) {
    Column(Modifier.padding(top = 12.dp, bottom = 4.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() })
        if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Card(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface)) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 10.dp), content = content)
    }
}

@Composable
fun SwitchRow(title: String, subtitle: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
        .heightIn(min = 48.dp).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
fun SliderRow(title: String, value: Int, range: IntRange, step: Int = 1,
    format: (Int) -> String = { it.toString() }, onChange: (Int) -> Unit) {
    var v by remember(value, range) { mutableFloatStateOf(value.coerceIn(range).toFloat()) }
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            Text(format(v.roundToInt()), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        val steps = ((range.last - range.first) / step - 1).coerceAtLeast(0)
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

@Composable
fun CheckRow(title: String, detail: String, ok: Boolean?, button: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        val color = when (ok) {
            true -> Palette.Good
            false -> MaterialTheme.colorScheme.error
            null -> Palette.Warn
        }
        Box(Modifier.size(12.dp).background(color, CircleShape))
        Spacer(Modifier.width(14.dp))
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

@Composable
fun ThinDivider() { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant) }

@Composable
fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 6.dp))
}

@Composable
fun SpacerV(h: Int) = Spacer(Modifier.height(h.dp))
