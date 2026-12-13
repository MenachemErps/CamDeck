package app.camdeck.info

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import app.camdeck.data.AppSettings
import app.camdeck.data.Prefs
import app.camdeck.util.EventLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

data class CalEvent(
    val title: String,
    val begin: Long,
    val end: Long,
    val allDay: Boolean,
    val color: Int,
    val calendarName: String,
    val customId: String = "",   // set for events added in CamDeck
    val location: String = "",
    val description: String = "",
)

data class CalInfo(val id: Long, val name: String, val account: String, val color: Int)

/**
 * Reads the tablet's calendars (Samsung Calendar, Google, etc.) and merges in the events added in
 * CamDeck. The tablet copies of CamDeck events are skipped so nothing shows twice: by the copy's
 * calendar ID, and also by title + start time, which still works when the saved ID is missing or
 * out of date (a restored backup, a reinstall, an older duplicate copy).
 *
 * The date rules (which dates an event covers, whether an all-day event is still coming up) are in [CalendarRules].
 */
object CalendarRepository {
    private val _events = MutableStateFlow<List<CalEvent>>(emptyList())
    val events: StateFlow<List<CalEvent>> = _events

    /** One refresh at a time, so an older, slower refresh can never overwrite a newer list. */
    private val refreshLock = Mutex()

    fun hasPermission(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** "title|allDay|start minute": the same key for a CamDeck event and its tablet copy. */
    private fun copyKey(title: String, allDay: Boolean, begin: Long): String =
        title.trim().ifBlank { "(No title)" } + "|" + allDay + "|" + (begin / 60_000L)

    /** Keys of every CamDeck event occurrence from [from] to [to] (a day wider on each side). */
    private fun customKeys(s: AppSettings, from: LocalDate, to: LocalDate): Set<String> =
        EventStore.occurrences(s, from.minusDays(1), to.plusDays(1))
            .map { (d, ev) -> EventStore.toCalEvent(ev, d) }
            .map { copyKey(it.title, it.allDay, it.begin) }
            .toSet()

    suspend fun calendars(context: Context): List<CalInfo> = withContext(Dispatchers.IO) {
        if (!hasPermission(context)) return@withContext emptyList()
        val out = mutableListOf<CalInfo>()
        try {
            context.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                arrayOf("_id", "calendar_displayName", "account_name", "calendar_color"),
                null, null, "calendar_displayName ASC"
            )?.use { c ->
                while (c.moveToNext()) {
                    out += CalInfo(c.getLong(0), c.getString(1) ?: "Calendar", c.getString(2) ?: "", c.getInt(3))
                }
            }
        } catch (e: Exception) {
            EventLog.log("Calendar", "Could not list calendars: ${e.message}")
        }
        out
    }

    suspend fun refresh(context: Context, @Suppress("UNUSED_PARAMETER") settings: AppSettings) = withContext(Dispatchers.IO) {
        refreshLock.withLock {
            // Always the latest settings: the calendar copy's ID is saved a moment after the event.
            val s = Prefs.current
            val now = System.currentTimeMillis()
            val today = LocalDate.now()
            val last = today.plusDays(s.calendarDays.coerceIn(1, 31).toLong())
            // CamDeck's own events: today's stay listed all day, even after their time.
            val custom = EventStore.occurrences(s, today, last).map { (d, ev) -> EventStore.toCalEvent(ev, d) }
            if (!hasPermission(context)) {
                _events.value = custom.sortedBy { it.begin }
                return@withLock
            }
            val mirrored = EventStore.mirroredIds(s)
            val keys = customKeys(s, today, last)
            val start = now - 12L * 3600_000L
            val end = now + s.calendarDays.coerceIn(1, 31) * 86_400_000L
            val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
            ContentUris.appendId(builder, start)
            ContentUris.appendId(builder, end)
            val out = mutableListOf<CalEvent>()
            try {
                context.contentResolver.query(
                    builder.build(),
                    arrayOf("title", "begin", "end", "allDay", "displayColor", "calendar_id", "calendar_displayName", "event_id", "eventLocation", "description"),
                    null, null, "begin ASC"
                )?.use { c ->
                    while (c.moveToNext()) {
                        val calId = c.getLong(5)
                        if (s.calendarIds.isNotEmpty() && calId !in s.calendarIds) continue
                        if (c.getLong(7) in mirrored) continue
                        val ev = CalEvent(
                            title = c.getString(0)?.takeIf { it.isNotBlank() } ?: "(No title)",
                            begin = c.getLong(1),
                            end = c.getLong(2),
                            allDay = c.getInt(3) == 1,
                            color = c.getInt(4),
                            calendarName = c.getString(6) ?: "",
                            location = c.getString(8) ?: "",
                            description = c.getString(9) ?: "",
                        )
                        if (copyKey(ev.title, ev.allDay, ev.begin) in keys) continue
                        // The look-back of 12 hours finds timed events that are still going; an all-day event stays until its last day has passed.
                        if (CalendarRules.stillUpcoming(ev.begin, ev.end, ev.allDay, now, today)) out += ev
                    }
                }
            } catch (e: Exception) {
                EventLog.log("Calendar", "Query failed: ${e.message}")
            }
            _events.value = (out + custom).sortedBy { it.begin }.take(40)
        }
    }

    /**
     * Days in a month that have at least one tablet-calendar event (green dots on the month grid). An event that lasts several days
     * marks each of them, the same as the month list does, and one that began before the month marks the days of the month it covers.
     */
    suspend fun eventDays(context: Context, ym: YearMonth, ids: Set<Long>): Set<LocalDate> = withContext(Dispatchers.IO) {
        if (!hasPermission(context)) return@withContext emptySet<LocalDate>()
        val zone = ZoneId.systemDefault()
        val first = ym.atDay(1)
        val last = ym.atEndOfMonth()
        val start = first.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = last.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(builder, start)
        ContentUris.appendId(builder, end)
        val out = mutableSetOf<LocalDate>()
        val s = Prefs.current
        val mirrored = EventStore.mirroredIds(s)
        val keys = customKeys(s, first, last)
        try {
            context.contentResolver.query(
                builder.build(), arrayOf("begin", "allDay", "calendar_id", "event_id", "title", "end"), null, null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    if (ids.isNotEmpty() && c.getLong(2) !in ids) continue
                    if (c.getLong(3) in mirrored) continue
                    val allDay = c.getInt(1) == 1
                    val begin = c.getLong(0)
                    if (copyKey(c.getString(4).orEmpty(), allDay, begin) in keys) continue
                    out += CalendarRules.daysIn(begin, c.getLong(5), allDay, zone, first, last)
                }
            }
        } catch (e: Exception) {
            EventLog.log("Calendar", "Month query failed: ${e.message}")
        }
        out
    }

    /** Days in a month with an event added in CamDeck (red dot on the month grid). */
    fun customDays(ym: YearMonth, s: AppSettings = Prefs.current): Set<LocalDate> =
        EventStore.occurrences(s, ym.atDay(1), ym.atEndOfMonth()).map { it.first }.toSet()

    /**
     * Every event in a month, grouped by day, for the big calendar view. Multi-day events are
     * listed on each day they cover. All-day events are stored in UTC by Android, so their dates
     * are read in UTC (otherwise they can land on the previous day in New York).
     */
    suspend fun monthEvents(context: Context, ym: YearMonth, ids: Set<Long>): Map<LocalDate, List<CalEvent>> = withContext(Dispatchers.IO) {
        val out = mutableMapOf<LocalDate, MutableList<CalEvent>>()
        val zone = ZoneId.systemDefault()
        val first = ym.atDay(1)
        val last = ym.atEndOfMonth()
        val s = Prefs.current
        EventStore.occurrences(s, first, last).forEach { (d, ev) -> out.getOrPut(d) { mutableListOf() }.add(EventStore.toCalEvent(ev, d)) }
        if (!hasPermission(context)) return@withContext out.mapValues { it.value.sortedBy { e -> e.begin } }
        val mirrored = EventStore.mirroredIds(s)
        val keys = customKeys(s, first, last)
        val start = first.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = last.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()
        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(builder, start)
        ContentUris.appendId(builder, end)
        try {
            context.contentResolver.query(
                builder.build(),
                arrayOf("title", "begin", "end", "allDay", "displayColor", "calendar_id", "calendar_displayName", "event_id", "eventLocation", "description"),
                null, null, "begin ASC"
            )?.use { c ->
                while (c.moveToNext()) {
                    if (ids.isNotEmpty() && c.getLong(5) !in ids) continue
                    if (c.getLong(7) in mirrored) continue
                    val ev = CalEvent(
                        title = c.getString(0)?.takeIf { it.isNotBlank() } ?: "(No title)",
                        begin = c.getLong(1),
                        end = c.getLong(2),
                        allDay = c.getInt(3) == 1,
                        color = c.getInt(4),
                        calendarName = c.getString(6) ?: "",
                        location = c.getString(8) ?: "",
                        description = c.getString(9) ?: "",
                    )
                    if (copyKey(ev.title, ev.allDay, ev.begin) in keys) continue
                    val z = if (ev.allDay) ZoneOffset.UTC else zone
                    val d0 = Instant.ofEpochMilli(ev.begin).atZone(z).toLocalDate()
                    var d1 = Instant.ofEpochMilli((ev.end - 1).coerceAtLeast(ev.begin)).atZone(z).toLocalDate()
                    if (d1.isBefore(d0)) d1 = d0
                    // Only walk the days inside this month. Before, the walk started at the event's first day and
                    // stopped after 40 days, so an event that began more than 40 days before the month (a long
                    // vacation, a multi-month all-day event) never reached the month and didn't show at all.
                    var d = if (d0.isBefore(first)) first else d0
                    val stop = if (d1.isAfter(last)) last else d1
                    while (!d.isAfter(stop)) {
                        out.getOrPut(d) { mutableListOf() }.add(ev)
                        d = d.plusDays(1)
                    }
                }
            }
        } catch (e: Exception) {
            EventLog.log("Calendar", "Month events query failed: ${e.message}")
        }
        out.mapValues { it.value.sortedBy { e -> e.begin } }
    }
}
