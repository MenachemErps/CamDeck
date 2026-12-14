package app.camdeck.info

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class WeatherExtrasTest {
    private val ny = ZoneId.of("America/New_York")

    // ---- snow depth

    @Test
    fun snowIsSharedOutOverMidnight() {
        val layer = JSONObject(
            """{"uom":"wmoUnit:mm","values":[
               {"validTime":"2026-12-14T22:00:00-05:00/PT4H","value":40.0},
               {"validTime":"2026-12-15T06:00:00-05:00/PT6H","value":null},
               {"validTime":"bad","value":3.0},
               {"validTime":"2026-12-16T00:00:00-05:00/P1DT0H","value":24.0}]}"""
        )
        val v = WeatherRules.gridValues(layer)
        assertEquals(2, v.size)
        val cm = WeatherRules.snowByDay(v, ny, false)
        assertEquals(2.0, cm[LocalDate.of(2026, 12, 14)]!!, 0.0001)
        assertEquals(2.0, cm[LocalDate.of(2026, 12, 15)]!!, 0.0001)
        assertEquals(2.4, cm[LocalDate.of(2026, 12, 16)]!!, 0.0001)
        val inches = WeatherRules.snowByDay(v, ny, true)
        assertEquals(20 / 25.4, inches[LocalDate.of(2026, 12, 14)]!!, 0.0001)
        // A day with no value is unknown, not 0.
        assertFalse(cm.containsKey(LocalDate.of(2026, 12, 17)))
    }

    @Test
    fun gridUnitsAndJunk() {
        val cmLayer = JSONObject("""{"uom":"wmoUnit:cm","values":[{"validTime":"2026-12-14T12:00:00+00:00/PT1H","value":1.5}]}""")
        assertEquals(15.0, WeatherRules.gridValues(cmLayer)[0].mm, 0.0001)
        assertTrue(WeatherRules.gridValues(null).isEmpty())
        assertTrue(WeatherRules.gridValues(JSONObject("{}")).isEmpty())
    }

    @Test
    fun snowText() {
        assertEquals("0.8 in", WeatherRules.snowText(0.787, true))
        assertEquals("3 in", WeatherRules.snowText(3.2, true))
        assertEquals("1.5 cm", WeatherRules.snowText(1.5, false))
        assertEquals("12 cm", WeatherRules.snowText(12.3, false))
        assertEquals("", WeatherRules.snowText(-1.0, true))
        assertTrue(WeatherRules.snowWorthShowing(0.1, true))
        assertFalse(WeatherRules.snowWorthShowing(0.05, true))
        assertFalse(WeatherRules.snowWorthShowing(-1.0, false))
    }

    // ---- alerts

    private fun feature(event: String, ends: String?, status: String = "Actual", type: String = "Alert", severity: String = "Moderate", id: String = event) =
        """{"properties":{"id":"$id","event":"$event","status":"$status","messageType":"$type","severity":"$severity",
           "headline":"$event issued","senderName":"NWS Upton NY","onset":"2026-12-14T18:00:00-05:00",
           "ends":${if (ends == null) "null" else "\"$ends\""},"expires":"2026-12-14T20:00:00-05:00",
           "description":"* WHAT...Snow expected.\nTotal accumulations of 6 to\n10 inches.\n\n* WHERE...Kings County.","instruction":null}}"""

    @Test
    fun onlyRealCurrentAlertsMostImportantFirst() {
        val now = Instant.parse("2026-12-14T22:00:00Z") // 5 PM in New York
        val body = """{"features":[
            ${feature("Winter Weather Advisory", "2026-12-15T12:00:00-05:00")},
            ${feature("Winter Storm Warning", "2026-12-16T06:00:00-05:00", severity = "Severe")},
            ${feature("Wind Advisory", "2026-12-14T16:00:00-05:00")},
            ${feature("Test Message", "2026-12-16T06:00:00-05:00", status = "Test")},
            ${feature("Flood Watch", "2026-12-16T06:00:00-05:00", type = "Cancel")},
            ${feature("Winter Storm Warning", "2026-12-16T06:00:00-05:00", severity = "Severe", id = "dup")},
            ${feature("Special Weather Statement", null)}
        ]}"""
        val a = WeatherRules.parseAlerts(body, now)
        assertEquals(listOf("Winter Storm Warning", "Winter Weather Advisory", "Special Weather Statement"), a.map { it.event })
        assertEquals(3, a[0].level)
        assertEquals(1, a[1].level)
        // No end: the expiry is used.
        assertEquals(Instant.parse("2026-12-15T01:00:00Z"), a[2].ends)
        assertEquals("* WHAT...Snow expected. Total accumulations of 6 to 10 inches.\n\n* WHERE...Kings County.", a[0].description)
        assertEquals("", a[0].instruction)
        assertEquals("NWS Upton NY", a[0].sender)
    }

    @Test
    fun unreadableRepliesAreNoAlerts() {
        val now = Instant.now()
        assertTrue(WeatherRules.parseAlerts("", now).isEmpty())
        assertTrue(WeatherRules.parseAlerts("not json", now).isEmpty())
        assertTrue(WeatherRules.parseAlerts("{}", now).isEmpty())
        assertTrue(WeatherRules.parseAlerts("""{"features":[{"nothing":1}]}""", now).isEmpty())
    }

    @Test
    fun whereTheWeatherServiceGivesAlerts() {
        assertTrue(WeatherRules.nwsCovers(40.68, -73.94))   // Brooklyn
        assertTrue(WeatherRules.nwsCovers(21.31, -157.86))  // Honolulu
        assertTrue(WeatherRules.nwsCovers(61.2, -149.9))    // Anchorage
        assertTrue(WeatherRules.nwsCovers(13.44, 144.79))   // Guam
        assertFalse(WeatherRules.nwsCovers(51.5, -0.12))    // London
        assertFalse(WeatherRules.nwsCovers(31.77, 35.21))   // Jerusalem
    }
}
