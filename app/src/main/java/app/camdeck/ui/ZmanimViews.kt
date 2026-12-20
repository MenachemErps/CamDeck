@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.data.*
import app.camdeck.info.DailyZmanim
import app.camdeck.info.HebcalMonth
import app.camdeck.info.HolidayItem
import app.camdeck.info.ShabbosEnds
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as JTextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

private data class ZRow(val key: String, val label: String, val time: LocalDateTime)
private val HE_DAYS = arrayOf("", "\u05D1\u05F3", "\u05D2\u05F3", "\u05D3\u05F3", "\u05D4\u05F3", "\u05D5\u05F3", "\u05E9\u05F4\u05E7", "\u05D0\u05F3")
private val ZDigits = TextStyle(fontFeatureSettings = "tnum")
private fun ZField.ck(): String = DailyZmanim.canonicalKey(key)

internal fun weeklyTimes(all: Map<String, List<HolidayItem>>, now: LocalDateTime = LocalDateTime.now()): Map<String, LocalDateTime> {
    val ym = YearMonth.from(now)
    val items = all[ym.toString()].orEmpty() + all[ym.plusMonths(1).toString()].orEmpty()
    fun pick(category: String): LocalDateTime? {
        val times = items.mapNotNull { if (it.category == category) it.time else null }.sorted()
        return times.firstOrNull { it.toLocalDate() == now.toLocalDate() } ?: times.firstOrNull { it.isAfter(now) }
    }
    return buildMap {
        pick("candles")?.let { put("candles", it); put("nextCandles", it) }
        pick("havdalah")?.let { put("shabbosEnds", it); put("nextHavdalah", it) }
    }
}

/**
 * Every known time for [key]: the zmanim source's (preloaded days, yesterday included) and, for dates the source
 * doesn't cover, Hebcal's calendar [category]. One time per date per source, so two sources never disagree on a day.
 */
private fun holyTimes(months: Map<String, List<HolidayItem>>, now: LocalDateTime, key: String, category: String): List<LocalDateTime> {
    val ym = YearMonth.from(now)
    val cal = listOf(ym.minusMonths(1), ym, ym.plusMonths(1)).flatMap { months[it.toString()].orEmpty() }
        .mapNotNull { if (it.category == category) it.time else null }
    val st = DailyZmanim.state.value
    val src = (st.days.values + listOfNotNull(st.day)).flatMap { d -> d.entries.filter { it.key == key }.map { it.time } }
    val srcDates = src.map { it.toLocalDate() }.toSet()
    return (src + cal.filter { it.toLocalDate() !in srcDates }).distinct().sorted()
}

/** The "Shabbos/Yom Tov ends" time to show (see [ShabbosEnds]), with the minutes-after-shkiah custom from Settings \u2192 Zmanim. */
internal fun shabbosEndsPick(months: Map<String, List<HolidayItem>>, now: LocalDateTime = LocalDateTime.now()): ShabbosEnds.Pick? =
    ShabbosEnds.pick(
        holyTimes(months, now, "shabbosEnds", "havdalah"),
        holyTimes(months, now, "candles", "candles"),
        now, ExtraPrefs.current.zMotzeiMin,
    ) { date -> DailyZmanim.cached(date)?.entries?.firstOrNull { it.key == "shkiah" }?.time }

internal fun upcomingTimes(months: Map<String, List<HolidayItem>>, now: LocalDateTime = LocalDateTime.now()): Map<String, LocalDateTime> {
    val hebcal = weeklyTimes(months, now)
    return buildMap {
        (DailyZmanim.upcoming("candles", now) ?: hebcal["candles"])?.let { put("candles", it) }
        shabbosEndsPick(months, now)?.let { put("shabbosEnds", it.time) }
    }
}

internal fun weeklyVisible(weekly: Map<String, LocalDateTime>, today: LocalDate, days: Int = ExtraPrefs.current.zShabbosDays): Boolean {
    if (days >= 7) return true
    return listOfNotNull(weekly["candles"], weekly["shabbosEnds"]).any {
        ChronoUnit.DAYS.between(today, it.toLocalDate()) in 0..days.toLong()
    }
}

/** "Shabbos ends" / "Yom Tov ends", so the chip says which one it is. */
private fun endsLabel(ends: ShabbosEnds.Pick, hebrew: Boolean): String = when {
    ends.yomTov && hebrew -> "\u05DE\u05D5\u05E6\u05D0\u05D9 \u05D9\u05D5\u05F4\u05D8"
    ends.yomTov -> "Yom Tov ends"
    hebrew -> "\u05DE\u05D5\u05E6\u05D0\u05D9 \u05E9\u05D1\u05EA"
    else -> "Shabbos ends"
}

private fun zRows(s: AppSettings, day: DailyZmanim.Day?, spot: ZSpot, weekly: Map<String, LocalDateTime>, today: LocalDate,
    ends: ShabbosEnds.Pick?): List<ZRow> {
    val hebrew = s.zNames == ZNames.HEBREW
    val weeklyOn = weeklyVisible(weekly, today)
    return s.zFields.filter { it.spot == spot }.distinctBy { it.ck() }.mapNotNull { f ->
        val key = f.ck()
        if (key in DailyZmanim.WEEKLY_KEYS) {
            if (!weeklyOn) return@mapNotNull null
            val t = weekly[key] ?: return@mapNotNull null
            val base = f.label.ifBlank { if (key == "shabbosEnds" && ends != null) endsLabel(ends, hebrew) else DailyZmanim.label(key, hebrew) }
            val dayTag = when {
                t.toLocalDate() == today -> ""
                hebrew -> " " + HE_DAYS[t.dayOfWeek.value]
                else -> " " + t.dayOfWeek.getDisplayName(JTextStyle.SHORT, Locale.getDefault())
            }
            return@mapNotNull ZRow(key, base + dayTag, t)
        }
        val e = day?.entries?.firstOrNull { it.key == key } ?: return@mapNotNull null
        ZRow(key, f.label.ifBlank { DailyZmanim.label(key, hebrew, e) }, e.time)
    }
}

private fun full(t: LocalDateTime, use24h: Boolean): String =
    t.format(DateTimeFormatter.ofPattern(if (use24h) "HH:mm" else "h:mm a", Locale.US))

private fun staleNote(day: DailyZmanim.Day?, error: String, s: AppSettings): String {
    if (day == null) return if (error.isNotBlank()) "Zmanim unavailable: $error" else ""
    if (day.date != LocalDate.now()) return day.date.format(DateTimeFormatter.ofPattern("EEE MMM d", Locale.US)) + " (not updated)"
    val chosen = if (s.zSource == ZSource.CHABAD) "Chabad" else "Hebcal"
    return if (day.source.isNotBlank() && !day.source.startsWith(chosen)) "Via " + day.source.substringBefore(" (") else ""
}

/** Wrap measured children, with optional equal distribution within each line. */
@Composable
fun SpreadRow(modifier: Modifier = Modifier, fill: Boolean = true, minGap: Dp = 6.dp, lineGap: Dp = 2.dp, content: @Composable () -> Unit) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val gap = minGap.roundToPx()
        val lg = lineGap.roundToPx()
        val maxW = constraints.maxWidth
        val ps = measurables.map { it.measure(Constraints(maxWidth = maxW)) }
        val lines = mutableListOf<MutableList<Placeable>>()
        var cur = mutableListOf<Placeable>()
        var w = 0
        for (pl in ps) {
            if (cur.isNotEmpty() && w + gap + pl.width > maxW) {
                lines += cur
                cur = mutableListOf()
                w = 0
            }
            w += pl.width + if (cur.isEmpty()) 0 else gap
            cur += pl
        }
        if (cur.isNotEmpty()) lines += cur
        val widest = lines.maxOfOrNull { l -> l.sumOf { it.width } + gap * (l.size - 1) } ?: 0
        val width = (if (fill && constraints.hasBoundedWidth) maxW else widest).coerceIn(constraints.minWidth, maxW)
        val heights = lines.map { l -> l.maxOf { it.height } }
        val height = (heights.sum() + lg * (lines.size - 1).coerceAtLeast(0)).coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(width, height) {
            var y = 0
            lines.forEachIndexed { li, l ->
                val extra = (width - l.sumOf { it.width } - gap * (l.size - 1)).coerceAtLeast(0)
                val space = if (fill) extra.toFloat() / (l.size + 1) else extra / 2f
                var x = space
                for (pl in l) {
                    pl.placeRelative(x.roundToInt(), y + (heights[li] - pl.height) / 2)
                    x += pl.width + gap + if (fill) space else 0f
                }
                y += heights[li] + lg
            }
        }
    }
}

/**
 * The first zman still ahead today. "Shabbos/Yom Tov ends" is highlighted separately for the whole Shabbos / Yom Tov
 * ([ShabbosEnds.Pick.inProgress]); before, that check used the coming candle lighting, which on Shabbos day is already
 * next Friday's, so nothing was highlighted on Shabbos.
 */
private fun nextToHighlight(rows: List<ZRow>, now: LocalDateTime): ZRow? {
    val today = now.toLocalDate()
    return rows.filter { it.time.isAfter(now) && it.time.toLocalDate() == today }.minByOrNull { it.time }
}

/** "45m", "1h 20m", "2h"; "<1m" in the last minute (it used to say "in 0m"). Empty when the time passed or is 3 hours or more away. */
private fun countdown(now: LocalDateTime, t: LocalDateTime): String {
    val m = Duration.between(now, t).toMinutes()
    return when {
        m < 0 || m >= 180 -> ""
        m >= 60 -> if (m % 60 == 0L) "${m / 60}h" else "${m / 60}h ${m % 60}m"
        m == 0L -> "<1m"
        else -> "${m}m"
    }
}

/** How the chips are arranged: [rows] lines of chips, text [size] in sp, each line [rowH] dp tall, [total] dp for the whole grid. */
private data class GridPlan(val rows: Int, val size: Int, val rowH: Float, val total: Float, val countdown: Boolean, val fits: Boolean)

private const val ZMIN_SIZE = 7

/**
 * How much smaller, in sp, the text may be in a layout with fewer lines before a layout with more lines is chosen instead.
 * Dec 16 it was 3, so one row could have text 3 sp smaller than 2 x 2 would give (a card set to 16 sp showed 13 sp in one row), and that
 * looked like the boxes had shrunk. It is 1 now: a card with room for one row no longer flips to 2 x 2 for a single sp (the reason it
 * was added), while the text stays within 1 sp of the biggest any layout allows.
 */
private const val PLAN_SLACK = 1

/**
 * Chooses how many lines to use and the text size for [count] two-line chips in a [widthDp] by [heightDp] area
 * (heightDp of 0 means the height is not limited). Every column count is tried. Dec 16: of the layouts that fit, the one with the
 * fewest lines wins as long as its text is within [PLAN_SLACK] sp of the biggest text any layout allows, then the larger text; before,
 * the biggest text won, so a card with room for one row still went to 2 x 2 whenever that allowed 1 sp more, and flipped when the
 * countdown line came and went. A layout without the countdown line also beats one with it that needs more lines. Text shrinks down to
 * [ZMIN_SIZE] sp and the chips use tight padding and line heights, so six Shabbos times still fit a small tile. The countdown line is
 * dropped if that is what it takes to fit. [fits] is false only when even that is too big; the card then scrolls.
 */
private fun planGrid(count: Int, labelChars: Int, base: Int, widthDp: Float, heightDp: Float, font: Float, wantCountdown: Boolean): GridPlan {
    val gap = 5f
    val avail = if (heightDp > 0f) heightDp else 1e6f
    fun attempt(countdown: Boolean): GridPlan {
        val all = ArrayList<GridPlan>()
        for (cols in 1..minOf(count.coerceAtLeast(1), 6)) {
            val rows = (count + cols - 1) / cols
            val perRow = (count + rows - 1) / rows
            val chipW = (widthDp - gap * (perRow - 1)) / perRow
            val rowAvail = (avail - gap * (rows - 1)) / rows
            var s = base
            var needH = 0f
            var needW = 0f
            while (true) {
                val labelLines = if (labelChars * 0.55f * (s - 1) * font + 10f <= chipW) 1 else 2
                needH = (((s - 1) * labelLines + (s + 3) + if (countdown) s - 2 else 0) * 1.2f) * font + 6f
                needW = 4.6f * (s + 3) * font + 10f
                if ((needW <= chipW && needH <= rowAvail) || s <= ZMIN_SIZE) break
                s--
            }
            val fits = needW <= chipW && needH <= rowAvail
            // Chips fill their line but never get absurdly tall when the card is much taller than they need.
            val rowH = if (heightDp > 0f && fits) minOf(rowAvail, needH * 1.8f) else needH
            val total = rows * rowH + gap * (rows - 1)
            all += GridPlan(rows, s, rowH, total, countdown, fits)
        }
        val fitting = all.filter { it.fits }
        if (fitting.isEmpty()) return all.minByOrNull { it.total } ?: GridPlan(count.coerceAtLeast(1), ZMIN_SIZE, 30f, 1e9f, countdown, false)
        val biggest = fitting.maxOf { it.size }
        return fitting.filter { it.size >= biggest - PLAN_SLACK }.minWithOrNull(compareBy<GridPlan>({ it.rows }, { -it.size }))!!
    }
    val first = attempt(wantCountdown)
    if (!wantCountdown) return first
    val plain = attempt(false)
    return when {
        !first.fits -> if (plain.fits) plain else first
        plain.fits && plain.rows < first.rows -> plain
        else -> first
    }
}

/** Splits [items] into [rowCount] lines whose lengths differ by at most one (5 in 2 lines is 3 + 2, 4 in 2 lines is 2 + 2). */
private fun <T> balanced(items: List<T>, rowCount: Int): List<List<T>> {
    val base = items.size / rowCount
    val extra = items.size % rowCount
    var start = 0
    return List(rowCount) { r ->
        val n = base + if (r < extra) 1 else 0
        items.subList(start, start + n).also { start += n }
    }
}

/**
 * One zman. [chipTint] and [nextTint] are the colors chosen in Settings \u2192 Colors for the Zmanim card's time boxes and
 * next-time box; null means the theme colors, as before.
 *
 * Candle lighting and Shabbos ends have their own color (the theme's secondary container), as they always had; the
 * owner preferred it to the plain box with a white outline tried on Dec 12. On the Zmanim card with its default color
 * ([onDefaultCard]) the card itself is that same color, so there they get a deeper shade of it: still colored, still a
 * box, no outline.
 *
 * Material 3 hierarchy (Dec 14): inside a chip the name is the small label (a dimmer shade of the chip's text color, regular weight) and the time
 * is the title (full strength, semibold; bold for the next one), as in a Material 3 list item; the chip's corner is the theme's medium shape. The type
 * roles are used for their weights and families, but the sizes stay the ones [planGrid] worked out and the letter spacing is left at zero, so the
 * grid's fit calculation is exactly what it was.
 */
@Composable
private fun ZChip(r: ZRow, isNext: Boolean, past: Boolean, use24h: Boolean, now: LocalDateTime, twoLine: Boolean, size: Int, onVideo: Boolean,
    modifier: Modifier = Modifier, fill: Boolean = false, showCountdown: Boolean = true,
    chipTint: BlockColors? = null, nextTint: BlockColors? = null, onDefaultCard: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val weekly = r.key in DailyZmanim.WEEKLY_KEYS
    val weeklyFill = if (onDefaultCard) colors.secondary.copy(alpha = 0.22f).compositeOver(colors.secondaryContainer) else colors.secondaryContainer
    val bg = when {
        onVideo && isNext -> Color(0xFF23456A)
        onVideo -> Color.Transparent
        isNext && nextTint != null -> nextTint.fill
        isNext && expressive -> colors.primary
        isNext -> colors.tertiaryContainer
        chipTint != null -> if (past) chipTint.fill.let { it.copy(alpha = it.alpha * 0.55f) } else chipTint.fill
        weekly && !past -> weeklyFill
        past -> colors.surfaceContainerLow
        else -> colors.surfaceContainerHigh
    }
    val ink = when {
        onVideo -> if (past) Color(0xFFD4DCE9) else Color.White
        isNext && nextTint != null -> nextTint.ink
        isNext && expressive -> colors.onPrimary
        isNext -> colors.onTertiaryContainer
        chipTint != null -> if (past) chipTint.ink.copy(alpha = 0.65f) else chipTint.ink
        weekly && !past -> colors.onSecondaryContainer
        past -> colors.onSurfaceVariant
        else -> colors.onSurface
    }
    // The name is a shade dimmer than the time, so the time reads first.
    val labelInk = ink.copy(alpha = ink.alpha * 0.82f)
    val cd = if (isNext && showCountdown) countdown(now, r.time) else ""
    val time = full(r.time, use24h)
    val shape = MaterialTheme.shapes.medium
    val labelStyle = MaterialTheme.typography.labelMedium
    val timeStyle = MaterialTheme.typography.titleMedium.merge(ZDigits)
    if (twoLine) {
        val box = if (fill) modifier else Modifier.widthIn(min = 70.dp, max = 180.dp)
        val pad = if (fill) Modifier.padding(horizontal = 4.dp, vertical = 3.dp) else Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        Column(box.clip(shape).background(bg).then(pad),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(r.label, style = labelStyle, fontSize = (size - 1).sp, lineHeight = ((size - 1) * 1.2f).sp, letterSpacing = 0.sp, color = labelInk,
                maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Text(time, style = timeStyle, fontSize = (size + 3).sp, lineHeight = ((size + 3) * 1.2f).sp, letterSpacing = 0.sp, color = ink,
                    fontWeight = if (isNext) FontWeight.Bold else if (past) FontWeight.Medium else FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (cd.isNotBlank()) Text("in $cd", style = labelStyle, fontSize = (size - 2).sp, lineHeight = ((size - 2) * 1.2f).sp, letterSpacing = 0.sp,
                color = ink, maxLines = 1)
        }
    } else {
        Text(Bidi.ltrLine("${r.label}  $time" + if (cd.isBlank()) "" else " ($cd)"), color = ink,
            fontSize = size.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clip(shape).background(bg).padding(horizontal = 7.dp, vertical = 3.dp))
    }
}

@Composable
private fun ZLine(s: AppSettings, spot: ZSpot, modifier: Modifier, twoLine: Boolean, size: Int, onVideo: Boolean, fill: Boolean,
    fitWidthDp: Float = 0f, fitHeightDp: Float = 0f) {
    val st by DailyZmanim.state.collectAsState()
    val months by HebcalMonth.data.collectAsState()
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) { while (true) { delay(20_000); now = LocalDateTime.now() } }
    val today = now.toLocalDate()
    val motzeiMin = ExtraPrefs.current.zMotzeiMin
    val weekly = remember(st, months, now, motzeiMin) { upcomingTimes(months, now) }
    val ends = remember(st, months, now, motzeiMin) { shabbosEndsPick(months, now) }
    val holyNow = ends?.inProgress == true
    val day = DailyZmanim.current(st, today)
    val rows = zRows(s, day, spot, weekly, today, ends)
    val next = nextToHighlight(rows, now)
    fun highlighted(r: ZRow) = r === next || (holyNow && r.key == "shabbosEnds" && r.time.isAfter(now))
    val note = staleNote(day, st.error, s)
    val warning = if (onVideo) Color(0xFFFFDEA0) else Palette.Warn
    val dir = if (s.zNames == ZNames.HEBREW) LayoutDirection.Rtl else LayoutDirection.Ltr
    val fontScale = LocalDensity.current.fontScale
    // Colors chosen in Settings \u2192 Colors apply to the Zmanim card only, not to the clock or the camera overlay.
    val onCard = spot == ZSpot.CARD && !onVideo
    val chipTint = if (onCard && tintCustom(TintSlot.ZMAN_CHIPS)) blockColors(TintSlot.ZMAN_CHIPS) else null
    val nextTint = if (onCard && tintCustom(TintSlot.ZMAN_NEXT)) blockColors(TintSlot.ZMAN_NEXT) else null
    // The card's default color is the same as the candle lighting / Shabbos ends color, so those boxes go a shade deeper there.
    val onDefaultCard = onCard && !tintCustom(TintSlot.ZMAN_TILE)
    // The card passes its real size, so the chips are laid out in a balanced grid sized to it.
    val plan = if (twoLine && fitWidthDp > 0f && rows.isNotEmpty()) {
        val countdownShown = rows.any { highlighted(it) && countdown(now, it.time).isNotBlank() }
        // Room for the one-line note above the grid: its line height (set on the note below, at most (size - 1) * 1.2 sp) plus the 5 dp gap.
        // It used to be a fixed 24 dp, but the note kept the theme's 24 sp line height, so with it showing the bottom row went past the card.
        val noteDp = if (note.isNotBlank()) (size - 1) * 1.2f * fontScale + 6f else 0f
        val gridHeight = if (fitHeightDp > 0f) (fitHeightDp - noteDp).coerceAtLeast(40f) else 0f
        planGrid(rows.size, rows.maxOf { it.label.length }, size, fitWidthDp, gridHeight, fontScale, countdownShown)
    } else null
    CompositionLocalProvider(LocalLayoutDirection provides dir) {
        if (rows.isEmpty()) {
            // Zmanim are chosen for this spot (every caller checks that first), so this never sends anyone to Settings: the times are
            // still loading or not loaded, or none of the chosen ones applies right now (for example only Shabbos times, mid-week).
            val msg = when {
                note.isNotBlank() -> note
                st.loading -> "Loading zmanim\u2026"
                day == null -> "Zmanim aren't loaded yet"
                else -> "No chosen zmanim to show right now"
            }
            val color = if (note.isNotBlank()) warning else if (onVideo) Color.White else LocalContentColor.current
            if (fitHeightDp > 0f) Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(msg, color = color, fontSize = (size - 1).sp, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            } else Text(msg, color = color, fontSize = (size - 1).sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = modifier)
        } else if (plan != null) {
            // Scrolls only when the chips cannot fit even at the smallest size; otherwise the grid sits centered, with no scrolling.
            val scrolls = fitHeightDp > 0f && !plan.fits
            val colMod = modifier
                .then(if (fitHeightDp > 0f) Modifier.fillMaxSize() else Modifier)
                .then(if (scrolls) Modifier.verticalScroll(rememberScrollState()) else Modifier)
            Column(colMod, horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = if (scrolls) Arrangement.spacedBy(5.dp) else Arrangement.spacedBy(5.dp, Alignment.CenterVertically)) {
                if (note.isNotBlank()) Text(note, color = warning, fontSize = (plan.size - 1).sp, lineHeight = ((plan.size - 1) * 1.2f).sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                balanced(rows, plan.rows).forEach { line ->
                    Row(Modifier.fillMaxWidth().height(plan.rowH.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        line.forEach { r ->
                            val past = s.zDimPast && !r.time.isAfter(now) && r.time.toLocalDate() == today
                            ZChip(r, highlighted(r), past, s.use24h, now, true, plan.size, onVideo, Modifier.weight(1f).fillMaxHeight(), fill = true,
                                showCountdown = plan.countdown, chipTint = chipTint, nextTint = nextTint, onDefaultCard = onDefaultCard)
                        }
                    }
                }
            }
        } else {
            SpreadRow(modifier, fill = fill, minGap = 5.dp, lineGap = 5.dp) {
                if (note.isNotBlank()) Text(note, color = warning, fontSize = (size - 1).sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                rows.forEach { r ->
                    val past = s.zDimPast && !r.time.isAfter(now) && r.time.toLocalDate() == today
                    ZChip(r, highlighted(r), past, s.use24h, now, twoLine, size, onVideo, onDefaultCard = onDefaultCard)
                }
            }
        }
    }
}

@Composable
fun ZmanimUnderFeed(s: AppSettings, modifier: Modifier = Modifier, overlay: Boolean = false) {
    if (s.zFields.none { it.spot == ZSpot.UNDER_FEED }) return
    val mod = if (overlay) modifier.clip(RoundedCornerShape(12.dp)).background(Color(0xB3000000)).padding(horizontal = 6.dp, vertical = 3.dp)
        else modifier.padding(horizontal = 2.dp)
    ZLine(s, ZSpot.UNDER_FEED, mod, twoLine = false, size = s.zFeedTextSp.coerceIn(11, 26), onVideo = overlay, fill = !overlay)
}

@Composable
fun ZmanimCard(s: AppSettings, modifier: Modifier = Modifier) {
    // Background and text color come from Settings \u2192 Colors \u2192 Zmanim card (the theme's secondary container by default).
    val tile = blockColors(TintSlot.ZMAN_TILE)
    // Same corner radius as the other tiles; 8 dp of padding keeps the corner chips clear of the rounded corners.
    Surface(modifier, shape = MaterialTheme.shapes.extraLarge, color = tile.fill, contentColor = tile.ink) {
        BoxWithConstraints(Modifier.padding(8.dp)) {
            val bounded = constraints.hasBoundedHeight
            if (s.zFields.none { it.spot == ZSpot.CARD }) {
                // Centered in the card, like the other card messages, instead of sitting in its top corner.
                Box(if (bounded) Modifier.fillMaxSize() else Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("Choose zmanim for this card in Settings \u2192 Zmanim.", style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                        modifier = Modifier.padding(6.dp))
                }
            } else ZLine(s, ZSpot.CARD, Modifier.fillMaxWidth(), twoLine = true,
                size = s.zFeedTextSp.coerceIn(12, 22), onVideo = false, fill = true,
                fitWidthDp = maxWidth.value, fitHeightDp = if (bounded) maxHeight.value else 0f)
        }
    }
}

@Composable
fun ZmanimClockItems(s: AppSettings, modifier: Modifier = Modifier) {
    if (s.zFields.none { it.spot == ZSpot.CLOCK }) return
    ZLine(s, ZSpot.CLOCK, modifier, twoLine = true, size = s.zFeedTextSp.coerceIn(12, 22), onVideo = false, fill = true)
}

@Composable
fun ZmanimSettings(s: AppSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by DailyZmanim.state.collectAsState()
    val months by HebcalMonth.data.collectAsState()
    val extras = ExtraPrefs.current
    val weekly = remember(st, months, extras.zMotzeiMin) { upcomingTimes(months) }
    var zipDraft by remember(s.zZip) { mutableStateOf(s.zZip) }
    var cityDraft by remember(s.zCityId) { mutableStateOf(s.zCityId) }
    var note by remember { mutableStateOf("") }
    val hebrew = s.zNames == ZNames.HEBREW
    SectionHeader("Zmanim", "Pick which times you want and where each one shows.")
    SectionHeader("1. Where the times come from")
    SettingsCard {
        ChoiceRow("Source", ZSource.entries.map { it to it.label }, s.zSource) { v -> Prefs.update { it.copy(zSource = v) } }
        Hint("Chabad.org uses a US ZIP code or city ID. If it stops answering, CamDeck falls back to Hebcal and shows a note. Hebcal uses the location in Settings \u2192 Weather.")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(zipDraft, { zipDraft = it.filter(Char::isDigit).take(5) }, label = { Text("ZIP code") }, singleLine = true,
                modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            OutlinedTextField(cityDraft, { cityDraft = it.filter(Char::isDigit).take(9) }, label = { Text("or Chabad.org city ID (optional)") }, singleLine = true,
                modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = {
                Prefs.update { it.copy(zZip = zipDraft, zCityId = cityDraft) }
                note = "Loading\u2026"
                scope.launch {
                    val ok = DailyZmanim.refresh(context, Prefs.current)
                    val d = DailyZmanim.state.value.day
                    note = if (ok && d != null) "Loaded ${d.entries.size} times from ${d.source}${if (d.place.isNotBlank()) " for ${d.place}" else ""}. ${DailyZmanim.preloadedCount()} of the next ${DailyZmanim.AHEAD} days saved on the tablet."
                        else "Failed: ${DailyZmanim.state.value.error}"
                }
            }) { Text("Save & load") }
            if (note.isNotBlank()) Text(note, color = Palette.TextDim, fontSize = 13.sp, modifier = Modifier.weight(1f))
        }
        Hint("Today plus the next ${DailyZmanim.AHEAD} days are downloaded for upcoming times, the full calendar and offline use (${remember(st) { DailyZmanim.preloadedCount() }} of ${DailyZmanim.AHEAD} ready now).")
        ChoiceRow("Candle lighting, minutes before shkiah", listOf(18, 20, 22, 30, 40).map { it to "$it" }, s.candleMinutes) { v -> Prefs.update { it.copy(candleMinutes = v) } }
        Hint("Used when the source doesn't supply candle lighting and in the calendar. Chabad.org uses its own rule.")
        ChoiceRow("Shabbos ends, minutes after shkiah", listOf(0 to "Source", 40 to "40", 42 to "42", 45 to "45", 50 to "50", 60 to "60", 72 to "72"),
            extras.zMotzeiMin) { v -> ExtraPrefs.update { it.copy(zMotzeiMin = v) } }
        Hint("Pick your community's custom (72 is Rabbeinu Tam). \"Source\" keeps the zmanim source's own time. Applies to Yom Tov endings too.")
    }
    SectionHeader("2. How they look")
    SettingsCard {
        ChoiceRow("Names", ZNames.entries.map { it to it.label }, s.zNames) { v -> Prefs.update { it.copy(zNames = v) } }
        SliderRow("Text size", s.zFeedTextSp, 11..26, 1, { "$it" }) { v -> Prefs.update { it.copy(zFeedTextSp = v) } }
        SwitchRow("Dim times that passed; highlight the next one with a countdown", null, s.zDimPast) { v -> Prefs.update { it.copy(zDimPast = v) } }
        ChoiceRow("Candle lighting & Shabbos ends: show", listOf(7 to "All week", 2 to "From 2 days before", 1 to "From the day before", 0 to "Only Erev Shabbos & Shabbos"),
            extras.zShabbosDays) { v -> ExtraPrefs.update { it.copy(zShabbosDays = v) } }
        Hint("Shabbos ends shows the coming Shabbos; a Yom Tov's end shows only during that Yom Tov, and is highlighted until it ends. The card's colors are in Settings \u2192 Colors.")
    }
    SectionHeader("3. Where they show")
    SettingsCard {
        Hint("Each zman goes in one place: next to the time, under the camera, or in a Zmanim card.")
        val allIn: ZSpot? = s.zFields.map { it.spot }.distinct().singleOrNull()
        ChoiceRow("Move all chosen zmanim to", listOf<Pair<ZSpot?, String>>(ZSpot.CLOCK to "Next to the time", ZSpot.UNDER_FEED to "Under the camera", ZSpot.CARD to "Zmanim card"), allIn) { v ->
            if (v != null) Prefs.update { old -> old.copy(zFields = old.zFields.ifEmpty { DEFAULT_ZFIELDS }.map { it.copy(spot = v) },
                zPlacement = if (v == ZSpot.CARD && old.zPlacement == Placement.OFF) Placement.SIDE else old.zPlacement) }
        }
        if (s.zFields.any { it.spot == ZSpot.UNDER_FEED }) SwitchRow("Under the camera: draw over the bottom of the video",
            "Off: a slim line below the video instead (uses a little space).", s.zFeedOverlay) { v -> Prefs.update { it.copy(zFeedOverlay = v) } }
        if (s.zFields.any { it.spot == ZSpot.CARD } || s.zPlacement != Placement.OFF) ChoiceRow("Zmanim card position", Placement.entries.map { it to it.label }, s.zPlacement) { v ->
            Prefs.update { it.copy(zPlacement = v) }
        }
    }
    SectionHeader("4. Which zmanim", "Tap where each one goes, or \"Off\". Arrows change the order.")
    SettingsCard {
        val day = DailyZmanim.current(st)
        val chosen = s.zFields.map { it.ck() }.distinct()
        val keys = (DailyZmanim.NAMES.keys + day?.entries.orEmpty().map { it.key } + chosen).distinct()
        (chosen + keys.filter { it !in chosen }).forEach { key ->
            val f = s.zFields.firstOrNull { it.ck() == key }
            val e = day?.entries?.firstOrNull { it.key == key }
            val idx = chosen.indexOf(key)
            val time = if (key in DailyZmanim.WEEKLY_KEYS) weekly[key] else e?.time
            fun move(delta: Int) = Prefs.update { old ->
                val l = old.zFields.toMutableList()
                val i = l.indexOfFirst { it.ck() == key }
                if (i >= 0 && i + delta in l.indices) { val field = l.removeAt(i); l.add(i + delta, field) }
                old.copy(zFields = l)
            }
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(Bidi.ltrLine(DailyZmanim.label(key, hebrew, e)), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                        val timeText = when {
                            time == null -> "not in today's data"
                            time.toLocalDate() != LocalDate.now() -> time.format(DateTimeFormatter.ofPattern("EEE ", Locale.getDefault())) + full(time, s.use24h)
                            else -> full(time, s.use24h)
                        }
                        Text(listOf(timeText, DailyZmanim.DESCRIPTIONS[key].orEmpty()).filter { it.isNotBlank() }.joinToString("  \u00B7  "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (idx >= 0) {
                        IconButton(enabled = idx > 0, onClick = { move(-1) }) { Icon(Icons.Filled.KeyboardArrowUp, "Move up") }
                        IconButton(enabled = idx < chosen.lastIndex, onClick = { move(1) }) { Icon(Icons.Filled.KeyboardArrowDown, "Move down") }
                    }
                }
                FlowRowSimple(listOf(ZSpot.CLOCK, ZSpot.UNDER_FEED, ZSpot.CARD, ZSpot.OFF).map { spot ->
                    @Composable {
                        FilterChip(selected = (f?.spot ?: ZSpot.OFF) == spot, label = { Text(if (spot == ZSpot.OFF) "Off" else spot.label) }, onClick = {
                            Prefs.update { old ->
                                val l = old.zFields.toMutableList()
                                val i = l.indexOfFirst { it.ck() == key }
                                if (spot == ZSpot.OFF) { if (i >= 0) l.removeAt(i) }
                                else if (i >= 0) l[i] = l[i].copy(key = key, spot = spot)
                                else l.add(ZField(key, spot))
                                old.copy(zFields = l)
                            }
                        })
                    }
                })
            }
            ThinDivider()
        }
    }
    TorahBitsSettings()
}
