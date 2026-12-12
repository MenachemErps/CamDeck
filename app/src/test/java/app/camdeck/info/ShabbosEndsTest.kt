package app.camdeck.info

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class ShabbosEndsTest {
    private fun t(s: String) = LocalDateTime.parse(s)

    // Dec 2026: Fri the 18th, Sat the 19th. A pretend Yom Tov from Sunday night the 13th to Tuesday the 15th.
    private val ends = listOf(t("2026-12-15T17:20"), t("2026-12-19T17:20"))
    private val candles = listOf(t("2026-12-13T16:20"), t("2026-12-18T16:12"))

    @Test fun weekday_shows_the_coming_shabbos_not_a_midweek_yom_tov() {
        val p = ShabbosEnds.pick(listOf(t("2026-12-23T17:25"), t("2026-12-26T17:25")), listOf(t("2026-12-25T16:15")), t("2026-12-21T10:00"))!!
        assertEquals(t("2026-12-26T17:25"), p.time)
        assertFalse(p.inProgress)
    }

    @Test fun after_a_yom_tov_the_weekday_shows_shabbos() {
        val p = ShabbosEnds.pick(ends, candles, t("2026-12-16T10:00"))!!
        assertEquals(t("2026-12-19T17:20"), p.time)
        assertFalse(p.inProgress)
    }

    @Test fun during_yom_tov_its_own_end_shows_and_is_in_progress() {
        val p = ShabbosEnds.pick(ends, candles, t("2026-12-14T10:00"))!!
        assertEquals(t("2026-12-15T17:20"), p.time)
        assertTrue(p.inProgress)
        assertTrue(p.yomTov)
    }

    @Test fun shabbos_day_is_in_progress() {
        val p = ShabbosEnds.pick(ends, candles, t("2026-12-19T12:00"))!!
        assertEquals(t("2026-12-19T17:20"), p.time)
        assertTrue(p.inProgress)
        assertFalse(p.yomTov)
    }

    @Test fun friday_night_is_in_progress() {
        assertTrue(ShabbosEnds.pick(ends, candles, t("2026-12-18T20:00"))!!.inProgress)
    }

    @Test fun friday_afternoon_before_candles_is_not() {
        assertFalse(ShabbosEnds.pick(ends, candles, t("2026-12-18T15:00"))!!.inProgress)
    }

    @Test fun motzei_shabbos_keeps_the_time_for_the_rest_of_the_day() {
        val p = ShabbosEnds.pick(ends, candles, t("2026-12-19T21:00"))!!
        assertEquals(t("2026-12-19T17:20"), p.time)
        assertFalse(p.inProgress)
    }

    @Test fun minutes_after_shkiah_replace_the_source_time() {
        val p = ShabbosEnds.pick(ends, candles, t("2026-12-17T10:00"), 50) { d -> if (d.dayOfMonth == 19) t("2026-12-19T16:33") else null }!!
        assertEquals(t("2026-12-19T17:23"), p.time)
    }

    @Test fun missing_shkiah_keeps_the_source_time() {
        val p = ShabbosEnds.pick(ends, candles, t("2026-12-17T10:00"), 72)!!
        assertEquals(t("2026-12-19T17:20"), p.time)
    }

    @Test fun yom_tov_right_after_shabbos_with_a_late_custom() {
        // Source: Shabbos ends 17:20 and Yom Tov candles at 17:20; custom 72 minutes after a 16:30 shkiah = 17:42.
        val e = listOf(t("2026-12-19T17:20"), t("2026-12-21T17:25"))
        val c = listOf(t("2026-12-18T16:12"), t("2026-12-19T17:20"))
        val shk = { d: java.time.LocalDate -> if (d.dayOfMonth == 19) t("2026-12-19T16:30") else null }
        val during = ShabbosEnds.pick(e, c, t("2026-12-19T17:30"), 72, shk)!!
        assertEquals(t("2026-12-19T17:42"), during.time)
        assertTrue(during.inProgress)
        val after = ShabbosEnds.pick(e, c, t("2026-12-19T17:50"), 72, shk)!!
        assertEquals(t("2026-12-21T17:25"), after.time)
        assertTrue(after.inProgress)
        assertTrue(after.yomTov)
    }

    @Test fun nothing_known_is_null() {
        assertNull(ShabbosEnds.pick(emptyList(), emptyList(), t("2026-12-17T10:00")))
    }
}
