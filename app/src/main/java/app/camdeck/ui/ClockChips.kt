package app.camdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

/**
 * The holiday / Rosh Chodesh / Chanukah / parsha entries of the Hebrew date block as small rounded chips instead of one
 * "a · b · c" text line. [items] come from [ClockExtras.buildItems], most important first, so when there is no room the
 * last ones (the parsha first) are the ones left out: at most [maxLines] rows are drawn and a chip is never cut in two.
 *
 * Only used where the block has room for it. When the Hebrew block shares its row with the event block (the "tight"
 * clock) it is only 60-85 dp wide for text; a chip's padding then costs about a whole item, so the caller keeps the
 * one-line text there instead.
 *
 * With Hebrew letters ([rtl]) the chips flow from the right edge, otherwise from the left, whatever the tablet's own
 * layout direction is (the Hebrew block already lines its date up that way). The chips use the block's own text color
 * [ink] at low strength, so they follow the color the person picked in Settings → Colors, in Light and Dark.
 * [showDots]: the Chanukah chip also shows eight dots, one per candle of the day, but only when they fit beside its text.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ClockExtraChips(items: List<ClockExtras.Item>, ink: Color, fontSize: TextUnit, rtl: Boolean, maxLines: Int, showDots: Boolean) {
    val direction = if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(LocalLayoutDirection provides direction) {
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
            maxLines = maxLines,
        ) {
            items.forEach { ClockChip(it, ink, fontSize, rtl, showDots) }
        }
    }
}

@Composable
private fun ClockChip(item: ClockExtras.Item, ink: Color, fontSize: TextUnit, rtl: Boolean, showDots: Boolean) {
    val label: @Composable () -> Unit = {
        Text(Bidi.join(listOf(item.text), "", rtl), fontSize = fontSize, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    val day = item.chanukahDay
    Surface(shape = CircleShape, color = ink.copy(alpha = 0.14f), contentColor = ink) {
        Box(Modifier.padding(horizontal = 7.dp, vertical = 1.dp)) {
            if (showDots && day != null) TextAndDots(label) { CandleDots(day, ink) } else label()
        }
    }
}

/** Eight small dots, the first [day] of them solid (the candles of that day of Chanukah) and the rest faint. */
@Composable
private fun CandleDots(day: Int, ink: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        for (i in 1..8) Box(Modifier.size(5.dp).background(if (i <= day) ink else ink.copy(alpha = 0.28f), CircleShape))
    }
}

/**
 * The chip's text with the candle dots after it, but only when the dots fit beside the whole text: a squeezed row of
 * dots would show the wrong number of candles, so then the text is shown alone.
 */
@Composable
private fun TextAndDots(text: @Composable () -> Unit, dots: @Composable () -> Unit) {
    Layout(content = { text(); dots() }) { measurables, constraints ->
        val gap = 5.dp.roundToPx()
        val t = measurables[0].measure(constraints.copy(minWidth = 0, minHeight = 0))
        val d = measurables[1].measure(Constraints())
        val withDots = !constraints.hasBoundedWidth || t.width + gap + d.width <= constraints.maxWidth
        val width = if (withDots) t.width + gap + d.width else t.width
        val height = if (withDots) maxOf(t.height, d.height) else t.height
        layout(width, height) {
            t.placeRelative(0, (height - t.height) / 2)
            if (withDots) d.placeRelative(t.width + gap, (height - d.height) / 2)
        }
    }
}
