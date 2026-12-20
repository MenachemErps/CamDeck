package app.camdeck.ui

import java.time.LocalDate

/** A one-week trial, based on the civil daytime of the Hebrew date displayed on the clock. */
internal object ParshaSketchTrial {
    private val first = LocalDate.of(2026, 12, 20)
    const val PARSHA = "Vayechi"
    val readingDate = LocalDate.of(2026, 12, 26)

    fun visible(today: LocalDate, rolled: Boolean, hasEvent: Boolean, showParsha: Boolean): Boolean {
        val date = if (rolled) today.plusDays(1) else today
        return showParsha && !hasEvent && !date.isBefore(first) && !date.isAfter(readingDate)
    }
}
