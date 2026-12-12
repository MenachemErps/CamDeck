package app.camdeck.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ClockYearTest {
    @Test fun hebrew_year_keeps_its_last_two_letters() {
        assertEquals("\u05DB\u05F4\u05D0 \u05DB\u05E1\u05DC\u05D5 \u05E4\u05F4\u05D6", ClockYear.short("\u05DB\u05F4\u05D0 \u05DB\u05E1\u05DC\u05D5 \u05EA\u05E9\u05E4\u05F4\u05D6"))
    }

    @Test fun ascii_quote_year_works_too() {
        assertEquals("\u05DB\u05E1\u05DC\u05D5 \u05E4\u05F4\u05D6", ClockYear.short("\u05DB\u05E1\u05DC\u05D5 \u05EA\u05E9\u05E4\"\u05D6"))
    }

    @Test fun round_decade_gets_a_geresh() {
        assertEquals("\u05D0\u05D1 \u05E6\u05F3", ClockYear.short("\u05D0\u05D1 \u05EA\u05E9\u05F4\u05E6"))
    }

    @Test fun night_label_is_kept() {
        assertEquals("\u05DC\u05D9\u05DC \u05DB\u05F4\u05D1 \u05DB\u05E1\u05DC\u05D5 \u05E4\u05F4\u05D6",
            ClockYear.short("\u05DC\u05D9\u05DC \u05DB\u05F4\u05D1 \u05DB\u05E1\u05DC\u05D5 \u05EA\u05E9\u05E4\u05F4\u05D6"))
    }

    @Test fun english_year_becomes_two_digits() {
        assertEquals("21 Kislev '87", ClockYear.short("21 Kislev 5787"))
    }

    @Test fun day_and_month_without_a_year_are_unchanged() {
        assertEquals("\u05DB\u05F4\u05D0 \u05DB\u05E1\u05DC\u05D5", ClockYear.short("\u05DB\u05F4\u05D0 \u05DB\u05E1\u05DC\u05D5"))
        assertEquals("21 Kislev", ClockYear.short("21 Kislev"))
        assertEquals("", ClockYear.short(""))
    }
}
