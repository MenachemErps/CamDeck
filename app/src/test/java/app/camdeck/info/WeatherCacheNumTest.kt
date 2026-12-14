package app.camdeck.info

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherCacheNumTest {
    private fun roundTrip(v: Double): Double {
        val saved = JSONObject().put("t", WeatherCacheNum.temp(v)).toString()
        return WeatherCacheNum.read(JSONObject(saved), "t")
    }

    /** WX-1: a missing temperature must come back missing, not as 0°. */
    @Test fun missingStaysMissing() {
        assertTrue(roundTrip(Double.NaN).isNaN())
        assertTrue(roundTrip(Double.POSITIVE_INFINITY).isNaN())
    }

    @Test fun realTemperaturesSurvive() {
        assertEquals(0.0, roundTrip(0.0), 0.0)
        assertEquals(-12.5, roundTrip(-12.5), 0.0)
        assertEquals(98.6, roundTrip(98.6), 0.0)
    }

    @Test fun absentKeyIsMissing() = assertTrue(WeatherCacheNum.read(JSONObject(), "t").isNaN())

    /** A forecast saved by an older version (0 for missing) reads as before. */
    @Test fun olderSaveReadsAsBefore() = assertEquals(0.0, WeatherCacheNum.read(JSONObject("{\"t\":0}"), "t"), 0.0)
}
