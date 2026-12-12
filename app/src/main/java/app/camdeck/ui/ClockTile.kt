package app.camdeck.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
 * Dec 12 layout (owner): the Hebrew date sits under the English date in the time block, with a two-letter year
 * ([ClockYear]); the important calendar items (parsha, holiday, Rosh Chodesh, Chanukah day...) are small squared boxes in
 * a block beside the time, together with the fact / vort buttons. The tile never scrolls: its rows are centered in it.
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
            val hasInfo = s.showHebrewDate && s.clockShowParsha && clock.extraItems.isNotEmpty()
            val hebrewLine = remember(clock.hebrew) { ClockYear.short(clock.hebrew) }
            fun size(sp: Int, line: ClockText) = (sp * line.scale(x.textSizes)).sp
            // When the tile is taller than its content, the colored blocks grow with it (a little, up to 120 dp).
            // Extra rows below the blocks (narrow layout, zmanim) use the space instead, so the blocks stay as they are.
            val extraRows = clock.hasZmanim || (narrow && (s.showHebrewDate || clock.events.isNotEmpty()))
            val rowMin = if (constraints.hasBoundedHeight && !extraRows) (maxHeight - 12.dp).coerceIn(0.dp, 120.dp * font) else 0.dp
            // No scrolling (owner, Dec 12): the content is centered in the tile both ways.
            val body = if (constraints.hasBoundedHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth()
            Column(body.padding(horizontal = 8.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically)) {
                Row(Modifier.fillMaxWidth().heightIn(min = rowMin).height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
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
                            if (s.showHebrewDate) Text(hebrewLine, fontSize = size(14, ClockText.HEBREW), fontWeight = FontWeight.SemiBold,
                                style = Bidi.style(hebrewLine), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (s.showHebrewDate && !narrow) ClockInfoBlock(clock, hasInfo,
                        if (hasInfo) Modifier.weight(if (inlineEvent) 1f else 1.1f).fillMaxHeight() else Modifier.fillMaxHeight(),
                        tight = inlineEvent, stackIcons = true)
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
                if (s.showHebrewDate && narrow) ClockInfoBlock(clock, hasInfo, Modifier.fillMaxWidth(), tight = false, stackIcons = false)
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

/** One calendar item as a small squared box, a faint shade of the block's text color. */
@Composable
private fun InfoSquare(text: String, ink: Color, size: TextUnit) {
    Surface(shape = RoundedCornerShape(6.dp), color = ink.copy(alpha = 0.13f), contentColor = ink) {
        Text(text, fontSize = size, fontWeight = FontWeight.Medium, style = Bidi.style(text), maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
    }
}

/**
 * The block beside the time (it used to hold the Hebrew date, which is now under the English date). It holds the most
 * important calendar items as squared boxes, centered, wrapping onto a second line when needed, and the fact / vort
 * buttons at its end: one above the other on the wide clock ([stackIcons]), side by side on the narrow one. With no
 * calendar items ([hasInfo] false) it shrinks to just the buttons. Its height comes from its content, so it never
 * needs to measure itself (the row it sits in is sized by its children's minimum heights).
 */
@Composable
private fun ClockInfoBlock(clock: GridClockContent, hasInfo: Boolean, modifier: Modifier, tight: Boolean, stackIcons: Boolean) {
    val tint = blockColors(TintSlot.HEBREW)
    val sizes = ExtraPrefs.current.textSizes
    Surface(modifier, shape = MaterialTheme.shapes.large, color = tint.fill, contentColor = tint.ink) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            if (hasInfo) {
                val lineSize = ((if (tight) 11f else 12.5f) * ClockText.PARSHA.scale(sizes)).sp
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    SpreadRow(Modifier.fillMaxWidth(), fill = false, minGap = 4.dp, lineGap = 4.dp) {
                        clock.extraItems.take(INFO_MAX).forEach { InfoSquare(it.text, tint.ink, lineSize) }
                    }
                }
            }
            GridClockTorahAction(clock, stacked = stackIcons)
        }
    }
}
