package app.camdeck.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import java.time.LocalDate
import org.junit.Test

/** Works in any time zone: the checks are relative to the calculated sunrise and sunset. */
class SunCalcDaylightTest {
    private val lat = 40.68   // Brooklyn
    private val lon = -73.94

    @Test
    fun winterEveningAfterSunsetIsNight() {
        val day = LocalDate.of(2026, 12, 7)
        val set = SunCalc.sunset(day, lat, lon)
        assertNotNull(set)
        assertEquals(true, SunCalc.isDaylight(set!!.minusMinutes(2), lat, lon))
        assertEquals(false, SunCalc.isDaylight(set.plusMinutes(2), lat, lon))
    }

    @Test
    fun beforeSunriseIsNight() {
        val day = LocalDate.of(2026, 6, 21)
        val rise = SunCalc.sunrise(day, lat, lon)
        assertNotNull(rise)
        assertEquals(false, SunCalc.isDaylight(rise!!.minusMinutes(2), lat, lon))
        assertEquals(true, SunCalc.isDaylight(rise.plusMinutes(2), lat, lon))
    }

    @Test
    fun polarNightHasNoAnswer() {
        assertEquals(null, SunCalc.isDaylight(LocalDate.of(2026, 12, 21).atTime(12, 0), 80.0, 15.0))
    }
}
