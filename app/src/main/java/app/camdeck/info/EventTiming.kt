package app.camdeck.info

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * When a timed event is over. Pure (no Android), so it is unit tested.
 *
 * An event whose end isn't after its start (no end given, or one that would cross midnight) is one hour long, the same as its
 * calendar copy ([EventStore.toCalEvent]). An hour after a start late in the evening would wrap past midnight and land before the
 * start, which made an event that begins at 11:30 PM count as over the moment it began; such an event now lasts to the end of its day.
 */
object EventTiming {
    /** The time of day an event that starts at [start] ends, on its own day. */
    fun endOf(start: LocalTime, end: LocalTime?): LocalTime {
        if (end != null && end.isAfter(start)) return end
        val plus = start.plusHours(1)
        return if (plus.isAfter(start)) plus else LocalTime.MAX
    }

    /**
     * Whether the event on [day] is over at [now]. An all-day event ([start] null) is over once its day has passed. A day before
     * today is over, a day after it is not, and today it is over once its end time has passed.
     */
    fun isOver(day: LocalDate, start: LocalTime?, end: LocalTime?, now: LocalDateTime): Boolean {
        val today = now.toLocalDate()
        if (start == null) return day.isBefore(today)
        if (day.isBefore(today)) return true
        if (day.isAfter(today)) return false
        return now.toLocalTime().isAfter(endOf(start, end))
    }
}
