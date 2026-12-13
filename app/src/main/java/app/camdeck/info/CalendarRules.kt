package app.camdeck.info

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * The date rules for events read from the tablet's calendars ([CalendarRepository]). Pure (no Android), so they are unit tested.
 *
 * Android stores an all-day event as midnight to midnight in UTC, whatever the tablet's time zone is, so its dates are read in UTC
 * (read in New York it would land on the day before). Any other event is read in the tablet's own zone. An event's end is exclusive:
 * one that ends at midnight doesn't cover the next day.
 */
object CalendarRules {
    /** The first and the last date an event covers. A damaged event whose end is before its start covers its start date. */
    fun span(begin: Long, end: Long, allDay: Boolean, zone: ZoneId): Pair<LocalDate, LocalDate> {
        val z: ZoneId = if (allDay) ZoneOffset.UTC else zone
        val first = Instant.ofEpochMilli(begin).atZone(z).toLocalDate()
        var last = Instant.ofEpochMilli((end - 1).coerceAtLeast(begin)).atZone(z).toLocalDate()
        if (last.isBefore(first)) last = first
        return first to last
    }

    /** The dates from [first] to [last] (both included) that the event covers, oldest first. Empty when it covers none of them. */
    fun daysIn(begin: Long, end: Long, allDay: Boolean, zone: ZoneId, first: LocalDate, last: LocalDate): List<LocalDate> {
        val (d0, d1) = span(begin, end, allDay, zone)
        var d = if (d0.isBefore(first)) first else d0
        val stop = if (d1.isAfter(last)) last else d1
        val out = ArrayList<LocalDate>()
        while (!d.isAfter(stop)) {
            out += d
            d = d.plusDays(1)
        }
        return out
    }

    /**
     * Whether an event still belongs in the list of what is coming up. The list is asked for from 12 hours back, so an event that began
     * earlier but is still going is found. A timed event stays until its end has passed. An all-day event stays until its last day has
     * passed: before, every all-day event that overlapped the 12 hours was kept, so yesterday's still showed until about 7 AM today.
     */
    fun stillUpcoming(begin: Long, end: Long, allDay: Boolean, nowMs: Long, today: LocalDate): Boolean =
        if (allDay) !span(begin, end, true, ZoneOffset.UTC).second.isBefore(today) else end > nowMs
}
