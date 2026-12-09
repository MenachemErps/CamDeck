@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.data.AppSettings
import app.camdeck.data.DEFAULT_ZFIELDS
import app.camdeck.data.ExtraPrefs
import app.camdeck.data.Placement
import app.camdeck.data.Prefs
import app.camdeck.data.ZField
import app.camdeck.data.ZNames
import app.camdeck.data.ZSource
import app.camdeck.data.ZSpot
import app.camdeck.info.DailyZmanim
import app.camdeck.info.HebcalMonth
import app.camdeck.info.HolidayItem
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

/** Hebrew day abbreviations, indexed by DayOfWeek.value (Monday = 1 ... Sunday = 7). */
private val HE_DAYS = arrayOf("", "\u05D1\u05F3", "\u05D2\u05F3", "\u05D3\u05F3", "\u05D4\u05F3", "\u05D5\u05F3", "\u05E9\u05F4\u05E7", "\u05D0\u05F3")

/** Clean, slightly narrow numbers for the zman times (built into Android, no download). */
private val ZTimeFont = FontFamily(Typeface.create("sans-serif-condensed", Typeface.NORMAL))

/** Same-width digits, so times line up and don't jiggle. */
private val ZDigits = TextStyle(fontFeatureSettings = "tnum")

/** Text colours on the dark cards: brighter than the general dim grey so they read from a distance. */
private val ZLabel = Color(0xFFC3CCD9)
private val ZTime = Color(0xFFF3F6FB)

/** The field's key under its current name (older versions used "nextCandles" / "nextHavdalah"). */
private fun ZField.ck(): String = DailyZmanim.canonicalKey(key)

/**
 * Candle lighting and Shabbos / Yom Tov end from the month's Hebcal calendar: today's if there is
 * one (kept for the rest of the day, dimmed once it passed), otherwise the coming one. Returned
 * under the current keys ("candles", "shabbosEnds") and the old ones for any older caller.
 */
internal fun weeklyTimes(all: Map<String, List<HolidayItem>>, now: LocalDateTime = LocalDateTime.now()): Map<String, LocalDateTime> {
    val ym = YearMonth.from(now)
    val items = all[ym.toString()].orEmpty() + all[ym.plusMonths(1).toString()].orEmpty()
    val today = now.toLocalDate()
    fun pick(category: String): LocalDateTime? {
        val times = items.mapNotNull { h -> if (h.category == category) h.time else null }.sorted()
        return times.firstOrNull { it.toLocalDate() == today } ?: times.firstOrNull { it.isAfter(now) }
    }
    val out = mutableMapOf<String, LocalDateTime>()
    pick("candles")?.let { out["candles"] = it; out["nextCandles"] = it }
    pick("havdalah")?.let { out["shabbosEnds"] = it; out["nextHavdalah"] = it }
    return out
}

/**
 * The coming candle lighting / Shabbos end, all week. Prefers the zmanim source's own times from
 * the 8-day preload (Chabad.org gives them), and falls back to Hebcal's calendar (which uses the
 * "minutes before shkiah" setting) when the source doesn't have them.
 */
internal fun upcomingTimes(months: Map<String, List<HolidayItem>>, now: LocalDateTime = LocalDateTime.now()): Map<String, LocalDateTime> {
    val hebcal = weeklyTimes(months, now)
    val out = mutableMapOf<String, LocalDateTime>()
    for (k in DailyZmanim.WEEKLY_KEYS) {
        (DailyZmanim.upcoming(k, now) ?: hebcal[k])?.let { out[k] = it }
    }
    return out
}

/**
 * Settings -> Zmanim -> "Candle lighting & Shabbos ends: show". With [days] < 7 they are only shown
 * when the candle lighting or the end is today or at most [days] days away, so they appear before
 * Shabbos / Yom Tov, stay through it, and disappear after it. 7 = all week.
 */
internal fun weeklyVisible(weekly: Map<String, LocalDateTime>, today: LocalDate, days: Int = ExtraPrefs.current.zShabbosDays): Boolean {
    if (days >= 7) return true
    return listOfNotNull(weekly["candles"], weekly["shabbosEnds"]).any {
        ChronoUnit.DAYS.between(today, it.toLocalDate()) in 0..days.toLong()
    }
}

private fun zRows(s: AppSettings, day: DailyZmanim.Day?, spot: ZSpot, weekly: Map<String, LocalDateTime>): List<ZRow> {
    val hebrew = s.zNames == ZNames.HEBREW
    val today = LocalDate.now()
    val weeklyOn = weeklyVisible(weekly, today)
    return s.zFields.filter { it.spot == spot }.distinctBy { it.ck() }.mapNotNull { f ->
        val key = f.ck()
        if (key in DailyZmanim.WEEKLY_KEYS) {
            if (!weeklyOn) return@mapNotNull null
            val t = weekly[key] ?: return@mapNotNull null
            val base = f.label.ifBlank { DailyZmanim.label(key, hebrew) }
            // Say which day when it isn't today: "Candle lighting Fri".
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

private fun fmt(t: LocalDateTime, use24h: Boolean): String =
    t.format(DateTimeFormatter.ofPattern(if (use24h) "HH:mm" else "h:mm", Locale.US))

private fun ampm(t: LocalDateTime): String = t.format(DateTimeFormatter.ofPattern("a", Locale.US))

private fun full(t: LocalDateTime, use24h: Boolean): String = if (use24h) fmt(t, true) else fmt(t, false) + " " + ampm(t)

@Composable
private fun rememberNowMinute(): LocalDateTime {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(20_000)
            now = LocalDateTime.now()
        }
    }
    return now
}

/**
 * A warning shown in front of the zmanim, or "" when all is well:
 *  - "Dec 6 - not updated" when the data isn't today's;
 *  - "via Hebcal" when today's times came from the other source because the chosen one failed.
 */
private fun staleNote(day: DailyZmanim.Day?, error: String, s: AppSettings): String {
    if (day == null) return if (error.isNotBlank()) "\u26A0 Zmanim unavailable: $error" else ""
    if (day.date != LocalDate.now()) {
        return "\u26A0 " + day.date.format(DateTimeFormatter.ofPattern("EEE MMM d", Locale.US)) + " \u2014 not updated"
    }
    val chosen = if (s.zSource == ZSource.CHABAD) "Chabad" else "Hebcal"
    if (day.source.isNotBlank() && !day.source.startsWith(chosen)) {
        return "\u26A0 via " + day.source.substringBefore(" (")
    }
    return ""
}

/**
 * Lays children out in lines. Each line's free space is shared evenly between the items, so a
 * short list spreads across the width instead of leaving an empty box. Items that don't fit go to
 * another line instead of being scrolled out of sight. With [fill] = false the row is only as wide
 * as its widest line (used for the overlay on the video).
 */
@Composable
fun SpreadRow(modifier: Modifier = Modifier, fill: Boolean = true, minGap: Dp = 6.dp, lineGap: Dp = 2.dp, content: @Composable () -> Unit) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val gap = minGap.roundToPx()
        val lg = lineGap.roundToPx()
        val maxW = if (constraints.hasBoundedWidth) constraints.maxWidth else Constraints.Infinity
        val ps = measurables.map { it.measure(Constraints(maxWidth = maxW)) }
        val lines = mutableListOf<MutableList<Placeable>>()
        var cur = mutableListOf<Placeable>()
        var w = 0
        for (pl in ps) {
            val add = if (cur.isEmpty()) pl.width else w + gap + pl.width
            if (cur.isNotEmpty() && add > maxW) {
                lines += cur
                cur = mutableListOf(pl)
                w = pl.width
            } else {
                cur += pl
                w = add
            }
        }
        if (cur.isNotEmpty()) lines += cur
        val widest = lines.maxOfOrNull { l -> l.sumOf { it.width } + gap * (l.size - 1) } ?: 0
        val width = (if (fill && constraints.hasBoundedWidth) constraints.maxWidth else minOf(widest, maxW))
            .coerceAtLeast(constraints.minWidth)
        val heights = lines.map { l -> l.maxOf { it.height } }
        val height = (heights.sum() + lg * (lines.size - 1).coerceAtLeast(0))
            .coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(width, height) {
            var y = 0
            lines.forEachIndexed { li, l ->
                val total = l.sumOf { it.width }
                val space = if (fill) ((width - total).toFloat() / (l.size + 1)).coerceAtLeast(0f)
                else ((width - total - gap * (l.size - 1)).toFloat() / 2f).coerceAtLeast(0f)
                var x = space
                for (pl in l) {
                    pl.placeRelative(x.roundToInt(), y + (heights[li] - pl.height) / 2)
                    x += pl.width + if (fill) space else gap.toFloat()
                }
                y += heights[li] + lg
            }
        }
    }
}

/**
 * Which zman gets the highlight (and the countdown):
 *  - the first one still ahead *today*;
 *  - during Shabbos / Yom Tov (candle lighting passed, the end still ahead, under ~3 days apart),
 *    "Shabbos/Yom Tov ends" is also eligible, so it stays highlighted through Friday night.
 */
private fun nextToHighlight(rows: List<ZRow>, weekly: Map<String, LocalDateTime>, now: LocalDateTime): ZRow? {
    val today = now.toLocalDate()
    val candles = weekly["candles"]
    val ends = weekly["shabbosEnds"]
    val inShabbos = candles != null && ends != null && !candles.isAfter(now) && ends.isAfter(now) &&
        Duration.between(candles, ends).toHours() < 80
    return rows.filter { r ->
        r.time.isAfter(now) && (r.time.toLocalDate() == today || (inShabbos && r.key == "shabbosEnds"))
    }.minByOrNull { it.time }
}

private fun countdown(now: LocalDateTime, t: LocalDateTime): String {
    val m = Duration.between(now, t).toMinutes()
    return when {
        m < 0 || m >= 180 -> ""
        m >= 60 -> "${m / 60}h ${m % 60}m"
        else -> "${m}m"
    }
}

/**
 * One zman. Two-line (name over time) for the clock bar and card, one line for under the video.
 * The time is the big part, in a clean narrow font with same-width digits; am/pm sits small on the
 * same baseline instead of floating above it. The next one gets a soft highlighted pill and the
 * countdown under it. The time part is always laid out left to right, also when the row of Hebrew
 * names runs right to left.
 */
@Composable
private fun ZChip(r: ZRow, isNext: Boolean, past: Boolean, use24h: Boolean, now: LocalDateTime, twoLine: Boolean, size: Int, onVideo: Boolean) {
    val dim = if (onVideo) Color(0xE6FFFFFF) else ZLabel
    val main = if (onVideo) Color.White else ZTime
    val timeColor = when { isNext -> Palette.Accent; past -> main.copy(alpha = 0.45f); else -> main }
    val labelColor = when { isNext -> Palette.Accent; past -> dim.copy(alpha = 0.5f); else -> dim }
    val bg = if (isNext) Palette.Accent.copy(alpha = if (onVideo) 0.30f else 0.16f) else Color.Transparent
    val cd = if (isNext) countdown(now, r.time) else ""
    val weight = if (isNext) FontWeight.Bold else FontWeight.Medium
    if (twoLine) {
        Column(
            Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(bg)
                .then(if (isNext) Modifier.border(1.dp, Palette.Accent.copy(alpha = 0.45f), RoundedCornerShape(12.dp)) else Modifier)
                .padding(horizontal = 10.dp, vertical = 3.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(r.label, fontSize = (size - 3).sp, lineHeight = (size).sp, color = labelColor, fontWeight = FontWeight.Medium, maxLines = 1)
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        fmt(r.time, use24h), fontSize = (size + 5).sp, lineHeight = (size + 7).sp, fontWeight = weight,
                        color = timeColor, fontFamily = ZTimeFont, style = ZDigits
                    )
                    if (!use24h) {
                        Text(
                            ampm(r.time).lowercase(), fontSize = (size - 5).coerceAtLeast(9).sp, color = labelColor,
                            fontFamily = ZTimeFont, modifier = Modifier.padding(start = 2.dp, bottom = 3.dp)
                        )
                    }
                }
            }
            if (cd.isNotBlank()) {
                Text("in $cd", fontSize = (size - 5).coerceAtLeast(9).sp, lineHeight = (size - 3).sp, color = Palette.Accent, fontWeight = FontWeight.SemiBold)
            }
        }
    } else {
        Row(
            Modifier.clip(RoundedCornerShape(8.dp)).background(bg).padding(horizontal = 6.dp, vertical = 1.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(r.label, fontSize = (size - 3).sp, color = labelColor, maxLines = 1, modifier = Modifier.padding(end = 4.dp))
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(fmt(r.time, use24h), fontSize = size.sp, fontWeight = weight, color = timeColor, fontFamily = ZTimeFont, style = ZDigits)
                    if (!use24h) Text(ampm(r.time).lowercase(), fontSize = (size - 6).coerceAtLeast(8).sp, color = labelColor, modifier = Modifier.padding(start = 1.dp))
                    if (cd.isNotBlank()) Text(" ($cd)", fontSize = (size - 4).coerceAtLeast(8).sp, color = Palette.Accent)
                }
            }
        }
    }
}

@Composable
private fun ZLine(s: AppSettings, spot: ZSpot, modifier: Modifier, twoLine: Boolean, size: Int, onVideo: Boolean, fill: Boolean) {
    val st by DailyZmanim.state.collectAsState()
    val months by HebcalMonth.data.collectAsState()
    val now = rememberNowMinute()
    val weekly = remember(st, months, now) { upcomingTimes(months, now) }
    val day = DailyZmanim.current(st, now.toLocalDate())
    val rows = zRows(s, day, spot, weekly)
    val next = nextToHighlight(rows, weekly, now)
    val note = staleNote(day, st.error, s)
    val dir = if (s.zNames == ZNames.HEBREW) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(LocalLayoutDirection provides dir) {
        if (rows.isEmpty()) {
            Text(
                when {
                    note.isNotBlank() -> note
                    st.loading -> "Loading zmanim\u2026"
                    else -> "Zmanim: Settings \u2192 Zmanim"
                },
                color = if (note.isNotBlank()) Palette.Warn else if (onVideo) Color(0xCCFFFFFF) else ZLabel,
                fontSize = (size - 3).sp, maxLines = 1, modifier = modifier
            )
        } else {
            SpreadRow(modifier, fill = fill) {
                if (note.isNotBlank()) Text(note, color = Palette.Warn, fontSize = (size - 4).coerceAtLeast(9).sp, maxLines = 1)
                rows.forEach { r ->
                    val past = s.zDimPast && !r.time.isAfter(now) && r.time.toLocalDate() == now.toLocalDate()
                    ZChip(r, r === next, past, s.use24h, now, twoLine, size, onVideo)
                }
            }
        }
    }
}

/**
 * Zmanim set to "Under the camera". With [overlay] they sit on a translucent strip over the bottom
 * of the video and take no screen space; otherwise they form one slim line under it.
 */
@Composable
fun ZmanimUnderFeed(s: AppSettings, modifier: Modifier = Modifier, overlay: Boolean = false) {
    if (s.zFields.none { it.spot == ZSpot.UNDER_FEED }) return
    val size = s.zFeedTextSp.coerceIn(11, 26)
    val mod = if (overlay) {
        modifier.clip(RoundedCornerShape(12.dp)).background(Color(0xB3000000)).padding(horizontal = 6.dp, vertical = 3.dp)
    } else {
        modifier.padding(horizontal = 2.dp)
    }
    ZLine(s, ZSpot.UNDER_FEED, mod, twoLine = false, size = size, onVideo = overlay, fill = !overlay)
}

/** Optional card version (side panel / above / below / home tile): name over time, centred in the card. */
@Composable
fun ZmanimCard(s: AppSettings, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Palette.Card)
            .border(1.dp, Palette.Stroke, RoundedCornerShape(20.dp))
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.Center
    ) {
        if (s.zFields.none { it.spot == ZSpot.CARD }) {
            Text("Choose zmanim for this card in Settings \u2192 Zmanim.", color = ZLabel, fontSize = 13.sp, modifier = Modifier.padding(6.dp))
        } else {
            ZLine(
                s, ZSpot.CARD, Modifier.fillMaxWidth(), twoLine = true,
                size = s.zFeedTextSp.coerceIn(12, 22), onVideo = false, fill = true
            )
        }
    }
}

/** Zmanim placed in the clock bar: name over time, spread across the free space. */
@Composable
fun ZmanimClockItems(s: AppSettings, modifier: Modifier = Modifier) {
    if (s.zFields.none { it.spot == ZSpot.CLOCK }) return
    ZLine(s, ZSpot.CLOCK, modifier, twoLine = true, size = s.zFeedTextSp.coerceIn(12, 22), onVideo = false, fill = true)
}

// ------------------------------------------------------------------ settings

@Composable
fun ZmanimSettings(s: AppSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by DailyZmanim.state.collectAsState()
    val months by HebcalMonth.data.collectAsState()
    val weekly = remember(st, months) { upcomingTimes(months) }
    var zipDraft by remember(s.zZip) { mutableStateOf(s.zZip) }
    var cityDraft by remember(s.zCityId) { mutableStateOf(s.zCityId) }
    var note by remember { mutableStateOf("") }
    val hebrew = s.zNames == ZNames.HEBREW
    val extras = ExtraPrefs.current

    SectionHeader(
        "Zmanim",
        "Every zman on screen comes from here. Pick which ones you want, then where each one shows: " +
            "next to the time, under the camera, or in a Zmanim card."
    )

    SettingsCard {
        Text("1. Where the times come from", color = Palette.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        ChoiceRow("Source", ZSource.entries.map { it to it.label }, s.zSource) { v -> Prefs.update { it.copy(zSource = v) } }
        Hint(
            "Chabad.org: the same times as the Chabad.org zmanim page, for a US ZIP code. Not an official public " +
                "service, so if it stops answering CamDeck uses Hebcal instead and says so on screen.\n" +
                "Hebcal: official and free, calculated for the location set in Settings \u2192 Weather."
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                zipDraft, { zipDraft = it.filter { c -> c.isDigit() }.take(5) },
                label = { Text("ZIP code") }, singleLine = true, modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )
            Spacer(Modifier.width(8.dp))
            OutlinedTextField(
                cityDraft, { cityDraft = it.filter { c -> c.isDigit() }.take(9) },
                label = { Text("or Chabad.org city ID (optional)") }, singleLine = true, modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = {
                Prefs.update { it.copy(zZip = zipDraft, zCityId = cityDraft) }
                note = "Loading\u2026"
                scope.launch {
                    val ok = DailyZmanim.refresh(context, Prefs.current)
                    val d = DailyZmanim.state.value.day
                    note = if (ok && d != null) {
                        "Loaded ${d.entries.size} times from ${d.source}${if (d.place.isNotBlank()) " for ${d.place}" else ""}. " +
                            "${DailyZmanim.preloadedCount()} of the next ${DailyZmanim.AHEAD} days saved on the tablet."
                    } else "Failed: ${DailyZmanim.state.value.error}"
                }
            }) { Text("Save & load") }
            if (note.isNotBlank()) Text(note, color = Palette.TextDim, fontSize = 13.sp, modifier = Modifier.weight(1f))
        }
        Hint(
            "Today plus the next ${DailyZmanim.AHEAD} days are downloaded and kept on the tablet " +
                "(${remember(st) { DailyZmanim.preloadedCount() }} of ${DailyZmanim.AHEAD} ready now). They're used for the coming " +
                "candle lighting and Shabbos end, for the zmanim of a day in the big calendar, and if the internet is down at midnight."
        )
        ChoiceRow(
            "Candle lighting, minutes before shkiah",
            listOf(18 to "18", 20 to "20", 22 to "22", 30 to "30", 40 to "40"), s.candleMinutes
        ) { v -> Prefs.update { it.copy(candleMinutes = v) } }
        Hint("Used when the zmanim source doesn't give candle lighting itself (Hebcal), and in the calendar. Chabad.org's time uses its own rule.")
    }

    SettingsCard {
        Text("2. How they look", color = Palette.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        ChoiceRow("Names", ZNames.entries.map { it to it.label }, s.zNames) { v -> Prefs.update { it.copy(zNames = v) } }
        SliderRow("Text size", s.zFeedTextSp, 11..26, 1, { "$it" }) { v -> Prefs.update { it.copy(zFeedTextSp = v) } }
        SwitchRow("Dim times that passed; highlight the next one with a countdown", null, s.zDimPast) { v -> Prefs.update { it.copy(zDimPast = v) } }
        ChoiceRow(
            "Candle lighting & Shabbos ends: show",
            listOf(
                7 to "All week",
                2 to "From 2 days before",
                1 to "From the day before",
                0 to "Only Erev Shabbos & Shabbos",
            ),
            extras.zShabbosDays
        ) { v -> ExtraPrefs.update { it.copy(zShabbosDays = v) } }
        Hint("Yom Tov works the same way. Outside that time the two zmanim are left out, so the other zmanim get the room.")
    }

    SettingsCard {
        Text("3. Where they show", color = Palette.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Hint(
            "\u2022 Next to the time: in the clock bar, beside the date. Takes no extra space.\n" +
                "\u2022 Under the camera: one line on the bottom edge of the video.\n" +
                "\u2022 Zmanim card: its own card, placed like the weather card.\n" +
                "Each zman goes in one place only, so nothing is shown twice."
        )
        val allIn: ZSpot? = s.zFields.map { it.spot }.distinct().singleOrNull()
        ChoiceRow(
            "Move all chosen zmanim to",
            listOf<Pair<ZSpot?, String>>(
                ZSpot.CLOCK to "Next to the time",
                ZSpot.UNDER_FEED to "Under the camera",
                ZSpot.CARD to "Zmanim card",
            ),
            allIn
        ) { v ->
            if (v != null) Prefs.update { st2 ->
                val base = st2.zFields.ifEmpty { DEFAULT_ZFIELDS }
                st2.copy(
                    zFields = base.map { it.copy(spot = v) },
                    zPlacement = if (v == ZSpot.CARD && st2.zPlacement == Placement.OFF) Placement.SIDE else st2.zPlacement
                )
            }
        }
        if (s.zFields.any { it.spot == ZSpot.UNDER_FEED }) {
            SwitchRow(
                "Under the camera: draw over the bottom of the video",
                "Off: a slim line below the video instead (uses a little space).",
                s.zFeedOverlay
            ) { v -> Prefs.update { it.copy(zFeedOverlay = v) } }
        }
        if (s.zFields.any { it.spot == ZSpot.CARD } || s.zPlacement != Placement.OFF) {
            ChoiceRow("Zmanim card position", Placement.entries.map { it to it.label }, s.zPlacement) { v ->
                Prefs.update { it.copy(zPlacement = v) }
            }
        }
    }

    SectionHeader("4. Which zmanim", "Tap where each one goes, or \"Off\". Arrows change the order.")
    SettingsCard {
        val day = DailyZmanim.current(st)
        val chosen = s.zFields.map { it.ck() }.distinct()
        val keys = (DailyZmanim.NAMES.keys + (day?.entries?.map { it.key } ?: emptyList()) + chosen).distinct()
        val ordered = chosen + keys.filter { it !in chosen }
        ordered.forEach { key ->
            val f = s.zFields.firstOrNull { it.ck() == key }
            val e = day?.entries?.firstOrNull { it.key == key }
            val idx = chosen.indexOf(key)
            val time = if (key in DailyZmanim.WEEKLY_KEYS) weekly[key] else e?.time
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(Bidi.ltrLine(DailyZmanim.label(key, hebrew, e)), color = Palette.Text, fontSize = 15.sp)
                        val desc = DailyZmanim.DESCRIPTIONS[key].orEmpty()
                        val timeText = when {
                            time == null -> "not in today's data"
                            time.toLocalDate() != LocalDate.now() -> time.format(DateTimeFormatter.ofPattern("EEE ", Locale.getDefault())) + full(time, s.use24h)
                            else -> full(time, s.use24h)
                        }
                        Text(listOf(timeText, desc).filter { it.isNotBlank() }.joinToString("  \u00B7  "), color = Palette.TextDim, fontSize = 12.sp)
                    }
                    if (idx >= 0) {
                        TextButton(enabled = idx > 0, onClick = {
                            Prefs.update { st2 ->
                                val l = st2.zFields.toMutableList(); val i = l.indexOfFirst { it.ck() == key }
                                if (i > 0) { val x = l.removeAt(i); l.add(i - 1, x) }
                                st2.copy(zFields = l)
                            }
                        }) { Text("\u25B2") }
                        TextButton(enabled = idx < chosen.size - 1, onClick = {
                            Prefs.update { st2 ->
                                val l = st2.zFields.toMutableList(); val i = l.indexOfFirst { it.ck() == key }
                                if (i >= 0 && i < l.size - 1) { val x = l.removeAt(i); l.add(i + 1, x) }
                                st2.copy(zFields = l)
                            }
                        }) { Text("\u25BC") }
                    }
                }
                FlowRowSimple(listOf(ZSpot.CLOCK, ZSpot.UNDER_FEED, ZSpot.CARD, ZSpot.OFF).map { spot ->
                    @Composable {
                        val sel = (f?.spot ?: ZSpot.OFF) == spot
                        Text(
                            if (spot == ZSpot.OFF) "Off" else spot.label,
                            color = if (sel) Palette.OnAccent else Palette.Text, fontSize = 13.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (sel) Palette.Accent else Palette.CardHi)
                                .clickable {
                                    Prefs.update { st2 ->
                                        val l = st2.zFields.toMutableList()
                                        val i = l.indexOfFirst { it.ck() == key }
                                        if (spot == ZSpot.OFF) {
                                            if (i >= 0) l.removeAt(i)
                                        } else if (i >= 0) {
                                            l[i] = l[i].copy(key = key, spot = spot)
                                        } else {
                                            l.add(ZField(key, spot))
                                        }
                                        st2.copy(zFields = l)
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                })
            }
            ThinDivider()
        }
    }

    TorahBitsSettings()
}
