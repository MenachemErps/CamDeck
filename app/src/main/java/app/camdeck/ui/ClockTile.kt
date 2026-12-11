package app.camdeck.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.data.AppSettings
import app.camdeck.data.ExtraPrefs
import app.camdeck.info.WeatherRepository
import kotlin.math.roundToInt

/**
 * The clock tile of the home grid. The settings gear is not part of it any more: the grid draws it once in its top-right
 * corner, so the blocks here get the whole width. [setupIncomplete] is kept in the signature for the callers.
 */
@Suppress("UNUSED_PARAMETER")
@Composable
internal fun ClockTileBar(s: AppSettings, updateReady: Boolean, setupIncomplete: Boolean, onOpenSettings: () -> Unit, modifier: Modifier) {
    val weather by WeatherRepository.state.collectAsState()
    val colors = MaterialTheme.colorScheme
    val x = ExtraPrefs.current
    val weatherOnGrid = remember(s, x.homeTiles, x.cardOrder, x.musicPlacement, x.immichPlacement) { homeTiles(s, x).any { it.key == "weather" } }
    Surface(modifier, shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainer, contentColor = colors.onSurface) {
        BoxWithConstraints {
            val font = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val narrow = maxWidth < 380.dp * font
            val short = maxHeight < 86.dp * font
            val clock = rememberGridClockContent(s, if (narrow) "EEE, MMM d" else "EEEE, MMM d")
            val timeColors = blockColors(TintSlot.TIME)
            val eventColors = blockColors(TintSlot.EVENT)
            // On a wide tile the event is a third block in the same row, so the row never grows taller than the tile.
            val inlineEvent = !narrow && clock.events.isNotEmpty()
            fun size(sp: Int, line: ClockText) = (sp * line.scale(x.textSizes)).sp
            // When the tile is taller than its content, the colored blocks grow with it (a little, up to 120 dp).
            // Extra rows below the blocks (narrow layout, zmanim) use the space instead, so the blocks stay as they are.
            val extraRows = clock.hasZmanim || (narrow && (s.showHebrewDate || clock.events.isNotEmpty()))
            val rowMin = if (constraints.hasBoundedHeight && !extraRows) (maxHeight - 12.dp).coerceIn(0.dp, 120.dp * font) else 0.dp
            val body = if (constraints.hasBoundedHeight) Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight)
                else Modifier.fillMaxWidth()
            Column(body.padding(horizontal = 8.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically)) {
                Row(Modifier.fillMaxWidth().heightIn(min = rowMin).height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(Modifier.weight(1f).fillMaxHeight(), shape = MaterialTheme.shapes.large,
                        color = timeColors.fill, contentColor = timeColors.ink) {
                        Column(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalArrangement = Arrangement.Center) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(clock.time, fontSize = size(if (short || narrow || inlineEvent) 28 else 34, ClockText.TIME),
                                    fontWeight = FontWeight.SemiBold, style = TextStyle(fontFeatureSettings = "tnum"),
                                    maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                if (clock.ampm.isNotEmpty()) Text(clock.ampm, fontSize = size(12, ClockText.TIME), maxLines = 1)
                            }
                            Text(clock.date, fontSize = size(13, ClockText.DATE), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (s.showHebrewDate && !narrow) ClockHebrewBlock(s, clock, Modifier.weight(if (inlineEvent) 1.15f else 1f).fillMaxHeight(), tight = inlineEvent, stackIcons = true)
                    if (inlineEvent) ClockEventBlock(s, clock, Modifier.weight(0.85f).fillMaxHeight())
                    if (!weatherOnGrid && !narrow && !s.showHebrewDate) weather?.let { w ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            WeatherGlyph(w.code, w.isDay, Modifier.size(20.dp), colors.primary)
                            Text("${w.temp.roundToInt()}\u00B0", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        }
                    }
                    if (updateReady) Surface(onClick = onOpenSettings, shape = CircleShape,
                        color = colors.tertiaryContainer, contentColor = colors.onTertiaryContainer) {
                        Text("Update", style = MaterialTheme.typography.labelSmall, maxLines = 1, modifier = Modifier.padding(6.dp))
                    }
                }
                if (s.showHebrewDate && narrow) ClockHebrewBlock(s, clock, Modifier.fillMaxWidth(), tight = false, stackIcons = false)
                if (narrow) clock.events.firstOrNull()?.let { (day, ev) ->
                    val more = if (clock.events.size > 1) "  +${clock.events.size - 1}" else ""
                    Surface(shape = MaterialTheme.shapes.small, color = eventColors.fill, contentColor = eventColors.ink) {
                        Text(gridClockEventLine(day, ev, s.use24h, clock.today) + more, fontSize = size(13, ClockText.EVENTS),
                            fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                    }
                }
                if (clock.hasZmanim) ClockLineTextSize(ClockText.ZMANIM) { ZmanimClockItems(s, Modifier.fillMaxWidth()) }
            }
        }
    }
}

@Composable
private fun ClockEventBlock(s: AppSettings, clock: GridClockContent, modifier: Modifier) {
    val tint = blockColors(TintSlot.EVENT)
    val sizes = ExtraPrefs.current.textSizes
    val (day, ev) = clock.events.first()
    val more = if (clock.events.size > 1) clock.events.size - 1 else 0
    Surface(modifier, shape = MaterialTheme.shapes.large, color = tint.fill, contentColor = tint.ink) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalArrangement = Arrangement.Center) {
            Text(gridClockEventLine(day, ev, s.use24h, clock.today), fontSize = (14f * ClockText.EVENTS.scale(sizes)).sp,
                fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (more > 0) Text("+$more more", fontSize = (12f * ClockText.EVENTS.scale(sizes)).sp, maxLines = 1)
        }
    }
}

/**
 * The Hebrew date block. The date and the parsha / holiday line are lined up by the layout (not by text alignment): both
 * hug the right edge of the text area when the date is in Hebrew letters, the left edge otherwise. A fixed 10 dp gap
 * separates them from the fact and vort buttons, which sit at the end of the block, centered vertically: one above the
 * other on the wide clock ([stackIcons]), side by side on the narrow one. The block's height comes from its content (the
 * two stacked 28 dp icons, 2 dp apart, plus 5 dp above and below), so it never needs to measure itself: the row it sits in
 * is sized by its children's minimum heights, which does not work with BoxWithConstraints.
 *
 * The holiday / parsha entries are chips ([ClockExtraChips]) where the block has room. When it shares the row with the
 * event block ([tight]) it is only about 60-85 dp wide for text: a chip's padding would cost about one whole item, so
 * there the entries stay one line of text that ends in "…".
 */
@Composable
private fun ClockHebrewBlock(s: AppSettings, clock: GridClockContent, modifier: Modifier, tight: Boolean, stackIcons: Boolean) {
    val tint = blockColors(TintSlot.HEBREW)
    val sizes = ExtraPrefs.current.textSizes
    val hebrewLetters = s.hebrewDateHebrew
    val side = if (hebrewLetters) Alignment.End else Alignment.Start
    val align = if (hebrewLetters) TextAlign.Right else TextAlign.Left
    Surface(modifier, shape = MaterialTheme.shapes.large, color = tint.fill, contentColor = tint.ink) {
        Row(Modifier.padding(start = 14.dp, end = 8.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), horizontalAlignment = side, verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
                Text(clock.hebrew, fontSize = ((if (tight) 16f else 18f) * ClockText.HEBREW.scale(sizes)).sp, fontWeight = FontWeight.SemiBold,
                    style = Bidi.style(clock.hebrew), textAlign = align, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (s.clockShowParsha && clock.extraItems.isNotEmpty()) {
                    val lineSize = ((if (tight) 12f else 13f) * ClockText.PARSHA.scale(sizes)).sp
                    if (tight) {
                        Text(Bidi.join(clock.extras, "  \u00B7  ", rtl = hebrewLetters), fontSize = lineSize, textAlign = align,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    } else {
                        ClockExtraChips(clock.extraItems, tint.ink, lineSize, rtl = hebrewLetters, maxLines = 2, showDots = true)
                    }
                }
            }
            GridClockTorahAction(clock, stacked = stackIcons)
        }
    }
}
