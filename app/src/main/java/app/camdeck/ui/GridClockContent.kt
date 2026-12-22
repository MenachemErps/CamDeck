package app.camdeck.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.camdeck.data.AppSettings
import app.camdeck.data.CustomEvent
import app.camdeck.data.ZSpot
import app.camdeck.info.DailyZmanim
import app.camdeck.info.EventStore
import app.camdeck.info.HebcalMonth
import app.camdeck.info.HebrewDate
import app.camdeck.info.inIsrael
import app.camdeck.info.TorahBits
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale

internal data class GridClockContent(
    val time: String,
    val ampm: String,
    val date: String,
    val hebrew: String,
    val extras: List<String>,
    val events: List<Pair<LocalDate, CustomEvent>>,
    val hasZmanim: Boolean,
    val today: LocalDate,
    val rolled: Boolean,
    /** The same entries as [extras], each with what it is (the clock draws chips from these). */
    val extraItems: List<ClockExtras.Item> = emptyList(),
    val artwork: ArtworkChoice? = null,
)

/** The day of Chanukah (1-8) whose daytime is the civil date [day], or null outside Chanukah. Offline (ICU Hebrew calendar). */
private fun chanukahDay(day: LocalDate): Int? {
    val p = HebrewDate.partsOf(day)
    if (p.month != 2 && p.month != 3) return null   // Kislev, Teves
    val start = HebrewDate.civilDate(p.year, 2, 25) ?: return null
    val n = ChronoUnit.DAYS.between(start, day).toInt() + 1
    return n.takeIf { it in 1..8 }
}

/** "ו׳ דחנוכה" ("זאת חנוכה" on the eighth day) or "Chanukah day 6", for [ClockExtras]. */
private fun chanukahLabel(day: LocalDate, hebrew: Boolean): String? {
    val n = chanukahDay(day) ?: return null
    return when {
        !hebrew -> "Chanukah day $n"
        n == 8 -> "\u05D6\u05D0\u05EA \u05D7\u05E0\u05D5\u05DB\u05D4"
        else -> HebrewDate.letters(n) + " \u05D3\u05D7\u05E0\u05D5\u05DB\u05D4"
    }
}

@Composable
internal fun rememberGridClockContent(s: AppSettings, datePattern: String): GridClockContent {
    val now by produceState(System.currentTimeMillis(), s.showSeconds) {
        val step = if (s.showSeconds) 1_000L else 60_000L
        while (true) {
            value = System.currentTimeMillis()
            delay(step - value % step + 5)
        }
    }
    val zst by DailyZmanim.state.collectAsState()
    val months by HebcalMonth.data.collectAsState()
    val minute = now / 60_000L
    val local = remember(minute) { Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDateTime() }
    val today = local.toLocalDate()
    val rolled = remember(minute, zst, s.hebChange, s.weatherLat, s.weatherLon) { hebRolled(s, DailyZmanim.current(zst)) }
    val hebrew = remember(minute, rolled, s.hebrewDateHebrew, s.hebNightLabel) { HebrewDate.clockText(now, rolled, s.hebrewDateHebrew, s.hebNightLabel) }
    // The line under the date follows the Hebrew date shown: after shkiah that is already tomorrow's.
    val hebrewDay = if (rolled) today.plusDays(1) else today
    val extraItems = remember(months, hebrewDay, s.hebrewDateHebrew) {
        val ym = YearMonth.from(hebrewDay)
        val items = months[ym.toString()].orEmpty() + months[ym.plusMonths(1).toString()].orEmpty()
        ClockExtras.buildItems(items, hebrewDay, chanukahLabel(hebrewDay, s.hebrewDateHebrew), chanukahDay(hebrewDay), s.hebrewDateHebrew)
    }
    val events = remember(minute, s.customEvents, s.eventsInClock) { EventStore.clockItems(s) }
    val hasZmanim = remember(minute, zst, months, s.zFields) {
        val fields = s.zFields.filter { it.spot == ZSpot.CLOCK }
        if (fields.isEmpty()) false else {
            val day = DailyZmanim.current(zst, today)
            val weekly = upcomingTimes(months, local)
            val weeklyOn = weeklyVisible(weekly, today)
            fields.any { f ->
                val key = DailyZmanim.canonicalKey(f.key)
                if (key in DailyZmanim.WEEKLY_KEYS) weeklyOn && weekly[key] != null else day == null || day.entries.any { it.key == key }
            }
        }
    }
    val artwork = remember(minute, rolled, months, s.artwork, s.customEvents, s.weatherLat, s.weatherLon, zst) {
        if (!s.artwork.enabled) null else {
            val ym = YearMonth.from(hebrewDay)
            val items = months[ym.toString()].orEmpty() + months[ym.plusMonths(1).toString()].orEmpty()
            val p = HebrewDate.partsOf(hebrewDay)
            val nextMonth = ArtworkSelection.isMevorchim(p.day, (1L..7L).map { offset ->
                val next = HebrewDate.partsOf(hebrewDay.plusDays(offset))
                next.month to next.day
            })
            val end = shabbosEndsPick(months, local)
            val motzei = end != null && !end.inProgress && !end.yomTov &&
                end.time.toLocalDate() == today && !local.isBefore(end.time)
            ArtworkSelection.choose(s.artwork, today, rolled, p.month, p.day,
                s.weatherLat?.let { lat -> s.weatherLon?.let { lon -> inIsrael(lat, lon) } } ?: false,
                chanukahDay(hebrewDay), items,
                s.customEvents.filter { it.occursOn(today) && !EventStore.isOver(today, it, local) }.map { it.title },
                motzei, nextMonth)
        }
    }
    val pattern = (if (s.use24h) "HH:mm" else "h:mm") + if (s.showSeconds) ":ss" else ""
    val locale = Locale.getDefault()
    val timeFmt = remember(pattern, locale) { SimpleDateFormat(pattern, locale) }
    val dateFmt = remember(datePattern, locale) { SimpleDateFormat(datePattern, locale) }
    val ampmFmt = remember { SimpleDateFormat("a", Locale.US) }
    val instant = Date(now)
    return GridClockContent(timeFmt.format(instant), if (s.use24h) "" else ampmFmt.format(instant).lowercase(Locale.US),
        dateFmt.format(instant), hebrew, extraItems.map { it.text }, events, hasZmanim, today, rolled, extraItems, artwork)
}

internal fun gridClockEventLine(day: LocalDate, ev: CustomEvent, use24h: Boolean, today: LocalDate): String {
    val prefix = when (day) {
        today -> ""
        today.plusDays(1) -> "Tomorrow "
        else -> day.format(DateTimeFormatter.ofPattern("EEE ", Locale.getDefault()))
    }
    val time = ev.start?.format(DateTimeFormatter.ofPattern(if (use24h) "HH:mm " else "h:mma ", Locale.US))?.lowercase(Locale.US).orEmpty()
    return Bidi.LRM + prefix + time + Bidi.inLtr(ev.title)
}

/** The compact card always states the day and time, including all-day events. */
internal fun gridClockEventWhen(day: LocalDate, ev: CustomEvent, use24h: Boolean, today: LocalDate, full: Boolean = false): String {
    val label = if (full) day.format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.getDefault())) else when (day) {
        today -> "Today"
        today.plusDays(1) -> "Tomorrow"
        else -> day.format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.getDefault()))
    }
    val format = DateTimeFormatter.ofPattern(if (use24h) "HH:mm" else "h:mma", Locale.US)
    val start = ev.start?.format(format)?.lowercase(Locale.US)
    val end = if (full && start != null) ev.end?.format(format)?.lowercase(Locale.US) else null
    val time = if (start == null) "All day" else if (end == null) start else "$start–$end"
    return Bidi.LRM + label + " · " + time
}

/**
 * One action button, exactly [size] big (Material's IconButton always reserves a 48 dp touch area, which pushed two
 * stacked buttons apart and against the text). Drawn like the weather icon (owner, Dec 12): a round, soft tint of the
 * block's own text color behind the picture, with no frame or shadow, so it sits in the block as part of it. The tint
 * deepens and the button shrinks a little while pressed. It follows the block colors from Settings \u2192 Colors.
 */
@Composable
private fun TorahActionButton(size: Dp, description: String, onClick: () -> Unit, icon: @Composable (Dp) -> Unit) {
    val ink = LocalContentColor.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.9f else 1f, label = "torahPress")
    Box(
        Modifier.size(size)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(ink.copy(alpha = if (pressed) 0.26f else 0.15f))
            .clickable(interactionSource = interaction, indication = LocalIndication.current,
                onClickLabel = description, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) { icon(size * 0.7f) }
}

/** Size of one button when two are stacked at the end of the time block, when three are, and when only the fact button is shown. */
internal val TorahPairIcon = 32.dp
internal val TorahTrioIcon = 26.dp
internal val TorahSingleIcon = 42.dp

/**
 * The shortcuts beside the Hebrew date: the fact button, on Fridays (or in vort test mode) the vort button, and when
 * turned on in Settings \u2192 Zmanim the kids' fact star. [stacked] puts them one above the other at the end of the time
 * block (fact on top); otherwise they sit side by side. A lone fact button is drawn larger; three stacked are a little
 * smaller so they still fit beside the date.
 */
@Composable
internal fun GridClockTorahAction(clock: GridClockContent, stacked: Boolean = false) {
    var request by remember { mutableStateOf<Triple<TorahBits.Kind, LocalDate, Boolean>?>(null) }
    val showVort = isVortDay(clock.today)
    val showKids by TorahBits.kidsButton.collectAsState()
    fun open(kind: TorahBits.Kind) {
        val date = when {
            kind == TorahBits.Kind.VORT -> vortDate(clock.today)
            kind == TorahBits.Kind.KIDS -> clock.today
            clock.rolled -> clock.today.plusDays(1)
            else -> clock.today
        }
        request = Triple(kind, date, clock.rolled)
    }
    val count = 1 + (if (showVort) 1 else 0) + (if (showKids) 1 else 0)
    val size = if (!stacked) 36.dp else when (count) { 1 -> TorahSingleIcon; 2 -> TorahPairIcon; else -> TorahTrioIcon }
    val fact: @Composable () -> Unit = {
        TorahActionButton(size, "Fact about this Hebrew date", { open(TorahBits.Kind.FACT) }) {
            FactIcon(it, description = "Fact about this Hebrew date")
        }
    }
    val vort: @Composable () -> Unit = {
        TorahActionButton(size, "Friday vort", { open(TorahBits.Kind.VORT) }) {
            VortIcon(it, description = "Friday vort")
        }
    }
    val kids: @Composable () -> Unit = {
        TorahActionButton(size, "Fact for the children", { open(TorahBits.Kind.KIDS) }) {
            KidsIcon(it, description = "Fact for the children")
        }
    }
    if (stacked) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (count > 2) 3.dp else 4.dp)) {
        fact()
        if (showVort) vort()
        if (showKids) kids()
    } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        fact()
        if (showVort) vort()
        if (showKids) kids()
    }
    request?.let { (kind, date, rolled) -> TorahBitDialog(kind, date, rolled) { request = null } }
}
