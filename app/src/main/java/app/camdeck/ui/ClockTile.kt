package app.camdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.data.AppSettings
import app.camdeck.data.CustomEvent
import app.camdeck.data.Placement
import app.camdeck.data.ZSpot
import app.camdeck.info.DailyZmanim
import app.camdeck.info.EventStore
import app.camdeck.info.HebcalMonth
import app.camdeck.info.HebrewDate
import app.camdeck.info.HolidayItem
import app.camdeck.info.TorahBits
import app.camdeck.info.WeatherRepository
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The clock bar as a home-screen tile. Instead of shrinking or blowing up a picture of the bar,
 * every font is sized from the tile itself:
 *  - the scale comes from the tile's height (a 2-row tile is about the old bar), and is held back
 *    when the tile is narrow, so a short wide tile and a tall narrow one both look right;
 *  - the layout always uses the tile's real width, so the Hebrew date gets the room it needs and
 *    is never cut to "כ״ח כס…": the holiday / parsha line and the events shorten first;
 *  - the time, Hebrew date and events are centred in the tile's height, with no dead band.
 * Redraws once a minute, or every second only when seconds are shown.
 */
@Composable
internal fun ClockTileBar(s: AppSettings, updateReady: Boolean, setupIncomplete: Boolean, onOpenSettings: () -> Unit, modifier: Modifier) {
    val now by produceState(System.currentTimeMillis(), s.showSeconds) {
        val step = if (s.showSeconds) 1_000L else 60_000L
        while (true) {
            value = System.currentTimeMillis()
            delay(step - (value % step) + 5)
        }
    }
    val date = Date(now)
    val weather by WeatherRepository.state.collectAsState()
    val months by HebcalMonth.data.collectAsState()
    val zst by DailyZmanim.state.collectAsState()
    val minute = now / 60_000
    val rolled = remember(minute, zst, s.hebChange) { hebRolled(s, DailyZmanim.current(zst)) }
    val hebDate = remember(minute, rolled, s.hebrewDateHebrew, s.hebNightLabel) {
        HebrewDate.clockText(now, rolled, s.hebrewDateHebrew, s.hebNightLabel)
    }
    val extras = remember(months, minute / 10, s.hebrewDateHebrew) { tileExtras(months, s.hebrewDateHebrew) }
    val events = remember(minute, s.customEvents, s.eventsInClock) { EventStore.clockItems(s) }
    // Only when something would actually show: candle lighting / Shabbos end set to show around
    // Shabbos only leave their spot (and give the events their room back) the rest of the week.
    val hasZmanim = remember(minute, zst, months, s.zFields) { clockZmanimShowing(s, zst, months) }
    val pattern = when {
        s.use24h && s.showSeconds -> "HH:mm:ss"
        s.use24h -> "HH:mm"
        s.showSeconds -> "h:mm:ss"
        else -> "h:mm"
    }
    val timeFmt = remember(pattern) { SimpleDateFormat(pattern, Locale.getDefault()) }
    val ampmFmt = remember { SimpleDateFormat("a", Locale.US) }
    var torah by remember { mutableStateOf<TorahBits.Kind?>(null) }
    val today = LocalDate.now()
    torah?.let { k ->
        val d = if (k == TorahBits.Kind.VORT) vortDate(today) else if (rolled) today.plusDays(1) else today
        TorahBitDialog(k, d, rolled) { torah = null }
    }

    val shape = RoundedCornerShape(24.dp)
    BoxWithConstraints(
        modifier
            .clip(shape)
            .background(Brush.linearGradient(listOf(Palette.CardHi, Palette.Card)))
            .border(1.dp, Palette.Stroke.copy(alpha = 0.6f), shape)
    ) {
        // 1.0 = the classic bar. Grows only a little with the tile: a big tile gets more air
        // around the text, not huge text. Held back further on narrow tiles.
        val byHeight = maxHeight / 100.dp
        val byWidth = maxWidth / 820.dp
        val k = minOf(byHeight, byWidth).coerceIn(0.75f, 1.3f)
        fun f(v: Float): TextUnit = (v * k).sp
        fun d(v: Float): Dp = (v * k).dp

        // Read here: Row / Column scopes can't see BoxWithConstraints' maxHeight.
        val eventLines = if (maxHeight / k < 70.dp) 2 else 3
        // Zmanim take their natural width, but never more than this, so the Hebrew date keeps room.
        val zmanimMax = maxWidth * 0.45f
        val datePattern = if (maxWidth < d(520f)) "EEE, MMM d" else "EEEE, MMM d"
        val dateFmt = remember(datePattern) { SimpleDateFormat(datePattern, Locale.getDefault()) }

        @Composable
        fun Bar() {
            Box(Modifier.padding(horizontal = d(18f)).width(1.dp).fillMaxHeight(0.5f).background(Palette.Stroke))
        }

        Row(
            Modifier.fillMaxSize().padding(start = d(6f), end = d(20f)),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GearButton(setupIncomplete, onOpenSettings)

            // Time, with the date under it. Never shrinks.
            Column(Modifier.padding(start = 2.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        timeFmt.format(date), color = Palette.Text, fontSize = f(38f), lineHeight = f(40f),
                        fontWeight = FontWeight.Light, maxLines = 1, softWrap = false
                    )
                    if (!s.use24h) {
                        Text(
                            ampmFmt.format(date).lowercase(), color = Palette.TextDim, fontSize = f(15f),
                            maxLines = 1, softWrap = false, modifier = Modifier.padding(start = d(4f), bottom = d(7f))
                        )
                    }
                }
                Text(dateFmt.format(date), color = Palette.TextDim, fontSize = f(16f), lineHeight = f(19f), maxLines = 1, softWrap = false)
            }

            // Hebrew date: takes the most room of anything flexible, so it shows in full.
            if (s.showHebrewDate) {
                Bar()
                // The Hebrew date gets its own full line (never cut off); the fact / vort buttons
                // sit on the second line, after the holiday / parsha, which shortens first.
                Column(Modifier.weight(1f)) {
                    Text(
                        hebDate, color = Palette.Accent, fontSize = f(if (hasZmanim) 19f else 22f), lineHeight = f(if (hasZmanim) 22f else 26f),
                        fontWeight = FontWeight.Medium,
                        maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis
                    )
                    Row(Modifier.padding(top = d(4f)), verticalAlignment = Alignment.CenterVertically) {
                        if (s.clockShowParsha && extras.isNotEmpty()) {
                            Text(
                                Bidi.join(extras, "  \u00B7  ", rtl = s.hebrewDateHebrew),
                                color = Palette.TextDim, fontSize = f(15f), lineHeight = f(19f),
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false).padding(end = d(8f))
                            )
                        }
                        TileChip("\uD83D\uDCA1", f(12f), d(7f), d(2f), { torah = TorahBits.Kind.FACT }, Modifier)
                        if (isVortDay(today)) TileChip("\uD83D\uDCDC Vort", f(12f), d(7f), d(2f), { torah = TorahBits.Kind.VORT }, Modifier.padding(start = d(5f)))
                    }
                    if (hasZmanim && events.isNotEmpty()) {
                        val (day, ev) = events.first()
                        val more = if (events.size > 1) "  +${events.size - 1}" else ""
                        Text(
                            tileEventLine(day, ev, s.use24h) + more, color = Color(EventStore.RED),
                            fontSize = f(14f), lineHeight = f(17f),
                            fontWeight = if (day == LocalDate.now()) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = d(2f))
                        )
                    }
                }
            }

            // Your events in red: as many lines as the tile's height allows (up to 3). When zmanim
            // are in the bar too, the events go under the Hebrew date instead (see above).
            if (events.isNotEmpty() && !(hasZmanim && s.showHebrewDate)) {
                Bar()
                val lines = eventLines
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    val shown = events.take(lines)
                    shown.forEachIndexed { i, (day, ev) ->
                        val more = if (i == shown.lastIndex && events.size > lines) "  +${events.size - lines}" else ""
                        Text(
                            tileEventLine(day, ev, s.use24h) + more, color = Color(EventStore.RED),
                            fontSize = f(if (shown.size == 1) 17f else 14f), lineHeight = f(if (shown.size == 1) 21f else 18f),
                            fontWeight = if (day == LocalDate.now()) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (hasZmanim) {
                Bar()
                // Natural width (one line, side by side) instead of a squeezed share that made
                // them stack. The Hebrew date and events share what is left.
                ZmanimClockItems(s, Modifier.widthIn(max = zmanimMax).width(IntrinsicSize.Max))
            } else if (!s.showHebrewDate && events.isEmpty()) {
                Spacer(Modifier.weight(1f))
            }
            val w = weather
            if (s.weatherPlacement == Placement.OFF && w != null) {
                Text(
                    "${WeatherRepository.describe(w.code, w.isDay).first} ${w.temp.roundToInt()}\u00B0",
                    color = Palette.Text, fontSize = f(22f), maxLines = 1, softWrap = false, modifier = Modifier.padding(start = d(8f))
                )
            }
            if (updateReady) {
                Text(
                    "Update", color = Palette.OnAccent, fontSize = f(13f), fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
                    modifier = Modifier
                        .padding(start = d(10f))
                        .clip(RoundedCornerShape(50))
                        .background(Palette.Good)
                        .clickable { onOpenSettings() }
                        .padding(horizontal = d(12f), vertical = d(5f))
                )
            }
        }
    }
}

/**
 * True when at least one zman set to "Next to the time" has something to show right now.
 * Candle lighting / Shabbos ends count only on the days Settings → Zmanim lets them show; a
 * missing day of data still counts, so the warning about it is seen.
 */
private fun clockZmanimShowing(s: AppSettings, st: DailyZmanim.State, months: Map<String, List<HolidayItem>>): Boolean {
    val fields = s.zFields.filter { it.spot == ZSpot.CLOCK }
    if (fields.isEmpty()) return false
    val now = LocalDateTime.now()
    val day = DailyZmanim.current(st, now.toLocalDate())
    val weekly = upcomingTimes(months, now)
    val weeklyOn = weeklyVisible(weekly, now.toLocalDate())
    return fields.any { f ->
        val key = DailyZmanim.canonicalKey(f.key)
        if (key in DailyZmanim.WEEKLY_KEYS) weeklyOn && weekly[key] != null
        else day == null || day.entries.any { it.key == key }
    }
}

/** The fact / vort button, sized with the rest of the tile (the shared chip is a fixed 12 sp). */
@Composable
private fun TileChip(label: String, size: TextUnit, padH: Dp, padV: Dp, onClick: () -> Unit, modifier: Modifier) {
    val gold = Color(0xFFE0B45A)
    Text(
        label, color = gold, fontSize = size, lineHeight = size * 1.15f, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(gold.copy(alpha = 0.14f))
            .clickable { onClick() }
            .padding(horizontal = padH, vertical = padV)
    )
}

/** Today's holiday / Rosh Chodesh and this week's parsha (same as the clock bar). */
private fun tileExtras(all: Map<String, List<HolidayItem>>, hebrew: Boolean): List<String> {
    val today = LocalDate.now()
    val ym = YearMonth.from(today)
    val items = all[ym.toString()].orEmpty() + all[ym.plusMonths(1).toString()].orEmpty()
    val out = mutableListOf<String>()
    items.filter { it.date == today && (it.category == "holiday" || it.category == "roshchodesh") }.forEach {
        out += if (hebrew && it.hebrew.isNotBlank()) it.hebrew else it.title
    }
    items.firstOrNull { it.category == "parashat" && !it.date.isBefore(today) && it.date.isBefore(today.plusDays(7)) }?.let { p ->
        out += if (hebrew && p.hebrew.isNotBlank()) p.hebrew else "Parshas " + p.title.removePrefix("Parashat ")
    }
    return out.distinct()
}

/** "Tomorrow 7:30pm Title", always left to right (same as the clock bar). */
private fun tileEventLine(day: LocalDate, ev: CustomEvent, use24h: Boolean): String {
    val today = LocalDate.now()
    val d = when (day) {
        today -> ""
        today.plusDays(1) -> "Tomorrow "
        else -> day.format(DateTimeFormatter.ofPattern("EEE ", Locale.getDefault()))
    }
    val t = ev.start?.format(DateTimeFormatter.ofPattern(if (use24h) "HH:mm " else "h:mma ", Locale.US))?.lowercase() ?: ""
    return Bidi.LRM + d + t + Bidi.inLtr(ev.title)
}
