package app.camdeck.info

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class WeatherRulesTest {
    // ---- Weather Service words

    @Test
    fun weatherServiceWordsThatUsedToBePartlyCloudy() {
        assertEquals(75, WeatherRules.nwsCode("Blizzard"))
        assertEquals(66, WeatherRules.nwsCode("Chance Ice Pellets"))
        assertEquals(66, WeatherRules.nwsCode("Wintry Mix"))
        assertEquals(WeatherRules.HAIL, WeatherRules.nwsCode("Hail"))
        assertEquals(WeatherRules.DUST, WeatherRules.nwsCode("Blowing Dust"))
        assertEquals(WeatherRules.SMOKE, WeatherRules.nwsCode("Areas Of Smoke"))
        assertEquals(WeatherRules.HAZE, WeatherRules.nwsCode("Haze"))
        assertEquals(45, WeatherRules.nwsCode("Patchy Fog"))
        // Thunder still wins over hail.
        assertEquals(95, WeatherRules.nwsCode("Thunderstorms With Hail"))
    }

    @Test
    fun freezingFogIsFogNotFreezingRain() {
        assertEquals(48, WeatherRules.nwsCode("Patchy Freezing Fog"))
        assertEquals(56, WeatherRules.nwsCode("Freezing Drizzle"))
        assertEquals(66, WeatherRules.nwsCode("Freezing Rain"))
    }

    @Test
    fun snowKinds() {
        assertEquals(85, WeatherRules.nwsCode("Snow Showers Likely"))
        assertEquals(75, WeatherRules.nwsCode("Heavy Snow"))
        assertEquals(71, WeatherRules.nwsCode("Slight Chance Snow"))
        assertEquals(71, WeatherRules.nwsCode("Flurries"))
        assertEquals(73, WeatherRules.nwsCode("Snow"))
    }

    @Test
    fun theUsualWordsAreUnchanged() {
        assertEquals(95, WeatherRules.nwsCode("Chance Showers And Thunderstorms"))
        assertEquals(80, WeatherRules.nwsCode("Rain Showers Likely"))
        assertEquals(61, WeatherRules.nwsCode("Chance Light Rain"))
        assertEquals(63, WeatherRules.nwsCode("Rain"))
        assertEquals(3, WeatherRules.nwsCode("Mostly Cloudy"))
        assertEquals(2, WeatherRules.nwsCode("Partly Sunny"))
        assertEquals(1, WeatherRules.nwsCode("Mostly Clear"))
        assertEquals(0, WeatherRules.nwsCode("Sunny"))
    }

    // ---- Google types

    @Test
    fun googleSnowKinds() {
        assertEquals(85, WeatherRules.googleCode("SNOW_SHOWERS"))
        assertEquals(86, WeatherRules.googleCode("HEAVY_SNOW_SHOWERS"))
        assertEquals(75, WeatherRules.googleCode("SNOWSTORM"))
        assertEquals(75, WeatherRules.googleCode("HEAVY_SNOW_STORM"))
        assertEquals(71, WeatherRules.googleCode("LIGHT_SNOW"))
        assertEquals(73, WeatherRules.googleCode("BLOWING_SNOW"))
        assertEquals(65, WeatherRules.googleCode("MODERATE_TO_HEAVY_RAIN"))
        assertEquals(80, WeatherRules.googleCode("CHANCE_OF_SHOWERS"))
        assertEquals(3, WeatherRules.googleCode("MOSTLY_CLOUDY"))
        assertEquals(0, WeatherRules.googleCode("CLEAR"))
        assertEquals(WeatherRules.HAIL, WeatherRules.googleCode("HAIL_SHOWERS"))
        assertEquals(95, WeatherRules.googleCode("THUNDERSTORM"))
        assertEquals(WeatherRules.HAZE, WeatherRules.googleCode("HAZE"))
    }

    @Test
    fun hailIsWetHazeIsNot() {
        assertTrue(WeatherRules.isWet(WeatherRules.HAIL))
        assertFalse(WeatherRules.isWet(WeatherRules.HAZE))
        assertTrue(WeatherRules.isHaze(WeatherRules.SMOKE))
        assertEquals("Snow", WeatherRules.precipWord(73))
        assertEquals("Ice", WeatherRules.precipWord(66))
        assertEquals("Hail", WeatherRules.precipWord(WeatherRules.HAIL))
        assertEquals("Rain", WeatherRules.precipWord(61))
        assertEquals("Rain", WeatherRules.precipWord(3))
    }

    // ---- a day's icon

    @Test
    fun aDryDayWithAWetNightShowsTheRain() {
        assertEquals(80, WeatherRules.dayCode(0, listOf(80 to true)))
        // Not worth showing: the day's own icon stays.
        assertEquals(0, WeatherRules.dayCode(0, listOf(80 to false)))
        // A wet day keeps its own.
        assertEquals(61, WeatherRules.dayCode(61, listOf(95 to true)))
        assertEquals(2, WeatherRules.dayCode(2, emptyList()))
    }

    // ---- the hours left today

    private fun hour(t: LocalDateTime, pct: Int, amt: Double) = HourForecast(t, 61, 50.0, pct, true, amt)

    @Test
    fun onlyTheHoursLeftTodayCount() {
        val now = LocalDateTime.of(2026, 12, 14, 22, 15)
        val hours = listOf(
            hour(now.minusHours(3), 90, 0.5),            // earlier today: gone
            hour(now.withMinute(0), 10, 0.0),            // this hour
            hour(now.withMinute(0).plusHours(1), 20, 0.01),
            hour(now.withMinute(0).plusHours(10), 90, 0.4), // tomorrow morning: not today
        )
        assertEquals(20 to 0.01, WeatherRules.restOfToday(hours, now))
        assertNull(WeatherRules.restOfToday(listOf(hours[3]), now))
        // No amounts from the source.
        val nws = listOf(hour(now.withMinute(0), 50, -1.0))
        assertEquals(50 to -1.0, WeatherRules.restOfToday(nws, now))
    }

    // ---- feels like

    @Test
    fun windChillAndHeatIndex() {
        // Weather Service tables: 30 °F with 15 mph wind feels about 19 °F; 90 °F at 60% humidity about 100 °F.
        assertEquals(19.0, WeatherRules.feelsLike(30.0, 15.0, 50, true), 1.0)
        assertEquals(100.0, WeatherRules.feelsLike(90.0, 5.0, 60, true), 1.5)
        // In between, or calm: the temperature.
        assertEquals(65.0, WeatherRules.feelsLike(65.0, 20.0, 50, true), 0.001)
        assertEquals(40.0, WeatherRules.feelsLike(40.0, 2.0, 50, true), 0.001)
        // Celsius and km/h: -1.1 °C with 24.1 km/h is the same as 30 °F with 15 mph.
        assertEquals((19.0 - 32) * 5 / 9, WeatherRules.feelsLike(-1.111, 24.14, 50, false), 0.7)
        assertTrue(WeatherRules.feelsLike(Double.NaN, 10.0, 50, true).isNaN())
    }

    // ---- time zone for Open-Meteo

    @Test
    fun openMeteoZone() {
        assertEquals("America/New_York", WeatherRules.openMeteoZone("America/New_York"))
        assertEquals("America/Argentina/Buenos_Aires", WeatherRules.openMeteoZone("America/Argentina/Buenos_Aires"))
        assertEquals("Etc/GMT+5", WeatherRules.openMeteoZone("Etc/GMT+5"))
        assertEquals("UTC", WeatherRules.openMeteoZone("UTC"))
        assertEquals("auto", WeatherRules.openMeteoZone("GMT-05:00"))
        assertEquals("auto", WeatherRules.openMeteoZone(""))
        assertEquals("auto", WeatherRules.openMeteoZone(null))
    }

    // ---- missing numbers

    private fun weather(temp: Double, feels: Double, hours: List<HourForecast>, days: List<DayForecast>) =
        Weather(temp, feels, 3, true, 5.0, 50, hours, days, null, null, true, 0L)

    @Test
    fun missingNumbersNeverReachTheScreen() {
        val today = LocalDate.of(2026, 12, 14)
        val h1 = HourForecast(today.atTime(10, 0), 3, 40.0, 0, true)
        val h2 = HourForecast(today.atTime(11, 0), 3, Double.NaN, 0, true)
        val h3 = HourForecast(today.atTime(12, 0), 3, 44.0, 0, true)
        val days = listOf(
            DayForecast(today.minusDays(1), 3, 50.0, 30.0, 0),            // yesterday: dropped
            DayForecast(today, 3, Double.NaN, 35.0, 0),                    // high from the hours
            DayForecast(today.plusDays(1), 3, Double.NaN, Double.NaN, 0),  // nothing to take it from: dropped
            DayForecast(today.plusDays(2), 3, 48.0, 31.0, 0),
        )
        val w = WeatherRules.sanitize(weather(Double.NaN, Double.NaN, listOf(h1, h2, h3), days), today)
        assertEquals(listOf(h1, h3), w.hours)
        assertEquals(listOf(today, today.plusDays(2)), w.days.map { it.date })
        assertEquals(44.0, w.days[0].max, 0.001)
        assertEquals(35.0, w.days[0].min, 0.001)
        assertEquals(40.0, w.temp, 0.001)
        assertEquals(40.0, w.feelsLike, 0.001)
        assertFalse(w.temp.isNaN())
    }

    @Test
    fun goodNumbersAreLeftAlone() {
        val today = LocalDate.of(2026, 12, 14)
        val w0 = weather(41.0, 36.0, listOf(HourForecast(today.atTime(9, 0), 3, 41.0, 0, true)), listOf(DayForecast(today, 3, 45.0, 30.0, 0)))
        assertEquals(w0, WeatherRules.sanitize(w0, today))
    }
}
