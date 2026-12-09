package app.camdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.data.AppSettings
import app.camdeck.data.CustomEvent
import app.camdeck.data.ZSpot
import app.camdeck.info.DailyZmanim
import app.camdeck.info.EventStore
import app.camdeck.info.HebcalMonth
import app.camdeck.info.HebrewDate
import app.camdeck.info.HolidayItem
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

/**
 * A big, glanceable clock for a tall clock tile, in the same style as the clock bar (v1.0.74):
 * the time sized to the tile, the date, the Hebrew date right-aligned on its own line with the
 * holiday / parsha under it, your next event in red, and any zmanim set "next to the time" (only
 * on days they actually show). Ticks once a minute, or every second only when seconds are shown.
 */
@Composable
internal fun BigClockTile(s: AppSettings, updateReady: Boolean, setupIncomplete: Boolean, onOpenSettings: () -> Unit, modifier: Modifier) {
    val now by produceState(System.currentTimeMillis(), s.showSeconds) {
        val step = if (s.showSeconds) 1_000L else 60_000L
        while (true) {
            value = System.currentTimeMillis()
            delay(step - (value % step) + 5)
        }
    }
    val zst by DailyZmanim.state.collectAsState()
    val months by HebcalMonth.data.collectAsState()
    val minute = now / 60_000
    val rolled = remember(minute, zst, s.hebChange) { hebRolled(s, DailyZmanim.current(zst)) }
    val hebDate = remember(minute, rolled, s.hebrewDateHebrew, s.hebNightLabel) {
        HebrewDate.clockText(now, rolled, s.hebrewDateHebrew, s.hebNightLabel)
    }
    val extras = remember(months, minute / 10, s.hebrewDateHebrew) { bigExtras(months, s.hebrewDateHebrew) }
    val events = remember(minute, s.customEvents, s.eventsInClock) { EventStore.clockItems(s) }
    val hasZmanim = remember(minute, zst, months, s.zFields) { bigZmanimShowing(s, DailyZmanim.current(zst, LocalDate.now()), months) }
    val pattern = when {
        s.use24h && s.showSeconds -> "HH:mm:ss"
        s.use24h -> "HH:mm"
        s.showSeconds -> "h:mm:ss"
        else -> "h:mm"
    }
    val timeFmt = remember(pattern) { SimpleDateFormat(pattern, Locale.getDefault()) }
    val dateFmt = remember { SimpleDateFormat("EEEE, MMMM d", Locale.getDefault()) }
    val ampmFmt = remember { SimpleDateFormat("a", Locale.US) }
    val date = Date(now)
    val shape = RoundedCornerShape(24.dp)
    BoxWithConstraints(
        modifier
            .clip(shape)
            .background(Brush.linearGradient(listOf(Palette.CardHi, Palette.Card)))
            .border(1.dp, Palette.Stroke.copy(alpha = 0.6f), shape)
    ) {
        val density = LocalDensity.current
        val bigDp = minOf(maxHeight * (if (hasZmanim) 0.32f else 0.40f), maxWidth * (if (s.showSeconds) 0.15f else 0.2f))
        val big = with(density) { bigDp.toSp() }
        Column(
            Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    timeFmt.format(date),
                    color = BigText, fontSize = big, lineHeight = big, fontWeight = FontWeight.Light,
                    maxLines = 1, softWrap = false
                )
                if (!s.use24h) {
                    Text(
                        ampmFmt.format(date).lowercase(),
                        color = BigTextSoft, fontSize = 18.sp, maxLines = 1,
                        modifier = Modifier.padding(start = 6.dp, bottom = 8.dp)
                    )
                }
            }
            Text(dateFmt.format(date), color = BigTextSoft, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (s.showHebrewDate) {
                Text(
                    hebDate, color = BigHebrew, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                )
                if (s.clockShowParsha && extras.isNotEmpty()) {
                    Text(
                        Bidi.join(extras, "  \u00B7  ", rtl = s.hebrewDateHebrew),
                        color = BigTextSoft, fontSize = 15.sp, textAlign = TextAlign.End,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            events.firstOrNull()?.let { (day, ev) ->
                val more = if (events.size > 1) "  +${events.size - 1}" else ""
                Text(
                    bigEventLine(day, ev, s.use24h) + more, color = BigEvent, fontSize = 16.sp,
                    fontWeight = if (day == LocalDate.now()) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp)
                )
            }
            if (hasZmanim) {
                Spacer(Modifier.height(8.dp))
                ZmanimClockItems(s, Modifier.fillMaxWidth())
            }
        }
        GearButton(setupIncomplete, onOpenSettings, Modifier.align(Alignment.TopEnd).alpha(0.7f))
        if (updateReady) {
            Text(
                "Update", color = Palette.OnAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(12.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Palette.Good)
                    .clickable { onOpenSettings() }
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
    }
}

/** Same colours as the clock bar, brighter than the general dim grey so it reads from across the room. */
private val BigText = Color(0xFFF2F5FA)
private val BigTextSoft = Color(0xFFC9D2DE)
private val BigHebrew = Color(0xFFA9D1FF)
private val BigEvent = Color(0xFFFF7B7B)

/** True when a zman set "next to the time" has something to show today (same rule as the clock bar). */
private fun bigZmanimShowing(s: AppSettings, day: DailyZmanim.Day?, months: Map<String, List<HolidayItem>>): Boolean {
    val fields = s.zFields.filter { it.spot == ZSpot.CLOCK }
    if (fields.isEmpty()) return false
    val now = LocalDateTime.now()
    val weekly = upcomingTimes(months, now)
    val weeklyOn = weeklyVisible(weekly, now.toLocalDate())
    return fields.any { f ->
        val key = DailyZmanim.canonicalKey(f.key)
        if (key in DailyZmanim.WEEKLY_KEYS) weeklyOn && weekly[key] != null
        else day == null || day.entries.any { it.key == key }
    }
}

/** Today's holiday / Rosh Chodesh and this week's parsha (same as the clock bar). */
private fun bigExtras(all: Map<String, List<HolidayItem>>, hebrew: Boolean): List<String> {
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
private fun bigEventLine(day: LocalDate, ev: CustomEvent, use24h: Boolean): String {
    val today = LocalDate.now()
    val d = when (day) {
        today -> ""
        today.plusDays(1) -> "Tomorrow "
        else -> day.format(DateTimeFormatter.ofPattern("EEE ", Locale.getDefault()))
    }
    val t = ev.start?.format(DateTimeFormatter.ofPattern(if (use24h) "HH:mm " else "h:mma ", Locale.US))?.lowercase() ?: ""
    return Bidi.LRM + d + t + Bidi.inLtr(ev.title)
}
