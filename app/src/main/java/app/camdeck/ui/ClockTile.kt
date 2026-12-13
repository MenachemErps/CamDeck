package app.camdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.data.AppSettings
import app.camdeck.data.ExtraPrefs
import app.camdeck.info.WeatherRepository
import kotlin.math.roundToInt

/** Most calendar items shown beside the time; [ClockExtras.buildItems] already orders them by importance. */
private const val INFO_MAX = 4

/**
 * The clock tile of the home grid. The settings gear is not part of it any more: the grid draws it once in its top-right
 * corner, so the blocks here get the whole width. [setupIncomplete] is kept in the signature for the callers.
 *
 * Dec 12 layout (owner): the Hebrew date sits under the English date with a two-letter year ([ClockYear]); the tile never
 * scrolls, and lines that don't fit shrink ([ShrinkToFit]) instead of being cut off.
 *
 * Wide clock (Dec 13, owner: "the Hebrew stuff is floating around in the box, not neat next to the date"): the time stands
 * alone, then a thin divider, then a date column: the English date, the Hebrew date under it, and under that the important
 * calendar items (parsha, holiday, Rosh Chodesh, Chanukah day...) as small squared boxes on their own row, wrapping from
 * the column's left edge ([DateColumn]). Owner, later Dec 13: the items go together on the bottom row, not beside the
 * Hebrew date. When there is only one item (usually just the parsha) it is plain text like the date, not a box (owner, Dec 13).
 * The fact / vort buttons stay at the block's end.
 *
 * Narrow clock: time, date and Hebrew date stacked; the items and buttons in a row under it, items from the left edge.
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
            // On a wide tile the event is a second block in the same row, so the row never grows taller than the tile.
            val inlineEvent = !narrow && clock.events.isNotEmpty()
            val hasInfo = s.showHebrewDate && s.clockShowParsha && clock.extraItems.isNotEmpty()
            val infoTexts = if (hasInfo) clock.extraItems.take(INFO_MAX).map { it.text } else emptyList()
            val hebrewLine = remember(clock.hebrew) { ClockYear.short(clock.hebrew) }
            fun size(sp: Int, line: ClockText) = (sp * line.scale(x.textSizes)).sp
            // When the tile is taller than its content, the colored blocks grow with it (a little, up to 120 dp).
            // Extra rows below the blocks (narrow layout, zmanim) use the space instead, so the blocks stay as they are.
            val extraRows = clock.hasZmanim || (narrow && (s.showHebrewDate || clock.events.isNotEmpty()))
            val rowMin = if (constraints.hasBoundedHeight && !extraRows) (maxHeight - 12.dp).coerceIn(0.dp, 120.dp * font) else 0.dp
            // No scrolling (owner, Dec 12): the content is centered in the tile both ways.
            val body = if (constraints.hasBoundedHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth()
            val timeSize = size(if (short || narrow || inlineEvent) 28 else 34, ClockText.TIME)
            val dateSize = size(13, ClockText.DATE)
            val hebSize = size(14, ClockText.HEBREW)
            Column(body.padding(horizontal = 8.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically)) {
                Row(Modifier.fillMaxWidth().heightIn(min = rowMin).height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                    Surface(Modifier.weight(1f).fillMaxHeight(), shape = MaterialTheme.shapes.large,
                        color = timeColors.fill, contentColor = timeColors.ink) {
                        if (narrow) {
                            Row(Modifier.fillMaxHeight().padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                // Time, English date and Hebrew date stacked, with tight line spacing; scaled down as one when too short.
                                ShrinkToFit {
                                    ClockTime(clock, timeSize, size(12, ClockText.TIME))
                                    Text(clock.date, fontSize = dateSize, lineHeight = dateSize * 1.15f, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (s.showHebrewDate) Text(hebrewLine, fontSize = hebSize, lineHeight = hebSize * 1.15f, fontWeight = FontWeight.SemiBold,
                                        style = Bidi.style(hebrewLine), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        } else {
                            Row(Modifier.fillMaxHeight().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                ShrinkToFit { ClockTime(clock, timeSize, size(12, ClockText.TIME)) }
                                // Thin divider between the time and the date column.
                                Box(Modifier.width(1.dp).fillMaxHeight(0.62f).background(timeColors.ink.copy(alpha = 0.25f)))
                                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
                                    ShrinkToFit {
                                        Text(clock.date, fontSize = dateSize, lineHeight = dateSize * 1.15f, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (s.showHebrewDate) {
                                            Text(hebrewLine, fontSize = hebSize, lineHeight = hebSize * 1.15f, fontWeight = FontWeight.SemiBold,
                                                style = Bidi.style(hebrewLine), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            if (infoTexts.isNotEmpty()) {
                                                val chipSize = ((if (inlineEvent) 11f else 12f) * ClockText.PARSHA.scale(x.textSizes)).sp
                                                // A lone item is drawn like the English date (same size at the default setting), so it
                                                // still follows the "Parsha and holidays" text size.
                                                val lineSize = (13f * ClockText.PARSHA.scale(x.textSizes)).sp
                                                DateColumn(infoTexts, timeColors.ink, chipSize, lineSize)
                                            }
                                        }
                                    }
                                }
                                if (s.showHebrewDate) ShrinkToFit { GridClockTorahAction(clock, stacked = true) }
                            }
                        }
                    }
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
                if (s.showHebrewDate && narrow) ClockInfoBlock(clock, infoTexts, Modifier.fillMaxWidth())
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

/** The time with its AM/PM. */
@Composable
private fun ClockTime(clock: GridClockContent, timeSize: TextUnit, ampmSize: TextUnit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(clock.time, fontSize = timeSize, lineHeight = timeSize * 1.08f, fontWeight = FontWeight.SemiBold,
            style = TextStyle(fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        if (clock.ampm.isNotEmpty()) Text(clock.ampm, fontSize = ampmSize, maxLines = 1)
    }
}

/**
 * The calendar items under the Hebrew date. With two or more they are squared boxes on their own row, side by side from the
 * left edge; items that don't fit wrap onto the next line, so everything stays lined up under the dates. With only one (usually
 * just the parsha) there is nothing to tell apart, so it is plain text at [lineSize], like the English date above it, with no box.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DateColumn(items: List<String>, ink: Color, chipSize: TextUnit, lineSize: TextUnit) {
    if (items.size == 1) {
        val text = items[0]
        Text(text, fontSize = lineSize, lineHeight = lineSize * 1.15f, style = Bidi.style(text), maxLines = 1, overflow = TextOverflow.Ellipsis)
        return
    }
    FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        items.forEach { InfoSquare(it, ink, chipSize, Modifier.align(Alignment.CenterVertically)) }
    }
}

/**
 * Lays its children out one under the other at their natural size and, when they are taller than the space given,
 * scales them all down by the same amount, so the text gets smaller instead of running out of the block. Never scales
 * up. [center] centers each child across the width; otherwise they line up at the left.
 */
@Composable
internal fun ShrinkToFit(modifier: Modifier = Modifier, center: Boolean = false, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, c ->
        val child = Constraints(maxWidth = if (c.hasBoundedWidth) c.maxWidth else Constraints.Infinity)
        val ps = measurables.map { it.measure(child) }
        val w = ps.maxOfOrNull { it.width } ?: 0
        val h = ps.sumOf { it.height }
        val scale = if (c.hasBoundedHeight && h > c.maxHeight && h > 0) c.maxHeight.toFloat() / h else 1f
        val outW = (w * scale).roundToInt().coerceIn(c.minWidth, c.maxWidth)
        val outH = (h * scale).roundToInt().coerceIn(c.minHeight, c.maxHeight)
        layout(outW, outH) {
            var y = 0f
            ps.forEach { p ->
                val px = if (center) ((outW - p.width * scale) / 2f).roundToInt() else 0
                p.placeWithLayer(px, y.roundToInt()) {
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(0f, 0f)
                }
                y += p.height * scale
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
        Box(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), contentAlignment = Alignment.CenterStart) {
            ShrinkToFit {
                Text(gridClockEventLine(day, ev, s.use24h, clock.today), fontSize = (14f * ClockText.EVENTS.scale(sizes)).sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (more > 0) Text("+$more more", fontSize = (12f * ClockText.EVENTS.scale(sizes)).sp, maxLines = 1)
            }
        }
    }
}

/** One calendar item as a small squared box, a faint shade of the block's text color. */
@Composable
private fun InfoSquare(text: String, ink: Color, size: TextUnit, modifier: Modifier = Modifier) {
    Surface(modifier, shape = RoundedCornerShape(6.dp), color = ink.copy(alpha = 0.13f), contentColor = ink) {
        Text(text, fontSize = size, fontWeight = FontWeight.Medium, style = Bidi.style(text), maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
    }
}

/**
 * The narrow clock only: a row under the time with the most important calendar items as squared boxes, starting at the
 * left edge and wrapping, and the fact / vort buttons at the end. With no items it holds just the buttons.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClockInfoBlock(clock: GridClockContent, items: List<String>, modifier: Modifier) {
    val tint = blockColors(TintSlot.HEBREW)
    val sizes = ExtraPrefs.current.textSizes
    Surface(modifier, shape = MaterialTheme.shapes.large, color = tint.fill, contentColor = tint.ink) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (items.isNotEmpty()) {
                val lineSize = (12.5f * ClockText.PARSHA.scale(sizes)).sp
                FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items.forEach { InfoSquare(it, tint.ink, lineSize, Modifier.align(Alignment.CenterVertically)) }
                }
            } else Spacer(Modifier.weight(1f))
            GridClockTorahAction(clock, stacked = false)
        }
    }
}
