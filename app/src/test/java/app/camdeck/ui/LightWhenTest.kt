package app.camdeck.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class LightWhenTest {
    @Test fun full_text_has_day_date_and_am_pm() {
        assertEquals("Friday, Dec 18 at 9:30 PM", LightWhen.text(LocalDateTime.parse("2026-12-18T21:30")))
        assertEquals("Saturday, Dec 19 at 12:10 AM", LightWhen.text(LocalDateTime.parse("2026-12-19T00:10")))
    }

    @Test fun near_midnight_both_sides() {
        assertTrue(LightWhen.nearMidnight(23 * 60 + 45))
        assertTrue(LightWhen.nearMidnight(10))
        assertTrue(LightWhen.nearMidnight(LocalDateTime.parse("2026-12-19T00:29")))
        assertFalse(LightWhen.nearMidnight(30))
        assertFalse(LightWhen.nearMidnight(23 * 60 + 29))
        assertFalse(LightWhen.nearMidnight(21 * 60 + 30))
    }

    @Test fun negative_and_overflow_minutes_wrap() {
        assertTrue(LightWhen.nearMidnight(-5))
        assertTrue(LightWhen.nearMidnight(1440 + 5))
    }
}
