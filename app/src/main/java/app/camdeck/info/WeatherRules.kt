package app.camdeck.info

import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * The weather decisions that don't need the network, kept apart from [WeatherRepository] so they are unit tested. Pure (java.time only).
 *
 * Found in the Dec 14 review and fixed here:
 *  - Weather Service words that fell through to "Partly cloudy": Blizzard, Ice Pellets, Wintry Mix, Hail, Dust, Freezing Fog (was
 *    "Freezing rain"), and Snow Showers / Heavy Snow were plain "Snow" ([nwsCode]). Google's Snow showers and Snowstorm the same ([googleCode]).
 *  - A day's icon came from its daytime part only, so a dry day with a stormy night showed a sun next to "60%" ([dayCode]).
 *  - Today's icon was judged on the next 24 hours, so at 10 PM tomorrow morning's rain painted today ([restOfToday]).
 *  - The Weather Service gives no "feels like", so it always said the same as the temperature; it is now worked out with the Weather
 *    Service's own wind chill and heat index formulas ([feelsLike]).
 *  - A missing temperature (NaN) reached the screen, where rounding it throws and takes the home screen down; and days already past
 *    stayed in the list until the next good refresh ([sanitize]).
 *  - Open-Meteo answered in the town's time zone and everything else in the tablet's; it is now asked for the tablet's ([openMeteoZone]).
 */
object WeatherRules {
    /** Rain, drizzle, snow, showers or a storm (WMO codes). */
    fun isWet(code: Int): Boolean = code in 51..67 || code in 71..86 || code in 95..99

    /** Weather Service short forecast ("Chance Light Rain", "Mostly Sunny") -> WMO code. The most severe word wins. */
    fun nwsCode(text: String): Int {
        val t = text.lowercase(Locale.US)
        return when {
            "thunder" in t -> 95
            "hail" in t -> 96
            "freezing fog" in t -> 48
            "freezing drizzle" in t -> 56
            "freezing" in t || "sleet" in t || "ice pellets" in t || "wintry mix" in t -> 66
            "blizzard" in t -> 75
            "snow showers" in t -> 85
            "snow" in t || "flurr" in t -> when {
                "heavy" in t -> 75
                "flurr" in t || "light" in t || "chance" in t -> 71
                else -> 73
            }
            "drizzle" in t -> 53
            "showers" in t -> if ("heavy" in t) 82 else 80
            "rain" in t -> when {
                "heavy" in t -> 65
                "light" in t || "chance" in t || "slight" in t -> 61
                else -> 63
            }
            "fog" in t || "haze" in t || "smoke" in t || "dust" in t || "sand" in t -> 45
            "mostly cloudy" in t || "considerable cloud" in t -> 3
            "partly" in t -> 2
            "mostly sunny" in t || "mostly clear" in t -> 1
            "cloudy" in t || "overcast" in t -> 3
            "sunny" in t || "clear" in t || "fair" in t -> 0
            else -> 2
        }
    }

    /** Google condition type ("MOSTLY_CLOUDY", "LIGHT_RAIN"...) -> WMO code. */
    fun googleCode(type: String): Int {
        val t = type.uppercase(Locale.US)
        return when {
            "THUNDER" in t -> 95
            "HAIL" in t -> 96
            "FREEZING" in t || "SLEET" in t || "ICE" in t -> 66
            "SNOW" in t -> when {
                "SHOWER" in t -> if ("HEAVY" in t) 86 else 85
                "STORM" in t || "HEAVY" in t -> 75
                "LIGHT" in t || "CHANCE" in t || "SCATTERED" in t -> 71
                else -> 73
            }
            "SHOWER" in t -> if ("HEAVY" in t) 82 else 80
            "RAIN" in t -> if ("HEAVY" in t) 65 else if ("LIGHT" in t || "CHANCE" in t || "SCATTERED" in t) 61 else 63
            "DRIZZLE" in t -> 53
            "FOG" in t || "HAZE" in t -> 45
            t == "CLEAR" -> 0
            t == "MOSTLY_CLEAR" -> 1
            t == "PARTLY_CLOUDY" -> 2
            "CLOUDY" in t -> 3
            else -> 2
        }
    }

    /**
     * A day's icon from its parts: [main] (normally the daytime part), unless it is dry and another part ([others]: code and whether its
     * rain is worth showing) is wet and worth showing; then the wettest such part.
     */
    fun dayCode(main: Int, others: List<Pair<Int, Boolean>>): Int {
        if (isWet(main)) return main
        return others.filter { isWet(it.first) && it.second }.maxByOrNull { it.first }?.first ?: main
    }

    /**
     * Chance (highest) and amount (sum; -1 when the source gives none) of rain for the hours from the current hour to the end of
     * today. Null when the forecast has none of those hours.
     */
    fun restOfToday(hours: List<HourForecast>, now: LocalDateTime): Pair<Int, Double>? {
        val from = now.withMinute(0).withSecond(0).withNano(0)
        val hs = hours.filter { !it.time.isBefore(from) && it.time.toLocalDate() == now.toLocalDate() }
        if (hs.isEmpty()) return null
        val amount = if (hs.all { it.precipAmount < 0 }) -1.0 else hs.sumOf { it.precipAmount.coerceAtLeast(0.0) }
        return hs.maxOf { it.precipPct } to amount
    }

    /**
     * What it feels like, by the US Weather Service's formulas: wind chill at 50 °F and below with wind of 3 mph or more, the heat
     * index at 80 °F and above, otherwise the temperature. [wind] is mph or km/h, like [temp] is °F or °C.
     */
    fun feelsLike(temp: Double, wind: Double, humidity: Int, fahrenheit: Boolean): Double {
        if (!temp.isFinite()) return temp
        val t = if (fahrenheit) temp else temp * 9 / 5 + 32
        val v = if (!wind.isFinite() || wind < 0) 0.0 else if (fahrenheit) wind else wind / 1.609344
        val f = when {
            t <= 50 && v >= 3 -> {
                val p = v.pow(0.16)
                35.74 + 0.6215 * t - 35.75 * p + 0.4275 * t * p
            }
            t >= 80 && humidity > 0 -> heatIndex(t, humidity.coerceAtMost(100).toDouble())
            else -> t
        }
        return if (fahrenheit) f else (f - 32) * 5 / 9
    }

    private fun heatIndex(t: Double, rh: Double): Double {
        val simple = 0.5 * (t + 61.0 + (t - 68.0) * 1.2 + rh * 0.094)
        if ((simple + t) / 2 < 80) return simple
        var hi = -42.379 + 2.04901523 * t + 10.14333127 * rh - 0.22475541 * t * rh - 0.00683783 * t * t -
            0.05481717 * rh * rh + 0.00122874 * t * t * rh + 0.00085282 * t * rh * rh - 0.00000199 * t * t * rh * rh
        if (rh < 13 && t in 80.0..112.0) hi -= ((13 - rh) / 4) * sqrt((17 - abs(t - 95)) / 17)
        if (rh > 85 && t in 80.0..87.0) hi += ((rh - 85) / 10) * ((87 - t) / 5)
        return hi
    }

    /**
     * The time zone to ask Open-Meteo for: the tablet's own (an IANA name such as America/New_York), so its times line up with the clock
     * and with the other sources; "auto" (the town's) for anything that doesn't look like one.
     */
    fun openMeteoZone(id: String?): String {
        val z = id?.trim().orEmpty()
        return if (z == "UTC" || z == "GMT" || Regex("^[A-Za-z]+(/[A-Za-z0-9_+\\-]+)+$").matches(z)) z else "auto"
    }

    /**
     * Never lets a missing number reach the screen: hours without a temperature are dropped; a day without a high or low takes it from
     * its hours, or is dropped; a missing temperature now takes the first hour's (or 0); a missing feels-like is the temperature.
     * Days before [today] are dropped.
     */
    fun sanitize(w: Weather, today: LocalDate): Weather {
        val hours = w.hours.filter { it.temp.isFinite() }
        val days = w.days.filter { !it.date.isBefore(today) }.mapNotNull { d ->
            if (d.max.isFinite() && d.min.isFinite()) return@mapNotNull d
            val hs = hours.filter { it.time.toLocalDate() == d.date }.map { it.temp }
            val mx = if (d.max.isFinite()) d.max else hs.maxOrNull()
            val mn = if (d.min.isFinite()) d.min else hs.minOrNull()
            if (mx == null || mn == null) null else d.copy(max = mx, min = mn)
        }
        val temp = if (w.temp.isFinite()) w.temp else hours.firstOrNull()?.temp ?: 0.0
        val feels = if (w.feelsLike.isFinite()) w.feelsLike else temp
        return w.copy(hours = hours, days = days, temp = temp, feelsLike = feels)
    }
}
