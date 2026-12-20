package app.camdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.data.AppSettings
import app.camdeck.data.ExtraPrefs
import app.camdeck.info.WeatherRepository
import app.camdeck.info.TorahBits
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
            // Use spare space only. Keep the previous color, height, update and Hebrew-date guards.
            val artworkEligible = maxWidth >= 480.dp * font && rowMin >= 58.dp && !updateReady &&
                timeColors.fill.compositeOver(colors.surfaceContainer).luminance() <= 0.18f &&
                clock.artwork != null && s.showHebrewDate && s.clockShowParsha
            val body = if (constraints.hasBoundedHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth()
            val timeSize = size(if (short || narrow || inlineEvent) 28 else if (standardExpressive) 38 else 34, ClockText.TIME)
            val dateSize = size(13, ClockText.DATE)
            val hebSize = size(14, ClockText.HEBREW)
            val chipSize = ((if (inlineEvent) 11f else 12f) * ClockText.PARSHA.scale(x.textSizes)).sp
            val lineSize = (13f * ClockText.PARSHA.scale(x.textSizes)).sp
            val artScale = s.artwork.size / 100f
            val legacySketchHeight = minOf(rowMin - 8.dp, 82.dp).coerceAtLeast(0.dp) * artScale
            val defaultArtWidth = minOf(maxWidth * 0.27f, 188.dp) * artScale
            // The adaptive illustration is limited by the actual row height, not an arbitrary width cap.
            val idealArtHeight = (rowMin - 8.dp).coerceAtLeast(0.dp) * artScale
            val idealArtWidth = idealArtHeight * 2.4f
            // Include measured date/time at their chosen font sizes (including system font scale),
            // the actual Torah button, 4 gaps, divider and the clock's padding. Only then allocate art.
            val density = LocalDensity.current
            val textMeasurer = rememberTextMeasurer()
            val textStyle = LocalTextStyle.current
            fun width(text: String, fontSize: TextUnit, bold: Boolean = false): Float {
                if (text.isEmpty()) return 0f
                val result = textMeasurer.measure(AnnotatedString(text), style = textStyle.copy(
                    fontSize = fontSize, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal),
                    maxLines = 1, softWrap = false)
                return result.size.width / density.density
            }
            val adaptive = if (s.artwork.adaptiveClock && artworkEligible) {
                val timeWidth = width(clock.time, timeSize, true) +
                    if (clock.ampm.isNotEmpty()) width(clock.ampm, size(12, ClockText.TIME)) + 4f else 0f
                val infoWidths = infoTexts.map { width(it, if (infoTexts.size == 1) lineSize else chipSize) +
                    if (infoTexts.size > 1) 16f else 0f }
                // A short clock has no room for another chip row. Reserve the complete row in that case.
                val infoWidth = if (infoWidths.size > 1 && rowMin < 96.dp * font)
                    infoWidths.sum() + (infoWidths.size - 1) * 5f else infoWidths.maxOrNull() ?: 0f
                val dateWidth = maxOf(width(clock.date, dateSize), width(hebrewLine, hebSize, true), infoWidth)
                val showKids by TorahBits.kidsButton.collectAsState()
                val controlCount = 1 + (if (isVortDay(clock.today)) 1 else 0) + (if (showKids) 1 else 0)
                val controlWidth = when (controlCount) { 1 -> TorahSingleIcon; 2 -> TorahPairIcon; else -> TorahTrioIcon }.value
                val chrome = timeWidth + dateWidth + controlWidth + 20f + 32f + 1f + 8f // padding, gaps, divider, rounding
                val available = (maxWidth - (if (inlineEvent) 22.dp else 16.dp)).value
                val factor = ClockText.EVENTS.scale(x.textSizes)
                val preview = clock.events.take(CompactClockEvents.MAX_PREVIEW)
                val multiple = clock.events.size > 1
                val metadataWidth = preview.maxOfOrNull { (day, ev) ->
                    width(gridClockEventWhen(day, ev, s.use24h, clock.today), (11f * factor).sp)
                } ?: 0f
                val moreWidth = if (multiple) width("+${clock.events.size - 1} more", (11f * factor).sp) else 0f
                val minimumEvent = if (inlineEvent)
                    maxOf(104f * font * factor, maxOf(metadataWidth, moreWidth) + 22f) else 0f
                val titleWidth = preview.maxOfOrNull { (_, ev) ->
                    width(Bidi.ltrLine(ev.title), ((if (multiple) 12f else 14f) * factor).sp, true)
                } ?: 0f
                // Short events need only their natural width. Longer titles get more room, with a
                // two-line single-event preview and tap-to-expand still available.
                val preferredEvent = if (inlineEvent) maxOf(minimumEvent,
                    minOf(titleWidth + 22f, available * 0.38f)) else 0f
                AdaptiveClockPlan.choose(available, chrome, idealArtWidth.value,
                    minimumEvent, minimumArt = 76f * artScale, preferredEvent = preferredEvent)
            } else null
            val sketch = artworkEligible && (if (s.artwork.adaptiveClock) adaptive != null else clock.events.isEmpty())
            val sketchWidth = adaptive?.artworkWidth?.dp ?: defaultArtWidth
            val sketchHeight = if (adaptive != null) minOf(idealArtHeight, sketchWidth / 2.4f) else legacySketchHeight
            val compactEvents = s.artwork.adaptiveClock
            var showEvents by remember { mutableStateOf(false) }
            LaunchedEffect(clock.events.isEmpty(), compactEvents) {
                if (clock.events.isEmpty() || !compactEvents) showEvents = false
            }
            Column(body.padding(horizontal = 8.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically)) {
                Row(Modifier.fillMaxWidth().heightIn(min = rowMin).height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                    Surface(Modifier.weight(adaptive?.clockWidth ?: 1f).fillMaxHeight(), shape = MaterialTheme.shapes.large,
                        color = timeColors.fill, contentColor = timeColors.ink) {
                        if (narrow) {
                            Row(Modifier.fillMaxHeight().padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                // Time, English date and Hebrew date stacked, with tight line spacing; scaled down as one when too short.
                                ShrinkToFit {
                                    ClockTime(clock, timeSize, size(12, ClockText.TIME))
                                    Text(clock.date, color = if (expressive) timeColors.ink.copy(alpha = 0.82f) else androidx.compose.ui.graphics.Color.Unspecified, fontSize = dateSize, lineHeight = dateSize * 1.15f, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (s.showHebrewDate) Text(hebrewLine, fontSize = hebSize, lineHeight = hebSize * 1.15f, fontWeight = FontWeight.SemiBold,
                                        style = Bidi.style(hebrewLine), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        } else {
                            Row(Modifier.fillMaxHeight().padding(horizontal = if (adaptive != null) 10.dp else 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(if (adaptive != null) 8.dp else 10.dp)) {
                                ShrinkToFit { ClockTime(clock, timeSize, size(12, ClockText.TIME)) }
                                // Thin divider between the time and the date column.
                                Box(Modifier.width(1.dp).fillMaxHeight(0.62f).background(timeColors.ink.copy(alpha = 0.25f)))
                                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
                                    ShrinkToFit {
                                        Text(clock.date, color = if (expressive) timeColors.ink.copy(alpha = 0.82f) else androidx.compose.ui.graphics.Color.Unspecified, fontSize = dateSize, lineHeight = dateSize * 1.15f, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (s.showHebrewDate) {
                                            Text(hebrewLine, fontSize = hebSize, lineHeight = hebSize * 1.15f, fontWeight = FontWeight.SemiBold,
                                                style = Bidi.style(hebrewLine), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            if (infoTexts.isNotEmpty()) {
                                                DateColumn(infoTexts, timeColors.ink, chipSize, lineSize)
                                            }
                                        }
                                    }
                                }
                                if (sketch) clock.artwork?.let { choice ->
                                    ArtworkCatalog.byId[choice.id]?.let { entry ->
                                        ParshaArtwork(
                                            painter = rememberArtworkPainter(entry),
                                            parsha = entry.name,
                                            readingDate = choice.date,
                                            description = entry.name,
                                            modifier = Modifier.width(sketchWidth).height(sketchHeight),
                                            opacity = s.artwork.opacity / 100f,
                                            isParsha = entry.category == "parsha" || entry.category == "combined_parsha",
                                            previewBackground = timeColors.fill.compositeOver(colors.surfaceContainer)
                                        )
                                    }
                                }
                                if (s.showHebrewDate) ShrinkToFit { GridClockTorahAction(clock, stacked = true) }
                            }
                        }
                    }
                    if (inlineEvent) {
                        val eventModifier = Modifier.weight(adaptive?.eventWidth ?: 0.85f).fillMaxHeight()
                        if (compactEvents) CompactClockEventBlock(s, clock, eventModifier) { showEvents = true }
                        else ClockEventBlock(s, clock, eventModifier)
                    }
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
                    val hidden = clock.events.size - 1
                    if (compactEvents) {
                        Surface(Modifier.fillMaxWidth().clickable(onClickLabel = "Show all events") { showEvents = true },
                            shape = MaterialTheme.shapes.small, color = eventColors.fill, contentColor = eventColors.ink) {
                            Row(Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Column(Modifier.weight(1f)) {
                                    Text(gridClockEventWhen(day, ev, s.use24h, clock.today), fontSize = size(11, ClockText.EVENTS),
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(Bidi.ltrLine(ev.title), fontSize = size(12, ClockText.EVENTS),
                                        fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (hidden > 0) Text("+$hidden", fontSize = size(11, ClockText.EVENTS), maxLines = 1)
                            }
                        }
                    } else {
                        val more = if (hidden > 0) "  +$hidden" else ""
                        Surface(shape = MaterialTheme.shapes.small, color = eventColors.fill, contentColor = eventColors.ink) {
                            Text(gridClockEventLine(day, ev, s.use24h, clock.today) + more, fontSize = size(13, ClockText.EVENTS),
                                fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                        }
                    }
                }
                if (clock.hasZmanim) ClockLineTextSize(ClockText.ZMANIM) { ZmanimClockItems(s, Modifier.fillMaxWidth()) }
            }
            if (showEvents && clock.events.isNotEmpty()) ClockEventsDialog(s, clock) { showEvents = false }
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

/** Compact cards keep the day/time separate from the title, and open the full list with a tap. */
@Composable
private fun CompactClockEventBlock(s: AppSettings, clock: GridClockContent, modifier: Modifier, onOpen: () -> Unit) {
    val tint = blockColors(TintSlot.EVENT)
    val factor = ClockText.EVENTS.scale(ExtraPrefs.current.textSizes)
    val events = clock.events
    val count = minOf(events.size, CompactClockEvents.MAX_PREVIEW)
    val multiple = events.size > 1
    Surface(modifier.clickable(onClickLabel = "Show all events", onClick = onOpen),
        shape = MaterialTheme.shapes.large, color = tint.fill, contentColor = tint.ink) {
        Box(Modifier.padding(horizontal = 9.dp, vertical = 5.dp), contentAlignment = Alignment.CenterStart) {
            Layout(content = {
                events.take(count).forEach { (day, ev) ->
                    Column {
                        Text(gridClockEventWhen(day, ev, s.use24h, clock.today),
                            fontSize = (11f * factor).sp, lineHeight = (12f * factor).sp,
                            color = tint.ink.copy(alpha = 0.84f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(Bidi.ltrLine(ev.title), fontSize = ((if (multiple) 12f else 14f) * factor).sp,
                            lineHeight = ((if (multiple) 14f else 16f) * factor).sp,
                            fontWeight = FontWeight.SemiBold, maxLines = if (multiple) 1 else 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                // One possible count for each number of shown rows. At most four candidates are composed.
                for (shown in 1..count) Text("+${events.size - shown} more", fontSize = (11f * factor).sp,
                    lineHeight = (12f * factor).sp, fontWeight = FontWeight.Medium, maxLines = 1)
            }, measurePolicy = CompactEventListPolicy(count, events.size))
        }
    }
}

private class CompactEventListPolicy(private val count: Int, private val totalEvents: Int) : MeasurePolicy {
    private val gapDp = 3.dp
    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val gap = gapDp.roundToPx()
        val child = Constraints(maxWidth = constraints.maxWidth)
        val rows = measurables.take(count).map { it.measure(child) }
        val counts = measurables.drop(count).map { it.measure(child) }
        val visible = CompactClockEvents.visibleCount(rows.map { it.height }, constraints.maxHeight, gap,
            counts.maxOfOrNull { it.height } ?: 0, totalEvents)
        val all = rows.take(visible) + if (visible in 1 until totalEvents) listOf(counts[visible - 1]) else emptyList()
        val total = all.sumOf { it.height } + gap * (all.size - 1).coerceAtLeast(0)
        val scale = if (total > constraints.maxHeight && total > 0) constraints.maxHeight.toFloat() / total else 1f
        val w = ((all.maxOfOrNull { it.width } ?: 0) * scale).roundToInt().coerceIn(constraints.minWidth, constraints.maxWidth)
        val h = (total * scale).roundToInt().coerceIn(constraints.minHeight, constraints.maxHeight)
        return layout(w, h) {
            var y = 0f
            all.forEach { p ->
                p.placeWithLayer(0, y.roundToInt()) { scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(0f, 0f) }
                y += (p.height + gap) * scale
            }
        }
    }

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int =
        (measurables.firstOrNull()?.minIntrinsicHeight(width) ?: 0) +
            (if (totalEvents > 1) gapDp.roundToPx() + (measurables.getOrNull(count)?.minIntrinsicHeight(width) ?: 0) else 0)

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int =
        (measurables.firstOrNull()?.maxIntrinsicHeight(width) ?: 0) +
            (if (totalEvents > 1) gapDp.roundToPx() + (measurables.getOrNull(count)?.maxIntrinsicHeight(width) ?: 0) else 0)

}

@Composable
private fun ClockEventsDialog(s: AppSettings, clock: GridClockContent, onClose: () -> Unit) {
    AlertDialog(onDismissRequest = onClose, title = { Text("Upcoming events") },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(clock.events) { (day, ev) ->
                    Column {
                        Text(gridClockEventWhen(day, ev, s.use24h, clock.today, full = true),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(Bidi.ltrLine(ev.title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                        if (ev.location.isNotBlank()) Text(Bidi.ltrLine(ev.location), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = onClose) { Text("Close") } })
}

/**
 * The event block of the wide clock. With one event it is that event (up to two lines), as before. With more (Dec 16: before, only the
 * first one and "+N more" were shown even when the block had room) it lists as many as fit in the height the block has ([EventListPolicy])
 * and says "+k more" only for the ones left out.
 */
@Composable
private fun ClockEventBlock(s: AppSettings, clock: GridClockContent, modifier: Modifier) {
    val tint = blockColors(TintSlot.EVENT)
    val sizes = ExtraPrefs.current.textSizes
    val events = clock.events
    val eventSize = (14f * ClockText.EVENTS.scale(sizes)).sp
    val moreSize = (12f * ClockText.EVENTS.scale(sizes)).sp
    Surface(modifier, shape = MaterialTheme.shapes.large, color = tint.fill, contentColor = tint.ink) {
        Box(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), contentAlignment = Alignment.CenterStart) {
            if (events.size < 2) {
                val (day, ev) = events.first()
                ShrinkToFit {
                    Text(gridClockEventLine(day, ev, s.use24h, clock.today), fontSize = eventSize,
                        fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            } else {
                Layout(
                    content = {
                        events.forEachIndexed { i, (day, ev) ->
                            Text(gridClockEventLine(day, ev, s.use24h, clock.today), fontSize = eventSize,
                                fontWeight = if (i == 0) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = if (i == 0) 2 else 1, overflow = TextOverflow.Ellipsis)
                        }
                        for (k in 1 until events.size) Text("+$k more", fontSize = moreSize, maxLines = 1)
                    },
                    measurePolicy = EventListPolicy,
                )
            }
        }
    }
}

/**
 * Lays out the event block's list. The children are the n event lines, then "+1 more" ... "+(n-1) more" (n is worked out from how many
 * there are); the first event is always placed, then each next one while it still fits in the height given (keeping room for the
 * "+k more" line when some will be left out), and the "more" line that says how many were left out. Everything is scaled down together,
 * like [ShrinkToFit], only when even the first event and its "more" line don't fit.
 *
 * The block's own height as the row sizes it (the intrinsic height) is the first event plus one "more" line, what it was before the list
 * existed, so a longer list only uses room the tile already has and never makes the clock taller.
 */
private object EventListPolicy : MeasurePolicy {
    private val GAP = 3.dp

    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val n = (measurables.size + 1) / 2
        val gap = GAP.roundToPx()
        val child = Constraints(maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else Constraints.Infinity)
        val placed = ArrayList<Placeable>()
        val first = measurables[0].measure(child)
        placed += first
        var used = first.height
        // "+1 more" is measured once; every "more" line has the same height.
        val moreOne = measurables[n].measure(child)
        var i = 1
        while (i < n) {
            val p = measurables[i].measure(child)
            val reserve = if (i + 1 < n) gap + moreOne.height else 0
            if (constraints.hasBoundedHeight && used + gap + p.height + reserve > constraints.maxHeight) break
            placed += p
            used += gap + p.height
            i++
        }
        val hidden = n - placed.size
        val more: Placeable? = when {
            hidden <= 0 -> null
            hidden == 1 -> moreOne
            else -> measurables[n + hidden - 1].measure(child)
        }
        val total = used + if (more != null) gap + more.height else 0
        val widest = maxOf(placed.maxOf { it.width }, more?.width ?: 0)
        val scale = if (constraints.hasBoundedHeight && total > constraints.maxHeight && total > 0) constraints.maxHeight.toFloat() / total else 1f
        val outW = (widest * scale).roundToInt().coerceIn(constraints.minWidth, constraints.maxWidth)
        val outH = (total * scale).roundToInt().coerceIn(constraints.minHeight, constraints.maxHeight)
        val all: List<Placeable> = placed + listOfNotNull(more)
        return layout(outW, outH) {
            var y = 0f
            all.forEach { p ->
                p.placeWithLayer(0, y.roundToInt()) {
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(0f, 0f)
                }
                y += (p.height + gap) * scale
            }
        }
    }

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int =
        naturalHeight(measurables) { it.minIntrinsicHeight(width) }

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int =
        naturalHeight(measurables) { it.maxIntrinsicHeight(width) }

    /** The first event plus one "more" line, with the gap between them. */
    private fun IntrinsicMeasureScope.naturalHeight(measurables: List<IntrinsicMeasurable>, height: (IntrinsicMeasurable) -> Int): Int {
        val n = (measurables.size + 1) / 2
        return height(measurables[0]) + if (n > 1) GAP.roundToPx() + height(measurables[n]) else 0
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
