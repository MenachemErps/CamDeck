@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.camdeck.data.AppSettings
import app.camdeck.data.ClockPlacement
import app.camdeck.data.CustomEvent
import app.camdeck.data.ExtraPrefs
import app.camdeck.data.HebChange
import app.camdeck.data.LayoutMode
import app.camdeck.data.Placement
import app.camdeck.data.Prefs
import app.camdeck.data.WidgetSlot
import app.camdeck.data.ZSpot
import app.camdeck.info.CalEvent
import app.camdeck.info.CalendarRepository
import app.camdeck.info.DailyZmanim
import app.camdeck.info.EventStore
import app.camdeck.info.HebcalMonth
import app.camdeck.info.HebrewDate
import app.camdeck.info.HolidayItem
import app.camdeck.info.TorahBits
import app.camdeck.info.Weather
import app.camdeck.info.WeatherRepository
import app.camdeck.kiosk.CrashGuard
import app.camdeck.util.SunCalc
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

// ------------------------------------------------------------------ layout plumbing

sealed class PanelItem {
    data object Weather : PanelItem()
    data object Month : PanelItem()
    data object Agenda : PanelItem()
    data object Daily : PanelItem()       // daily zmanim card
    data object Music : PanelItem()
    data object Photos : PanelItem()      // Immich memories
    data class Widget(val slot: WidgetSlot) : PanelItem()
}

/** Key used for the per-card size settings. */
val PanelItem.sizeKey: String
    get() = when (this) {
        PanelItem.Weather -> "weather"
        PanelItem.Month -> "month"
        PanelItem.Agenda -> "agenda"
        PanelItem.Daily -> "zmanim"
        PanelItem.Music -> "music"
        PanelItem.Photos -> "photos"
        is PanelItem.Widget -> "w${slot.id}"
    }

/** Cards that have size settings, with their names for the Settings screen. */
val SIZED_CARDS = listOf(
    "weather" to "Weather",
    "month" to "Month calendar",
    "agenda" to "Upcoming events",
    "zmanim" to "Zmanim card",
    "music" to "Music player",
    "photos" to "Photos (Immich)",
)

fun defaultWidth(key: String): Int = when (key) {
    "weather" -> 16
    "month" -> 12
    "music" -> 12
    "photos" -> 16
    else -> 10
}

fun panelItems(s: AppSettings, where: Placement): List<PanelItem> {
    val out = mutableListOf<PanelItem>()
    if (s.weatherPlacement == where) out += PanelItem.Weather
    if (s.monthPlacement == where) out += PanelItem.Month
    if (s.agendaPlacement == where) out += PanelItem.Agenda
    if (s.zPlacement == where) out += PanelItem.Daily
    if (ExtraPrefs.current.musicPlacement == where) out += PanelItem.Music
    if (ExtraPrefs.current.immichPlacement == where) out += PanelItem.Photos
    // Safe mode after repeated crashes: Android widgets (the most likely outside cause) stay out.
    if (!CrashGuard.safeMode) s.widgets.filter { it.placement == where }.forEach { out += PanelItem.Widget(it) }
    // In the order chosen in Settings → Screen layout → Card order.
    return CardOrder.sort(out, s)
}

/**
 * Vertical, scrollable column of cards beside the camera. A card with a height set in
 * Settings → Screen layout → Card sizes gets exactly that height and lays itself out to fit it.
 */
@Composable
fun SidePanel(activity: MainActivity, settings: AppSettings, items: List<PanelItem>, modifier: Modifier) {
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { item ->
            val h = when (item) {
                is PanelItem.Widget -> 0
                // The photo card has no natural height, so it always gets one (Card sizes, or Settings → Photos).
                PanelItem.Photos -> settings.cardHeights["photos"] ?: ExtraPrefs.current.immichCardDp.coerceIn(140, 600)
                else -> settings.cardHeights[item.sizeKey] ?: 0
            }
            val mod = if (h > 0) Modifier.fillMaxWidth().height(h.dp) else Modifier.fillMaxWidth()
            PanelItemView(activity, settings, item, compact = h > 0, modifier = mod)
        }
    }
}

/** Horizontal row of compact cards above or below the camera. Widths are relative. */
@Composable
fun Strip(activity: MainActivity, settings: AppSettings, items: List<PanelItem>, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        items.forEach { item ->
            val w = (settings.cardWidths[item.sizeKey] ?: defaultWidth(item.sizeKey)).coerceIn(3, 50)
            PanelItemView(activity, settings, item, compact = true, modifier = Modifier.weight(w / 10f))
        }
    }
}

@Composable
fun PanelItemView(activity: MainActivity, settings: AppSettings, item: PanelItem, compact: Boolean, modifier: Modifier) {
    when (item) {
        PanelItem.Weather -> WeatherCard(settings, modifier)
        PanelItem.Month -> MonthCalendarCard(settings, compact, modifier)
        PanelItem.Agenda -> AgendaCard(compact, modifier)
        PanelItem.Daily -> ZmanimCard(settings, modifier)
        PanelItem.Music -> MusicCard(compact, modifier)
        PanelItem.Photos -> ImmichCard(modifier.fillMaxHeight())
        is PanelItem.Widget -> WidgetCard(activity, settings, item.slot, compact, modifier)
    }
}

@Composable
fun PanelCard(modifier: Modifier = Modifier, padding: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Palette.Card)
            .border(1.dp, Palette.Stroke, RoundedCornerShape(20.dp))
            .padding(padding),
        content = content
    )
}

/**
 * The current time, updated on the minute ([everySecond] = false) or every second.
 * Everything that reads it redraws when it changes, so only a clock that actually shows seconds
 * asks for every second. Before, the clock bar (with the zmanim inside it), the camera-only clock
 * and the weather card (all 48 hours of it) redrew every second although nothing on them changed
 * more than once a minute.
 */
@Composable
private fun rememberNow(everySecond: Boolean = false): Long {
    val now by produceState(System.currentTimeMillis(), everySecond) {
        val step = if (everySecond) 1_000L else 60_000L
        while (true) {
            value = System.currentTimeMillis()
            delay(step - (value % step) + 5)
        }
    }
    return now
}

private fun timePattern(s: AppSettings) = when {
    s.use24h && s.showSeconds -> "HH:mm:ss"
    s.use24h -> "HH:mm"
    s.showSeconds -> "h:mm:ss"
    else -> "h:mm"
}

/**
 * True once the Hebrew date has moved to tomorrow, per Settings → Clock & Hebrew date:
 * at shkiah or tzeis, or at midnight. Where the time comes from, best first:
 *  1. today's zmanim (Chabad.org / Hebcal, or today's preloaded copy);
 *  2. calculated on the tablet from the weather location ([SunCalc]);
 *  3. the weather sunset (only if no location is set).
 */
internal fun hebRolled(s: AppSettings, day: DailyZmanim.Day? = DailyZmanim.state.value.day): Boolean {
    val now = LocalDateTime.now()
    if (s.hebChange == HebChange.MIDNIGHT) return false
    val tzeis = s.hebChange == HebChange.TZEIS
    val key = if (tzeis) "tzeis" else "shkiah"
    day?.entries?.firstOrNull { it.key == key }?.time?.let { t ->
        if (t.toLocalDate() == now.toLocalDate()) return now.isAfter(t)
    }
    val lat = s.weatherLat
    val lon = s.weatherLon
    if (lat != null && lon != null) {
        val today = now.toLocalDate()
        val t = if (tzeis) SunCalc.tzeis(today, lat, lon) else SunCalc.sunset(today, lat, lon)
        if (t != null) return now.isAfter(t)
    }
    val sunset = WeatherRepository.state.value?.sunset ?: return false
    if (sunset.toLocalDate() != now.toLocalDate()) return false
    val t = if (s.hebChange == HebChange.TZEIS) sunset.plusMinutes(45) else sunset
    return now.isAfter(t)
}

// ------------------------------------------------------------------ clock

/** Today's holiday / Rosh Chodesh and this week's parsha, e.g. ["Chanukah", "Parshas Vayeshev"]. */
private fun todayExtras(all: Map<String, List<HolidayItem>>, hebrew: Boolean): List<String> {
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

@Composable
private fun VBar(height: Dp = 52.dp) {
    Box(Modifier.padding(horizontal = 12.dp).width(1.dp).height(height).background(Palette.Stroke))
}

/**
 * "Tomorrow 7:30pm Title". Always laid out left to right with the title as its own piece, so a
 * Hebrew title can't pull the time to the other side or turn "+2" into "2+".
 */
private fun eventLine(day: LocalDate, ev: CustomEvent, use24h: Boolean): String {
    val today = LocalDate.now()
    val d = when (day) {
        today -> ""
        today.plusDays(1) -> "Tomorrow "
        else -> day.format(DateTimeFormatter.ofPattern("EEE ", Locale.getDefault()))
    }
    val t = ev.start?.format(DateTimeFormatter.ofPattern(if (use24h) "HH:mm " else "h:mma ", Locale.US))?.lowercase() ?: ""
    return Bidi.LRM + d + t + Bidi.inLtr(ev.title)
}

/**
 * Clock bar above or below the camera, two lines tall, left to right:
 *
 *   ⚙ | 11:42 am            | כ״ח כסלו תשפ״ז                 | your events in red | zmanim | weather | Update
 *       Tuesday, Dec 8       | \uD83D\uDCA1 \uD83D\uDCDC · חנוכה · פרשת וישב      | (up to 3)          |
 *
 * The settings gear is on the left so nothing can push it off the screen.
 * Width: when events or zmanim are also in the bar, the Hebrew-date column is capped at about a
 * third of the bar and shortens with …; when it is alone it uses all the free width, so the
 * parsha and holiday are shown in full instead of being cut off next to empty space.
 * Redraws once a minute, or every second only when seconds are shown.
 */
@Composable
fun ClockBar(s: AppSettings, updateReady: Boolean, setupIncomplete: Boolean, onOpenSettings: () -> Unit) {
    val now = rememberNow(s.showSeconds)
    val date = Date(now)
    val weather by WeatherRepository.state.collectAsState()
    val months by HebcalMonth.data.collectAsState()
    val zst by DailyZmanim.state.collectAsState()
    val minute = now / 60_000
    val rolled = remember(minute, zst, s.hebChange) { hebRolled(s, DailyZmanim.current(zst)) }
    val hebDate = remember(minute, rolled, s.hebrewDateHebrew, s.hebNightLabel) {
        HebrewDate.clockText(now, rolled, s.hebrewDateHebrew, s.hebNightLabel)
    }
    val extras = remember(months, minute / 10, s.hebrewDateHebrew) { todayExtras(months, s.hebrewDateHebrew) }
    val events = remember(minute, s.customEvents, s.eventsInClock) { EventStore.clockItems(s) }
    val timeFmt = remember(s.use24h, s.showSeconds) { SimpleDateFormat(timePattern(s), Locale.getDefault()) }
    val ampmFmt = remember { SimpleDateFormat("a", Locale.US) }
    // Fact button: about the Hebrew date shown (tomorrow's once it has rolled over at shkiah /
    // tzeis). Vort button: Fridays (every day in test mode), for the coming Shabbos's parsha.
    var torah by remember { mutableStateOf<TorahBits.Kind?>(null) }
    val today = LocalDate.now()
    torah?.let { k ->
        val d = if (k == TorahBits.Kind.VORT) vortDate(today) else if (rolled) today.plusDays(1) else today
        TorahBitDialog(k, d, rolled) { torah = null }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val hasZmanim = s.zFields.any { it.spot == ZSpot.CLOCK }
        val crowded = events.isNotEmpty() || hasZmanim
        val hebMax = maxWidth * 0.36f
        val eventsMax = maxWidth * (if (hasZmanim) 0.26f else 0.40f)
        val datePattern = if (maxWidth < 520.dp) "EEE, MMM d" else "EEEE, MMM d"
        val dateFmt = remember(datePattern) { SimpleDateFormat(datePattern, Locale.getDefault()) }
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Palette.Card)
                .padding(start = 2.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GearButton(setupIncomplete, onOpenSettings)

            // Time, with the date under it.
            Column(Modifier.padding(start = 2.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        timeFmt.format(date),
                        color = Palette.Text, fontSize = 40.sp, lineHeight = 42.sp, fontWeight = FontWeight.Light,
                        maxLines = 1, softWrap = false
                    )
                    if (!s.use24h) {
                        Text(
                            ampmFmt.format(date).lowercase(),
                            color = Palette.TextDim, fontSize = 14.sp, maxLines = 1, softWrap = false,
                            modifier = Modifier.padding(start = 4.dp, bottom = 6.dp)
                        )
                    }
                }
                Text(
                    dateFmt.format(date),
                    color = Palette.TextDim, fontSize = 15.sp, lineHeight = 18.sp, maxLines = 1, softWrap = false
                )
            }

            // Hebrew date, with the fact / vort buttons and the holiday / parsha under it.
            if (s.showHebrewDate) {
                VBar()
                // Line 1: the Hebrew date with the fact / vort buttons right after it.
                // Line 2: holiday and parsha, with the whole column width to themselves.
                // Before, the buttons shared line 2 with the holiday text, and a right-to-left
                // holiday name ran into the Vort button and was cut off.
                Column(if (crowded) Modifier.widthIn(max = hebMax) else Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            hebDate, color = Palette.Accent, fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)
                        )
                        TorahChip("\uD83D\uDCA1", { torah = TorahBits.Kind.FACT }, Modifier.padding(start = 8.dp))
                        if (isVortDay(today)) TorahChip("\uD83D\uDCDC Vort", { torah = TorahBits.Kind.VORT }, Modifier.padding(start = 4.dp))
                    }
                    if (s.clockShowParsha && extras.isNotEmpty()) {
                        Text(
                            Bidi.join(extras, "  \u00B7  ", rtl = s.hebrewDateHebrew),
                            color = Palette.TextDim, fontSize = 14.sp, lineHeight = 18.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 3.dp)
                        )
                    }
                }
            }

            // Your events in red: up to three lines, the rest counted.
            if (events.isNotEmpty()) {
                VBar()
                Column(
                    if (hasZmanim) Modifier.widthIn(max = eventsMax) else Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp)
                ) {
                    val shown = events.take(3)
                    shown.forEachIndexed { i, (day, ev) ->
                        val more = if (i == shown.lastIndex && events.size > 3) "  +${events.size - 3}" else ""
                        Text(
                            eventLine(day, ev, s.use24h) + more, color = Color(EventStore.RED), fontSize = 14.sp, lineHeight = 18.sp,
                            fontWeight = if (day == LocalDate.now()) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (hasZmanim) {
                VBar()
                ZmanimClockItems(s, Modifier.weight(1f))
            } else if (!s.showHebrewDate && events.isEmpty()) {
                Spacer(Modifier.weight(1f))
            }
            val w = weather
            if (s.weatherPlacement == Placement.OFF && w != null) {
                Text(
                    "${WeatherRepository.describe(w.code, w.isDay).first} ${w.temp.roundToInt()}\u00B0",
                    color = Palette.Text, fontSize = 20.sp, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 8.dp)
                )
            }
            if (updateReady) {
                Text(
                    "Update",
                    color = Palette.OnAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Palette.Good)
                        .clickable { onOpenSettings() }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
    }
}

/**
 * Clock pill floating over the video in camera-only layout: time, Hebrew date (rolling over at
 * shkiah / tzeis like the clock bar), the next of your events in red, and the temperature.
 * No seconds, so it redraws once a minute.
 */
@Composable
fun MiniClockOverlay(s: AppSettings, modifier: Modifier) {
    val now = rememberNow()
    val weather by WeatherRepository.state.collectAsState()
    val zst by DailyZmanim.state.collectAsState()
    val minute = now / 60_000
    val rolled = remember(minute, zst, s.hebChange) { hebRolled(s, DailyZmanim.current(zst)) }
    val hebDate = remember(minute, rolled, s.hebrewDateHebrew, s.hebNightLabel) {
        HebrewDate.clockText(now, rolled, s.hebrewDateHebrew, s.hebNightLabel)
    }
    val events = remember(minute, s.customEvents, s.eventsInClock) { EventStore.clockItems(s) }
    Row(
        modifier
            .background(Color(0x99000000), RoundedCornerShape(50))
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            SimpleDateFormat(if (s.use24h) "HH:mm" else "h:mm a", Locale.getDefault()).format(Date(now)),
            color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium
        )
        if (s.showHebrewDate) {
            Text(hebDate, color = Color(0xFFBFE3FF), fontSize = 17.sp, maxLines = 1)
        }
        events.firstOrNull()?.let { (day, ev) ->
            Text(
                eventLine(day, ev, s.use24h), color = Color(EventStore.RED), fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 260.dp)
            )
        }
        val w = weather
        if (s.weatherPlacement != Placement.OFF && w != null) {
            Text("${WeatherRepository.describe(w.code, w.isDay).first} ${w.temp.roundToInt()}\u00B0", color = Color.White, fontSize = 20.sp)
        }
    }
}

// ------------------------------------------------------------------ weather (compact, dense)

internal fun weatherGradient(code: Int, isDay: Boolean): Brush {
    val colors = when {
        !isDay -> listOf(Color(0xFF16243F), Color(0xFF2C4170))
        code in 95..99 -> listOf(Color(0xFF353A52), Color(0xFF575C78))
        code in setOf(71, 73, 75, 77, 85, 86) -> listOf(Color(0xFF6F88A6), Color(0xFFA6BAD0))
        code in 51..67 || code in 80..82 -> listOf(Color(0xFF41566F), Color(0xFF687F98))
        code == 3 || code == 45 || code == 48 -> listOf(Color(0xFF56677A), Color(0xFF8595A8))
        else -> listOf(Color(0xFF2F78D0), Color(0xFF6FAEEA))
    }
    return Brush.verticalGradient(colors)
}

internal val OnSky = Color.White
internal val OnSkyDim = Color(0xD9FFFFFF)
internal val RainBlue = Color(0xFFBFE3FF)

/**
 * Weather card that packs as much as fits:
 *  - always: icon, temperature, condition, high/low, feels-like, rain chance (next 12 h), sunset
 *  - from ~110 dp tall: the hours (swipe sideways for 48 h)
 *  - from ~190 dp tall: the days (swipe sideways for 10 days)
 * With a fixed height (a home-screen tile) the three parts are spread evenly over the card, so
 * extra height never shows up as one empty band in the middle or at the bottom.
 * Tap it for the full forecast. Redraws once a minute (for the "updated … ago" note) and when
 * new weather arrives.
 */
@Composable
fun WeatherCard(s: AppSettings, modifier: Modifier) {
    val weather by WeatherRepository.state.collectAsState()
    val error by WeatherRepository.error.collectAsState()
    val now = rememberNow()
    var detail by remember { mutableStateOf(false) }
    val w = weather
    if (w == null) {
        PanelCard(modifier, padding = 12.dp) {
            Text("Weather", color = Palette.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(
                when {
                    s.weatherLat == null -> "Pick your town in Settings \u2192 Weather."
                    error != null -> "Weather unavailable right now."
                    else -> "Loading weather\u2026"
                },
                color = Palette.TextDim, fontSize = 13.sp
            )
        }
        return
    }
    val shape = RoundedCornerShape(20.dp)
    BoxWithConstraints(
        modifier
            .clip(shape)
            .background(weatherGradient(w.code, w.isDay), shape)
            .clickable { detail = true }
    ) {
        val bounded = constraints.hasBoundedHeight
        val showHours = !bounded || maxHeight >= 110.dp
        val showDays = !bounded || maxHeight >= 190.dp
        val spread = bounded && showHours
        val ageMin = ((now - w.fetchedAt) / 60_000).toInt()
        Column(
            Modifier
                .fillMaxWidth()
                .then(if (spread) Modifier.fillMaxHeight() else Modifier)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = if (spread) Arrangement.SpaceBetween else Arrangement.spacedBy(6.dp)
        ) {
            Column {
                WeatherHeader(s, w)
                if (!showDays && ageMin > 60) {
                    Text("\u26A0 Updated ${ageText(ageMin)} ago", color = Palette.Warn, fontSize = 10.sp, maxLines = 1)
                }
            }
            if (showHours) HourlyRow(s, w)
            if (showDays) {
                Column {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x33FFFFFF)))
                    Spacer(Modifier.height(4.dp))
                    DailyRow(w)
                    if (ageMin > 60) {
                        Text("\u26A0 Updated ${ageText(ageMin)} ago", color = Palette.Warn, fontSize = 10.sp)
                    }
                }
            }
        }
    }
    if (detail) WeatherDetailDialog(s, w) { detail = false }
}

/** "75 min" / "3 h" / "2 days". */
private fun ageText(min: Int): String = when {
    min < 120 -> "$min min"
    min < 48 * 60 -> "${min / 60} h"
    else -> "${min / 1440} days"
}

internal fun hm(t: LocalDateTime, use24h: Boolean): String =
    t.format(DateTimeFormatter.ofPattern(if (use24h) "HH:mm" else "h:mm a", Locale.US)).lowercase()

/**
 * Icon, temperature, condition and high/low on the left; feels-like, rain and sunset in a column
 * on the right. Before, "Feels" shared the high/low line and was cut off on narrower cards.
 */
@Composable
private fun WeatherHeader(s: AppSettings, w: Weather) {
    val (icon, desc) = WeatherRepository.describe(w.code, w.isDay)
    val today = w.days.firstOrNull()
    val rainPct = WeatherRepository.rainChanceAhead(w)
    val rainAmt = WeatherRepository.rainAmountAhead(w)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(icon, fontSize = 30.sp)
        Spacer(Modifier.width(6.dp))
        Text("${w.temp.roundToInt()}\u00B0", color = OnSky, fontSize = 36.sp, fontWeight = FontWeight.Light, lineHeight = 38.sp, maxLines = 1, softWrap = false)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(desc, color = OnSky, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (today != null) {
                Text("H ${today.max.roundToInt()}\u00B0  L ${today.min.roundToInt()}\u00B0", color = OnSkyDim, fontSize = 12.sp, maxLines = 1, softWrap = false)
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text("Feels ${w.feelsLike.roundToInt()}\u00B0", color = OnSkyDim, fontSize = 12.sp, maxLines = 1, softWrap = false)
            if (WeatherRepository.rainWorthShowing(rainPct, rainAmt, w.fahrenheit)) {
                Text("Rain $rainPct%", color = RainBlue, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
            }
            w.sunset?.let { ss ->
                if (ss.toLocalDate() == LocalDate.now()) {
                    Text("Sunset ${hm(ss, s.use24h)}", color = OnSkyDim, fontSize = 12.sp, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun HourlyRow(s: AppSettings, w: Weather) {
    val nowHour = LocalDateTime.now().withMinute(0).withSecond(0).withNano(0)
    val hours = w.hours.filter { !it.time.isBefore(nowHour) }.take(48)
    if (hours.isEmpty()) return
    // The rain line under each hour is only kept when some hour actually has rain coming;
    // otherwise it was an empty row of space under every hour.
    val anyRain = hours.any { it.precipPct >= 30 }
    val fmt = DateTimeFormatter.ofPattern(if (s.use24h) "HH" else "ha", Locale.US)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        hours.forEachIndexed { i, h ->
            val newDay = i > 0 && h.time.hour == 0
            Column(Modifier.width(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    when {
                        i == 0 -> "Now"
                        newDay -> h.time.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())
                        else -> h.time.format(fmt).lowercase()
                    },
                    color = if (newDay) OnSky else OnSkyDim, fontSize = 10.sp,
                    fontWeight = if (newDay) FontWeight.Bold else FontWeight.Normal
                )
                Text(WeatherRepository.describe(h.code, h.isDay).first, fontSize = 15.sp)
                Text("${h.temp.roundToInt()}\u00B0", color = OnSky, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                if (anyRain) Text(if (h.precipPct >= 30) "${h.precipPct}%" else " ", color = RainBlue, fontSize = 9.sp)
            }
        }
    }
}

@Composable
private fun DailyRow(w: Weather) {
    val days = w.days
    if (days.isEmpty()) return
    val anyRain = days.any { WeatherRepository.rainWorthShowing(it.precipPct, it.precipAmount, w.fahrenheit) }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        days.forEachIndexed { i, d ->
            Column(Modifier.width(48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    if (i == 0) "Today" else d.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()),
                    color = OnSkyDim, fontSize = 10.sp
                )
                Text(WeatherRepository.describe(d.code).first, fontSize = 15.sp)
                Row {
                    Text("${d.max.roundToInt()}\u00B0", color = OnSky, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Text(" ${d.min.roundToInt()}\u00B0", color = OnSkyDim, fontSize = 11.sp)
                }
                if (anyRain) {
                    Text(
                        if (WeatherRepository.rainWorthShowing(d.precipPct, d.precipAmount, w.fahrenheit)) "${d.precipPct}%" else " ",
                        color = RainBlue, fontSize = 9.sp
                    )
                }
            }
        }
    }
}

// ------------------------------------------------------------------ month calendar with Hebrew dates

internal data class MonthCell(val date: LocalDate, val hDay: Int, val hMonth: String, val hMonthHe: String)

internal fun buildCells(ym: YearMonth): List<MonthCell?> {
    val out = ArrayList<MonthCell?>()
    repeat(ym.atDay(1).dayOfWeek.value % 7) { out.add(null) }   // weeks start on Sunday
    for (d in 1..ym.lengthOfMonth()) {
        val date = ym.atDay(d)
        val p = HebrewDate.partsOf(date)
        out.add(MonthCell(date, p.day, p.monthName, p.monthHe))
    }
    while (out.size % 7 != 0) out.add(null)
    return out
}

@Composable
fun MonthCalendarCard(s: AppSettings, compact: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val today by produceState(LocalDate.now()) {
        while (true) {
            delay(60_000)
            value = LocalDate.now()
        }
    }
    var shown by remember { mutableStateOf(YearMonth.now()) }
    val thisMonth = YearMonth.from(today)
    LaunchedEffect(shown, thisMonth) {
        if (shown != thisMonth) {
            delay(60_000)
            shown = thisMonth
        }
    }
    LaunchedEffect(shown, s.weatherLat, s.weatherLon, s.candleMinutes, today) { HebcalMonth.load(shown, s) }
    val all by HebcalMonth.data.collectAsState()
    val items = all[shown.toString()] ?: emptyList()
    val byDate = remember(items) { items.groupBy { it.date } }
    var eventDays by remember { mutableStateOf<Set<LocalDate>>(emptySet()) }
    LaunchedEffect(shown, s.calendarIds, today, s.customEvents) { eventDays = CalendarRepository.eventDays(context, shown, s.calendarIds) }
    val customDays = remember(shown, s.customEvents) { CalendarRepository.customDays(shown, s) }
    val cells = remember(shown) { buildCells(shown) }
    val hebrewHeader = remember(shown, s.hebrewDateHebrew) {
        if (s.hebrewDateHebrew) HebrewDate.monthRangeHebrew(shown) else HebrewDate.monthRange(shown)
    }
    var detail by remember { mutableStateOf(false) }
    val dateInClock = s.clockPlacement != ClockPlacement.OFF && s.layout == LayoutMode.SIDE_PANEL
    val slim = s.monthCompactHeader && dateInClock && shown == thisMonth

    var scanning by remember { mutableStateOf(false) }
    if (detail) CalendarDetailDialog(s) { detail = false }
    if (scanning) InviteScanDialog(today, startWithCamera = true) { scanning = false }
    var drag by remember { mutableStateOf(0f) }
    val swipe = Modifier.pointerInput(Unit) {
        detectHorizontalDragGestures(
            onDragStart = { drag = 0f },
            onDragEnd = {
                if (drag < -80f) shown = shown.plusMonths(1)
                if (drag > 80f) shown = shown.minusMonths(1)
                drag = 0f
            },
            onDragCancel = { drag = 0f },
        ) { change, amount -> change.consume(); drag += amount }
    }
    @Composable
    fun ScanButton() {
        Column(
            Modifier.padding(start = 6.dp, top = 6.dp).clip(RoundedCornerShape(14.dp)).background(Palette.CardHi)
                .clickable { scanning = true }.padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            InviteScanIcon(36.dp)
            Text("Scan", color = Palette.TextDim, fontSize = 11.sp)
        }
    }
    @Composable
    fun Bottom() {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) { if (s.monthShowList) HolidayList(items, today, s) }
            if (s.calScanIcon) ScanButton()
        }
    }
    PanelCard(modifier.clip(RoundedCornerShape(20.dp)).clickable { detail = true }.then(swipe), padding = if (compact) 8.dp else 12.dp) {
        if (!slim) Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    shown.month.getDisplayName(TextStyle.FULL, Locale.getDefault()) + " " + shown.year,
                    color = Palette.Text, fontSize = if (compact) 15.sp else 17.sp, fontWeight = FontWeight.SemiBold
                )
                Text(hebrewHeader, color = Palette.Accent, fontSize = 12.sp, maxLines = 1)
            }
            NavText("\u2039") { shown = shown.minusMonths(1) }
            if (shown != thisMonth) NavText("Today") { shown = thisMonth }
            NavText("\u203A") { shown = shown.plusMonths(1) }
        }
        if (!slim) Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val order = listOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY,
                DayOfWeek.THURSDAY, DayOfWeek.FRIDAY, DayOfWeek.SATURDAY)
            order.forEach { dow ->
                Text(
                    dow.getDisplayName(TextStyle.SHORT, Locale.getDefault()).uppercase(Locale.getDefault()),
                    color = if (dow == DayOfWeek.SATURDAY) Palette.Accent else Palette.TextDim,
                    fontSize = 10.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.6.sp,
                    textAlign = TextAlign.Center, modifier = Modifier.weight(1f).padding(bottom = 2.dp)
                )
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().then(if (compact) Modifier.weight(1f) else Modifier)) {
            val boxH = maxHeight
            val bounded = constraints.hasBoundedHeight
            AnimatedContent(
                targetState = shown,
                transitionSpec = {
                    val dir = if (targetState > initialState) 1 else -1
                    (slideInHorizontally(tween(260)) { w -> dir * w / 3 } + fadeIn(tween(260))) togetherWith
                        (slideOutHorizontally(tween(200)) { w -> -dir * w / 3 } + fadeOut(tween(200)))
                },
                label = "month"
            ) { ym ->
            val monthCells = remember(ym) { buildCells(ym) }
            val weeks = monthCells.size / 7
            val rowH = if (compact && bounded) maxOf(44.dp, boxH / weeks) else 50.dp
            Column(Modifier.fillMaxWidth().then(if (compact) Modifier.fillMaxHeight().verticalScroll(rememberScrollState()) else Modifier)) {
                monthCells.chunked(7).forEach { week ->
                    Row(Modifier.fillMaxWidth().height(rowH)) {
                        week.forEachIndexed { col, cell ->
                            DayCell(
                                cell = cell,
                                shabbos = col == 6,
                                today = today,
                                holidays = if (cell != null) byDate[cell.date] else null,
                                hasEvent = cell != null && cell.date in eventDays,
                                hasCustom = cell != null && cell.date in customDays,
                                hebrewLetters = s.hebrewLetters,
                                modifier = Modifier.weight(1f).fillMaxHeight()
                            )
                        }
                    }
                }
                if (compact) Bottom()
            }
            }
        }
        if (!compact) Bottom()
    }
}

/** Month arrows and "Today": big touch targets, not squeezed into the corner. */
@Composable
internal fun NavText(label: String, onClick: () -> Unit) {
    val arrow = label.length == 1
    Box(
        Modifier
            .padding(horizontal = 3.dp)
            .then(if (arrow) Modifier.size(44.dp) else Modifier.height(36.dp))
            .clip(if (arrow) CircleShape else RoundedCornerShape(50))
            .background(Palette.CardHi)
            .clickable { onClick() }
            .padding(horizontal = if (arrow) 0.dp else 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label, color = Palette.Text, fontSize = if (arrow) 26.sp else 13.sp, lineHeight = if (arrow) 26.sp else 15.sp,
            fontWeight = if (arrow) FontWeight.Normal else FontWeight.SemiBold
        )
    }
}

/**
 * One day: the day number over the Hebrew day, with small dots for holidays and events.
 * Shabbos and holiday days get a thin outline (gold for holidays) instead of a filled grey box,
 * so a week of Chanukah or a row of Shabbosim doesn't turn the month into heavy blocks.
 */
@Composable
private fun DayCell(
    cell: MonthCell?,
    shabbos: Boolean,
    today: LocalDate,
    holidays: List<HolidayItem>?,
    hasEvent: Boolean,
    hasCustom: Boolean,
    hebrewLetters: Boolean,
    modifier: Modifier,
) {
    Box(modifier.padding(1.5.dp)) {
        if (cell != null) {
            val isToday = cell.date == today
            val past = cell.date.isBefore(today)
            val major = holidays?.any { it.major } == true
            val holiday = holidays?.any { it.category == "holiday" } == true
            val roshChodesh = holidays?.any { it.category == "roshchodesh" } == true
            val shape = RoundedCornerShape(10.dp)
            val bg = if (major) Palette.Accent2.copy(alpha = 0.06f) else Color.Transparent
            val outline = when {
                major -> Palette.Accent2.copy(alpha = if (past) 0.3f else 0.6f)
                shabbos -> Palette.Stroke.copy(alpha = if (past) 0.5f else 0.9f)
                else -> Color.Transparent
            }
            val heb = when {
                cell.hDay == 1 && hebrewLetters -> cell.hMonthHe
                cell.hDay == 1 -> cell.hMonth.take(5)
                hebrewLetters -> HebrewDate.gematria(cell.hDay)
                else -> "${cell.hDay}"
            }
            Column(
                Modifier
                    .fillMaxSize()
                    .clip(shape)
                    .background(bg)
                    .then(if (outline != Color.Transparent) Modifier.border(1.dp, outline, shape) else Modifier)
                    .padding(top = 3.dp, bottom = 3.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    Modifier.size(22.dp).clip(CircleShape).background(if (isToday) Palette.Accent else Color.Transparent),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "${cell.date.dayOfMonth}",
                        color = when {
                            isToday -> Palette.OnAccent
                            holiday -> Palette.Accent2
                            past -> Palette.TextDim
                            else -> Palette.Text
                        },
                        fontSize = 12.sp, lineHeight = 13.sp,
                        fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1, softWrap = false
                    )
                }
                Text(
                    heb,
                    color = if (cell.hDay == 1) Palette.Accent2 else Palette.TextDim.copy(alpha = if (past) 0.6f else 1f),
                    fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip,
                    modifier = Modifier.padding(top = 1.dp)
                )
                Spacer(Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    if (holiday) Dot(Palette.Accent2)
                    if (roshChodesh) Dot(Palette.Accent)
                    if (hasEvent) Dot(Palette.Good)
                    if (hasCustom) Dot(Color(EventStore.RED))
                }
            }
        }
    }
}

@Composable
internal fun Dot(color: Color) {
    Box(Modifier.size(5.dp).background(color, CircleShape))
}

/** This month's upcoming holidays, Rosh Chodesh, next candle lighting, havdalah and parsha. */
@Composable
private fun HolidayList(items: List<HolidayItem>, today: LocalDate, s: AppSettings) {
    val parshaInClock = s.clockShowParsha && s.showHebrewDate && s.clockPlacement != ClockPlacement.OFF
    val groups = mutableListOf<HolGroup>()
    val seen = mutableSetOf<String>()
    for (h in items.sortedBy { it.date }) {
        if (h.date.isBefore(today)) continue
        val take = when (h.category) {
            "candles", "havdalah" -> s.monthListCandles && seen.add(h.category)
            "parashat" -> !parshaInClock && seen.add(h.category)
            "holiday", "roshchodesh" -> true
            else -> false
        }
        if (!take) continue
        val full = if (s.hebrewDateHebrew && h.hebrew.isNotBlank()) h.hebrew else h.title
        // "Chanukah: 5 Candles" / "חנוכה: ה׳ נרות" and "Rosh Chodesh Teves" on two days join up.
        val base = if (h.category == "holiday" || h.category == "roshchodesh") full.substringBefore(":").trim().ifBlank { full } else full
        val g = groups.lastOrNull { it.category == h.category && it.base == base && !h.date.isAfter(it.end.plusDays(1)) }
        if (g != null) {
            if (h.date.isAfter(g.end)) g.end = h.date
            g.major = g.major || h.major
            g.days++
        } else {
            if (groups.size >= 7) break
            groups += HolGroup(h.date, h.date, base, full, h.category, h.major)
        }
    }
    if (groups.isEmpty()) return
    Spacer(Modifier.height(6.dp))
    val loc = Locale.getDefault()
    val day = DateTimeFormatter.ofPattern("EEE d", loc)
    val anyRange = groups.any { it.end != it.start }
    groups.forEach { g ->
        val dateText = when {
            g.end == g.start -> g.start.format(day)
            g.end.month == g.start.month -> g.start.format(day) + "\u2013" + g.end.dayOfMonth
            else -> g.start.format(day) + "\u2013" + g.end.format(DateTimeFormatter.ofPattern("MMM d", loc))
        }
        val now = !g.start.isAfter(today) && !g.end.isBefore(today)
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                dateText, color = if (now) Palette.Accent else Palette.TextDim, fontSize = 12.sp,
                fontWeight = if (now) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1, softWrap = false, modifier = Modifier.width(if (anyRange) 78.dp else 52.dp)
            )
            Text(
                Bidi.ltrLine(if (g.days > 1) g.base else g.full),
                color = if (g.major) Palette.Accent2 else Palette.Text, fontSize = 13.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
            )
        }
    }
}

/** One line of the holiday list: a holiday and the days it covers. */
private class HolGroup(
    val start: LocalDate,
    var end: LocalDate,
    val base: String,
    val full: String,
    val category: String,
    var major: Boolean,
    var days: Int = 1,
)

// ------------------------------------------------------------------ agenda

@Composable
fun AgendaCard(compact: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val events by CalendarRepository.events.collectAsState()
    var open by remember { mutableStateOf<CalEvent?>(null) }
    var editing by remember { mutableStateOf<CustomEvent?>(null) }
    open?.let { ev ->
        EventDetailDialog(ev, ev.startDay(), Prefs.current, onEdit = { c -> open = null; editing = c }) { open = null }
    }
    editing?.let { c -> EventEditorDialog(c, c.date, { editing = null }) }
    PanelCard(modifier, padding = 12.dp) {
        Text("Coming up", color = Palette.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        if (events.isEmpty()) {
            Text(
                if (CalendarRepository.hasPermission(context)) "Nothing scheduled." else "Nothing added. Tablet calendar: allow access in Settings \u2192 Calendar & events.",
                color = Palette.TextDim, fontSize = 13.sp
            )
            return@PanelCard
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            var lastHeader = ""
            events.take(if (compact) 6 else 10).forEach { ev ->
                val header = dayHeader(ev)
                if (header != lastHeader) {
                    Text(header, color = Palette.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                    lastHeader = header
                }
                EventRow(ev) { open = ev }
            }
        }
    }
}

private fun dayHeader(ev: CalEvent): String {
    val fmt = SimpleDateFormat("yyyyMMdd", Locale.US)
    if (ev.allDay) fmt.timeZone = TimeZone.getTimeZone("UTC")
    val day = fmt.format(Date(ev.begin))
    val local = SimpleDateFormat("yyyyMMdd", Locale.US)
    val today = local.format(Date())
    val tomorrow = local.format(Date(System.currentTimeMillis() + 86_400_000L))
    return when {
        day < today && !ev.allDay -> "Now"
        day <= today -> "Today"
        day == tomorrow -> "Tomorrow"
        else -> {
            val pretty = SimpleDateFormat("EEEE, MMM d", Locale.getDefault())
            if (ev.allDay) pretty.timeZone = TimeZone.getTimeZone("UTC")
            pretty.format(Date(ev.begin))
        }
    }
}

@Composable
private fun EventRow(ev: CalEvent, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onClick() }.padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .width(4.dp)
                .height(28.dp)
                .background(Color(ev.color or 0xFF000000.toInt()), RoundedCornerShape(2.dp))
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                Bidi.ltrLine(ev.title), color = if (ev.customId.isNotEmpty()) Color(EventStore.RED) else Palette.Text,
                fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(
                if (ev.allDay) "All day" else SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(ev.begin)),
                color = Palette.TextDim, fontSize = 12.sp
            )
        }
    }
}

// ------------------------------------------------------------------ Android widgets (locked by default)

/** Wraps a widget; while locked, taps never reach it, so it can't open other apps. */
class TouchBlockFrame(context: Context) : FrameLayout(context) {
    var blockTouches: Boolean = true

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = blockTouches || super.onInterceptTouchEvent(ev)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean = if (blockTouches) false else super.onTouchEvent(event)
}

@Composable
private fun WidgetCard(activity: MainActivity, s: AppSettings, slot: WidgetSlot, compact: Boolean, modifier: Modifier) {
    val viewModifier = if (compact) Modifier.fillMaxSize() else Modifier.fillMaxWidth().height(slot.heightDp.dp)
    PanelCard(modifier, padding = 4.dp) {
        AndroidView(
            factory = { ctx ->
                TouchBlockFrame(ctx).apply {
                    val child = activity.widgetHost.createView(ctx, slot.id)
                        ?: TextView(ctx).apply {
                            text = "Widget unavailable \u2014 remove it in Settings"
                            setTextColor(android.graphics.Color.LTGRAY)
                        }
                    addView(child, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                }
            },
            update = { frame -> frame.blockTouches = !s.widgetsInteractive },
            modifier = viewModifier
        )
    }
}
