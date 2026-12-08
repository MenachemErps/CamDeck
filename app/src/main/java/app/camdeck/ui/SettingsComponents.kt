@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

@Composable
fun SectionHeader(title: String, subtitle: String? = null) {
    Column(Modifier.padding(top = 8.dp, bottom = 4.dp)) {
        Text(title, color = Palette.Text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        if (subtitle != null) Text(subtitle, color = Palette.TextDim, fontSize = 14.sp)
    }
}

@Composable
fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Palette.Card)
            .border(1.dp, Palette.Stroke, RoundedCornerShape(18.dp))
            .padding(horizontal = 18.dp, vertical = 10.dp),
        content = content
    )
}

@Composable
fun SwitchRow(title: String, subtitle: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Palette.Text, fontSize = 16.sp)
            if (subtitle != null) Text(subtitle, color = Palette.TextDim, fontSize = 13.sp)
        }
        Switch(
            checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = Palette.Accent)
        )
    }
}

@Composable
fun SliderRow(
    title: String,
    value: Int,
    range: IntRange,
    step: Int = 1,
    format: (Int) -> String = { it.toString() },
    onChange: (Int) -> Unit,
) {
    var v by remember(value) { mutableFloatStateOf(value.toFloat()) }
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(title, color = Palette.Text, fontSize = 16.sp, modifier = Modifier.weight(1f))
            Text(format(v.roundToInt()), color = Palette.Accent, fontSize = 15.sp)
        }
        val steps = ((range.last - range.first) / step - 1).coerceAtLeast(0)
        Slider(
            value = v,
            onValueChange = { v = (((it - range.first) / step).roundToInt() * step + range.first).toFloat() },
            onValueChangeFinished = { onChange(v.roundToInt()) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = steps,
            colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent)
        )
    }
}

@Composable
fun <T> ChoiceRow(title: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(title, color = Palette.Text, fontSize = 16.sp)
        Spacer(Modifier.height(8.dp))
        FlowRowSimple(options.map { (value, label) ->
            @Composable {
                val isSel = value == selected
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (isSel) Palette.Accent else Palette.CardHi)
                        .clickable { onSelect(value) }
                        .padding(horizontal = 16.dp, vertical = 9.dp)
                ) {
                    Text(label, color = if (isSel) Color(0xFF00131F) else Palette.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
        })
    }
}

/** Minimal wrapping row (avoids depending on experimental FlowRow). */
@Composable
fun FlowRowSimple(items: List<@Composable () -> Unit>) {
    androidx.compose.ui.layout.Layout(
        content = { items.forEach { it() } }
    ) { measurables, constraints ->
        val gap = 8.dp.roundToPx()
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        var x = 0
        var y = 0
        var rowH = 0
        val positions = placeables.map { p ->
            if (x > 0 && x + p.width > constraints.maxWidth) {
                x = 0
                y += rowH + gap
                rowH = 0
            }
            val pos = x to y
            x += p.width + gap
            rowH = maxOf(rowH, p.height)
            pos
        }
        val height = y + rowH
        layout(constraints.maxWidth, height) {
            placeables.forEachIndexed { i, p -> p.place(positions[i].first, positions[i].second) }
        }
    }
}

/** Checklist line: status dot, explanation, and a button to the right system screen. */
@Composable
fun CheckRow(title: String, detail: String, ok: Boolean?, button: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        val color = when (ok) {
            true -> Palette.Good
            false -> Palette.Bad
            null -> Palette.Warn
        }
        Box(Modifier.size(12.dp).background(color, CircleShape))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Palette.Text, fontSize = 16.sp)
            Text(detail, color = Palette.TextDim, fontSize = 13.sp)
        }
        if (button != null) {
            Spacer(Modifier.width(10.dp))
            OutlinedButton(onClick = onClick) { Text(button) }
        }
    }
}

@Composable
fun ThinDivider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Stroke))
}

@Composable
fun Hint(text: String) {
    Text(text, color = Palette.TextDim, fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp), lineHeight = 18.sp)
}

@Composable
fun SpacerV(h: Int) = Spacer(Modifier.height(h.dp))
