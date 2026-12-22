package app.camdeck.info

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import app.camdeck.data.AppSettings
import app.camdeck.data.AutoBackup
import app.camdeck.data.CustomEvent
import app.camdeck.data.Prefs
import app.camdeck.data.Repeat
import app.camdeck.util.EventLog
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone

/**
 * CamDeck is the master list. Calendar copies are optional and never silently duplicated.
 *
 * CamDeck only ever deletes events in the calendar it made itself (the local "CamDeck" calendar). In a calendar you chose (Google,
 * Samsung ...) it may link to an identical event that is already there, but it never deletes an identical-looking second one: that
 * could be a real event of yours (two children's appointments with the same title and time, say).
 */
object EventStore {
    const val RED = 0xFFE53935.toInt()
    private const val ACCOUNT = "CamDeck"
    // Safety net: an unexpected error in a background calendar copy/delete/sync job is logged instead of closing the app.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e ->
        _status.value = "Calendar sync failed. It will try again."
        EventLog.log("Events", "Background calendar task failed: ${e.javaClass.simpleName}")
    })
    private val mutex = Mutex()
    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status

    /**
     * What has been written to Diagnostics already, so a retry every 15 minutes (a calendar copy that was removed is never recreated, so
     * the daily sync stays "incomplete" and is tried again) doesn't fill the log with the same lines. Only touched inside [mutex].
     */
    private val missingLogged = HashSet<String>()
    private val leftAloneLogged = HashSet<String>()
    private var incompleteLoggedDay = ""

    fun canWrite(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun mirroredIds(s: AppSettings = Prefs.current): Set<Long> =
        s.customEvents.map { it.phoneEventId }.filter { it > 0 }.toSet()

    /** Calendar copy IDs linked to any saved event other than [exceptId]. */
    internal fun otherLinkedIds(events: List<CustomEvent>, exceptId: String): Set<Long> =
        events.filter { it.id != exceptId && it.phoneEventId > 0 }.map { it.phoneEventId }.toSet()

    /** True only when no remaining saved event still links to [phoneId]. */
    internal fun shouldDeleteCopy(events: List<CustomEvent>, phoneId: Long): Boolean =
        phoneId > 0 && events.none { it.phoneEventId == phoneId }

    /**
     * Clears duplicate [CustomEvent.phoneEventId] values so each calendar copy ID is linked to at most one event.
     * Keeps the first event's link; later events sharing that ID are reset to -1L so the next mirror gives them their own copy.
     */
    internal fun clearSharedCopyIds(events: List<CustomEvent>): Pair<List<CustomEvent>, Int> {
        val seen = HashSet<Long>()
        var cleared = 0
        val out = events.map { ev ->
            val pid = ev.phoneEventId
            if (pid > 0) {
                if (seen.add(pid)) ev
                else {
                    cleared++
                    ev.copy(phoneEventId = -1L)
                }
            } else ev
        }
        return out to cleared
    }

    private fun repairSharedLinks() {
        var cleared = 0
        Prefs.update { s ->
            val (repaired, n) = clearSharedCopyIds(s.customEvents)
            cleared = n
            if (n > 0) s.copy(customEvents = repaired) else s
        }
        if (cleared > 0) {
            EventLog.log("Events", "Cleared $cleared shared calendar copy link(s) so each event gets its own copy")
        }
    }

    fun occurrences(s: AppSettings, from: LocalDate, to: LocalDate): List<Pair<LocalDate, CustomEvent>> {
        val out = mutableListOf<Pair<LocalDate, CustomEvent>>()
        var d = from
        var guard = 0
        while (!d.isAfter(to) && guard < 800) {
            s.customEvents.forEach { ev ->
                // One damaged saved event (from an old backup, say) is skipped; it must not stop the calendar
                // list, the month view and the clock reminders from loading.
                val hit = try { ev.occursOn(d) } catch (_: Exception) { false }
                if (hit) out += d to ev
            }
            d = d.plusDays(1)
            guard++
        }
        return out
    }

    fun toCalEvent(ev: CustomEvent, day: LocalDate): CalEvent {
        val st = ev.start
        return if (st == null) {
            val b = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            CalEvent(ev.title.ifBlank { "(No title)" }, b, b + 86_400_000L, true, RED, "CamDeck", ev.id)
        } else {
            val b = day.atTime(st).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val rawEnd = ev.end?.let { day.atTime(it).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }
            val e = rawEnd?.takeIf { it > b } ?: b + 3_600_000L
            CalEvent(ev.title.ifBlank { "(No title)" }, b, e, false, RED, "CamDeck", ev.id)
        }
    }

    fun clockItems(s: AppSettings, now: LocalDateTime = LocalDateTime.now()): List<Pair<LocalDate, CustomEvent>> {
        if (!s.eventsInClock) return emptyList()
        val today = now.toLocalDate()
        val ahead = (s.customEvents.filter { it.showInClock }.maxOfOrNull { it.daysBefore } ?: 0).coerceIn(0, 30)
        return occurrences(s, today, today.plusDays(ahead.toLong()))
            .filter { (day, ev) -> ev.showInClock && !day.isAfter(today.plusDays(ev.daysBefore.toLong())) }
            .sortedWith(compareBy({ isOver(it.first, it.second, now) }, { it.first }, { it.second.start }))
    }

    /** Whether [ev] on [day] is over at [now] (see [EventTiming]). */
    fun isOver(day: LocalDate, ev: CustomEvent, now: LocalDateTime = LocalDateTime.now()): Boolean =
        EventTiming.isOver(day, ev.start, ev.end, now)

    fun save(context: Context, ev: CustomEvent) {
        Prefs.update { s ->
            val stored = s.customEvents.firstOrNull { it.id == ev.id }
            // The editor holds a copy made when it opened. If the calendar copy was created after
            // that, its ID is only in the stored event: keep it, or the next sync would add a second copy.
            val merged = if (stored != null && ev.phoneEventId <= 0 && stored.phoneEventId > 0) ev.copy(phoneEventId = stored.phoneEventId) else ev
            s.copy(customEvents = if (stored != null) s.customEvents.map { if (it.id == ev.id) merged else it } else s.customEvents + merged)
        }
        val app = context.applicationContext
        scope.launch { mutex.withLock { mirror(app, ev.id) } }
    }

    fun delete(context: Context, ev: CustomEvent) {
        // The stored event has the up-to-date calendar copy ID (the editor's copy may not).
        val phoneId = maxOf(ev.phoneEventId, Prefs.current.customEvents.firstOrNull { it.id == ev.id }?.phoneEventId ?: -1L)
        Prefs.update { it.copy(customEvents = it.customEvents.filterNot { item -> item.id == ev.id }) }
        if (ev.imagePath.isNotBlank()) try { java.io.File(ev.imagePath).delete() } catch (_: Exception) {}
        if (!AutoBackup.calendarSyncOn() || !shouldDeleteCopy(Prefs.current.customEvents, phoneId)) return
        val app = context.applicationContext
        scope.launch { mutex.withLock {
            if (!shouldDeleteCopy(Prefs.current.customEvents, phoneId)) return@withLock
            if (canWrite(app)) try {
                app.contentResolver.delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, phoneId), null, null)
            } catch (e: Exception) { EventLog.log("Events", "Could not remove calendar copy: ${e.message}") }
        } }
    }

    /** Force means check every record, NOT erase IDs or create duplicate calendar entries. */
    fun backupAll(context: Context, force: Boolean = false) {
        val app = context.applicationContext
        scope.launch { mutex.withLock {
            if (!AutoBackup.calendarSyncOn()) return@withLock
            repairSharedLinks()
            var ok = true
            Prefs.current.customEvents.forEach { ev ->
                if (force || ev.phoneEventId <= 0) if (!mirror(app, ev.id)) ok = false
            }
            if (!ok) Prefs.putCache("calsync_day", "")
        } }
    }

    fun syncAll(context: Context) {
        val app = context.applicationContext
        scope.launch { mutex.withLock {
            if (!AutoBackup.calendarSyncOn()) return@withLock
            repairSharedLinks()
            var ok = true
            Prefs.current.customEvents.map { it.id }.forEach { if (!mirror(app, it)) ok = false }
            if (ok) {
                Prefs.putCache("calsync_day", LocalDate.now().toString())
                incompleteLoggedDay = ""
                EventLog.log("Events", "Calendar sync completed")
            } else {
                Prefs.putCache("calsync_day", "")
                // Tried again every 15 minutes: said once a day, not every time.
                val today = LocalDate.now().toString()
                if (incompleteLoggedDay != today) {
                    incompleteLoggedDay = today
                    EventLog.log("Events", "Calendar sync incomplete; will retry")
                }
            }
        } }
    }

    fun writableCalendars(context: Context): List<CalInfo> {
        if (!canWrite(context)) return emptyList()
        val out = mutableListOf<CalInfo>()
        try {
            context.contentResolver.query(CalendarContract.Calendars.CONTENT_URI,
                arrayOf("_id", "calendar_displayName", "account_name", "calendar_color", "calendar_access_level"),
                null, null, "calendar_displayName ASC")?.use { c ->
                while (c.moveToNext()) if (c.getInt(4) >= CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR)
                    out += CalInfo(c.getLong(0), c.getString(1) ?: "Calendar", c.getString(2) ?: "", c.getInt(3))
            }
        } catch (e: Exception) { EventLog.log("Events", "Calendar list failed: ${e.message}") }
        return out
    }

    /**
     * True only for the local calendar CamDeck made itself (account "CamDeck", type local), where every event is CamDeck's. Any doubt
     * (a query that fails, a calendar that is gone) counts as not owned, so nothing is deleted.
     */
    private fun ownsCalendar(context: Context, calId: Long): Boolean = try {
        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI, arrayOf("_id"),
            "_id = ? AND account_name = ? AND account_type = ?",
            arrayOf(calId.toString(), ACCOUNT, CalendarContract.ACCOUNT_TYPE_LOCAL), null
        )?.use { it.moveToFirst() } ?: false
    } catch (_: Exception) {
        false
    }

    /**
     * Copies of [ev] already in calendar [calId]: same title, same start, same place and notes, not
     * deleted. Used to re-link an existing copy instead of adding another one, and to remove extra
     * identical copies left by older versions (only in CamDeck's own calendar, see [ownsCalendar]).
     */
    private fun findCopies(context: Context, ev: CustomEvent, calId: Long, start: Long): List<Long> {
        val out = mutableListOf<Long>()
        try {
            context.contentResolver.query(
                CalendarContract.Events.CONTENT_URI,
                arrayOf(CalendarContract.Events._ID, CalendarContract.Events.EVENT_LOCATION, CalendarContract.Events.DESCRIPTION),
                "${CalendarContract.Events.CALENDAR_ID} = ? AND ${CalendarContract.Events.TITLE} = ? AND " +
                    "${CalendarContract.Events.DTSTART} = ? AND ${CalendarContract.Events.DELETED} = 0",
                arrayOf(calId.toString(), ev.title.ifBlank { "(No title)" }, start.toString()),
                "${CalendarContract.Events._ID} ASC"
            )?.use { c ->
                while (c.moveToNext()) {
                    if (c.getString(1).orEmpty() == ev.location && c.getString(2).orEmpty() == ev.notes) out += c.getLong(0)
                }
            }
        } catch (e: Exception) {
            EventLog.log("Events", "Copy look-up failed: ${e.javaClass.simpleName}")
        }
        return out
    }

    /** Returns false on any failure so daily sync cannot be marked complete. */
    private fun mirror(context: Context, id: String): Boolean {
        val ev = Prefs.current.customEvents.firstOrNull { it.id == id } ?: return true
        if (!AutoBackup.calendarSyncOn()) return true
        if (!canWrite(context)) {
            _status.value = "Calendar access needed in Settings > Calendar & events"
            return false
        }
        return try {
            val calId = targetCalendar(context)
            if (calId == null) {
                _status.value = "Selected calendar is unavailable. Choose a writable calendar."
                false
            } else {
                val v = values(ev, calId)
                val start = v.getAsLong(CalendarContract.Events.DTSTART)
                val existingId = ev.phoneEventId
                val newId: Long
                if (existingId > 0) {
                    // A missing record may have been intentionally deleted. Never silently recreate it.
                    val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, existingId)
                    val exists = context.contentResolver.query(
                        uri, arrayOf(CalendarContract.Events._ID, CalendarContract.Events.DELETED), null, null, null
                    )?.use { it.moveToFirst() && it.getInt(1) == 0 } ?: false
                    if (!exists) {
                        _status.value = "A calendar copy was removed. It was not recreated; review the event in CamDeck."
                        if (missingLogged.add(id)) EventLog.log("Events", "Calendar copy missing for event ID $id; no duplicate created")
                        return false
                    }
                    missingLogged.remove(id)
                    val updated = context.contentResolver.update(uri, v, null, null)
                    if (updated != 1) {
                        _status.value = "Calendar update failed for an existing event."
                        return false
                    }
                    newId = existingId
                } else {
                    // No saved link (new event, restored backup, reinstall): re-use a copy that's
                    // already there instead of adding a second one, skipping copies linked to other events.
                    val otherLinked = otherLinkedIds(Prefs.current.customEvents, id)
                    val found = findCopies(context, ev, calId, start).firstOrNull { it !in otherLinked }
                    if (found != null) {
                        context.contentResolver.update(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, found), v, null, null)
                        newId = found
                        EventLog.log("Events", "Re-linked existing calendar copy for event ID $id")
                    } else {
                        val inserted = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, v)
                        newId = inserted?.let { ContentUris.parseId(it) } ?: -1L
                        if (newId <= 0) {
                            _status.value = "Calendar insert failed."
                            return false
                        }
                    }
                }
                if (newId != existingId) Prefs.update { s ->
                    s.copy(customEvents = s.customEvents.map { if (it.id == id) it.copy(phoneEventId = newId) else it })
                }
                // Identical extra copies, made by older versions, are removed, but only from CamDeck's own calendar. In a calendar you
                // chose they could be real events of yours, so they are left alone. Copies linked to any event are always kept.
                val otherLinkedAfter = otherLinkedIds(Prefs.current.customEvents, id)
                val extras = findCopies(context, ev, calId, start).filter { it != newId && it !in otherLinkedAfter }
                if (extras.isNotEmpty()) {
                    if (ownsCalendar(context, calId)) {
                        extras.forEach { dup ->
                            try {
                                context.contentResolver.delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, dup), null, null)
                            } catch (_: Exception) {}
                        }
                        EventLog.log("Events", "Removed ${extras.size} duplicate calendar copy(ies) for event ID $id")
                    } else if (leftAloneLogged.add(id)) {
                        EventLog.log("Events", "Found ${extras.size} more identical event(s) for event ID $id in a calendar CamDeck doesn't own; left them alone")
                    }
                }
                _status.value = "Calendar copy updated."
                true
            }
        } catch (e: Exception) {
            _status.value = "Calendar sync failed: ${e.message}"
            EventLog.log("Events", "Calendar sync failed: ${e.javaClass.simpleName}")
            false
        }
    }

    private fun values(ev: CustomEvent, calId: Long): ContentValues {
        val v = ContentValues()
        v.put(CalendarContract.Events.CALENDAR_ID, calId)
        v.put(CalendarContract.Events.TITLE, ev.title.ifBlank { "(No title)" })
        v.put(CalendarContract.Events.DESCRIPTION, ev.notes)
        v.put(CalendarContract.Events.EVENT_LOCATION, ev.location)
        val rrule = when (ev.repeat) {
            Repeat.NONE -> null
            Repeat.WEEKLY -> "FREQ=WEEKLY"
            Repeat.YEARLY -> "FREQ=YEARLY"
        }
        val start: Long
        val length: Long
        if (ev.start == null) {
            start = ev.date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            length = 86_400_000L
            v.put(CalendarContract.Events.ALL_DAY, 1)
            v.put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
        } else {
            start = ev.date.atTime(ev.start).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val end = ev.end?.let { ev.date.atTime(it).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }
            length = end?.minus(start)?.takeIf { it > 0 } ?: 3_600_000L
            v.put(CalendarContract.Events.ALL_DAY, 0)
            v.put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
        }
        v.put(CalendarContract.Events.DTSTART, start)
        if (rrule == null) {
            v.put(CalendarContract.Events.DTEND, start + length)
            v.putNull(CalendarContract.Events.RRULE)
            v.putNull(CalendarContract.Events.DURATION)
        } else {
            v.put(CalendarContract.Events.RRULE, rrule)
            v.put(CalendarContract.Events.DURATION, if (ev.start == null) "P1D" else "P${length / 1000}S")
            v.putNull(CalendarContract.Events.DTEND)
        }
        return v
    }

    private fun targetCalendar(context: Context): Long? {
        val selected = Prefs.current.eventsCalendarId
        if (selected > 0) return writableCalendars(context).firstOrNull { it.id == selected }?.id
        var existing: Long? = null
        context.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, arrayOf("_id"),
            "account_name = ? AND account_type = ?", arrayOf(ACCOUNT, CalendarContract.ACCOUNT_TYPE_LOCAL), null)
            ?.use { if (it.moveToFirst()) existing = it.getLong(0) }
        if (existing != null) return existing
        val uri = CalendarContract.Calendars.CONTENT_URI.buildUpon()
            .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
            .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, ACCOUNT)
            .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL).build()
        val v = ContentValues().apply {
            put(CalendarContract.Calendars.ACCOUNT_NAME, ACCOUNT)
            put(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(CalendarContract.Calendars.NAME, "camdeck")
            put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, "CamDeck")
            put(CalendarContract.Calendars.CALENDAR_COLOR, RED)
            put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.CAL_ACCESS_OWNER)
            put(CalendarContract.Calendars.OWNER_ACCOUNT, ACCOUNT)
            put(CalendarContract.Calendars.VISIBLE, 1)
            put(CalendarContract.Calendars.SYNC_EVENTS, 1)
            put(CalendarContract.Calendars.CALENDAR_TIME_ZONE, TimeZone.getDefault().id)
        }
        return context.contentResolver.insert(uri, v)?.let { ContentUris.parseId(it) }
    }
}
