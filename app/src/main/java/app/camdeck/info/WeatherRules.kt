package app.camdeck.info

import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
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
 *
 * Dec 14, later:
 *  - Hail without thunder has its own code ([HAIL], WMO 90 "hail showers"); it was "Thunderstorm, hail". Smoke, haze and dust have
 *    theirs ([SMOKE], [HAZE], [DUST], WMO 4 to 6); they were "Fog".
 *  - Snow depth: the US Weather Service's grid forecast (only fetched when snow is in the forecast) and Open-Meteo's snowfall give the
 *    snow itself, not the melted water ([gridValues], [snowByDay], [snowText]).
 *  - Weather alerts from the US Weather Service ([parseAlerts], [WeatherAlert]).
 */
object WeatherRules {
    /** WMO 4: smoke. */
    const val SMOKE = 4
    /** WMO 5: haze. */
    const val HAZE = 5
    /** WMO 6: dust or sand in the air. */
    const val DUST = 6
    /** WMO 90: hail (showers) without thunder. */
    const val HAIL = 90

    /** Rain, drizzle, snow, hail, showers or a storm (WMO codes). */
    fun isWet(code: Int): Boolean = code in 51..67 || code in 71..86 || code in 89..90 || code in 95..99

    /** Snow of any kind. */
    fun isSnow(code: Int): Boolean = code in 71..77 || code in 85..86

    /** Smoke, haze or dust. */
    fun isHaze(code: Int): Boolean = code in SMOKE..DUST

    /** The word for what falls: Snow, Ice, Hail or Rain. */
    fun precipWord(code: Int): String = when {
        isSnow(code) -> "Snow"
        code in 56..57 || code in 66..67 -> "Ice"
        code in 89..90 -> "Hail"
        else -> "Rain"
    }

    /** Weather Service short forecast ("Chance Light Rain", "Mostly Sunny") -> WMO code. The most severe word wins. */
    fun nwsCode(text: String): Int {
        val t = text.lowercase(Locale.US)
        return when {
            "thunder" in t -> 95
            "hail" in t -> HAIL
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
            "fog" in t -> 45
            "smoke" in t -> SMOKE
            "haze" in t -> HAZE
            "dust" in t || "sand" in t -> DUST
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
            "HAIL" in t -> HAIL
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
            "FOG" in t -> 45
            "SMOKE" in t -> SMOKE
            "HAZE" in t -> HAZE
            "DUST" in t || "SAND" in t -> DUST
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

    // ---------------------------------------------------------------- snow depth

    /** One value of the Weather Service's grid forecast: from [start], for [hours] hours, [mm] millimetres. */
    data class GridValue(val start: Instant, val hours: Long, val mm: Double)

    /**
     * The values of one grid layer ("snowfallAmount"): each has a validTime such as 2026-12-14T12:00:00+00:00/PT6H and a value in the layer's
     * unit (uom, normally wmoUnit:mm). Anything unreadable is left out; never throws.
     */
    fun gridValues(layer: JSONObject?): List<GridValue> {
        if (layer == null) return emptyList()
        val uom = layer.optString("uom", "wmoUnit:mm")
        val factor = when {
            uom.endsWith(":cm") -> 10.0
            uom.endsWith(":m") -> 1000.0
            else -> 1.0
        }
        val arr: JSONArray = layer.optJSONArray("values") ?: return emptyList()
        val out = ArrayList<GridValue>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.isNull("value")) continue
            val v = o.optDouble("value", Double.NaN)
            if (!v.isFinite() || v < 0) continue
            val parts = o.optString("validTime").split("/")
            if (parts.size != 2) continue
            try {
                val start = OffsetDateTime.parse(parts[0]).toInstant()
                val hours = Duration.parse(parts[1]).toHours().coerceIn(1L, 240L)
                out += GridValue(start, hours, v * factor)
            } catch (_: Exception) {
            }
        }
        return out
    }

    /**
     * Snow per local day, in inches ([fahrenheit]) or cm. A value that spans midnight is shared out by the hour. Days without a value are
     * missing from the map (unknown, not 0).
     */
    fun snowByDay(values: List<GridValue>, zone: ZoneId, fahrenheit: Boolean): Map<LocalDate, Double> {
        val mm = HashMap<LocalDate, Double>()
        for (v in values) {
            val per = v.mm / v.hours
            for (i in 0 until v.hours) {
                val d = v.start.plusSeconds(i * 3600).atZone(zone).toLocalDate()
                mm[d] = (mm[d] ?: 0.0) + per
            }
        }
        return mm.mapValues { if (fahrenheit) it.value / 25.4 else it.value / 10.0 }
    }

    /** Snow worth mentioning: 0.1 in or 0.3 cm and more. */
    fun snowWorthShowing(v: Double, fahrenheit: Boolean): Boolean = v >= (if (fahrenheit) 0.1 else 0.3)

    /** "0.8 in", "3 in", "1.5 cm", "12 cm"; "" when unknown. */
    fun snowText(v: Double, fahrenheit: Boolean): String = when {
        v < 0 || !v.isFinite() -> ""
        fahrenheit -> if (v < 1) String.format(Locale.US, "%.1f in", v) else String.format(Locale.US, "%.0f in", v)
        else -> if (v < 10) String.format(Locale.US, "%.1f cm", v) else String.format(Locale.US, "%.0f cm", v)
    }

    // ---------------------------------------------------------------- alerts

    /** Where the US Weather Service gives alerts: the states, Puerto Rico and Guam, roughly. */
    fun nwsCovers(lat: Double, lon: Double): Boolean =
        lat in 13.0..72.0 && (lon in -180.0..-64.0 || lon in 144.0..146.5)

    private fun str(o: JSONObject, k: String): String = if (o.isNull(k)) "" else o.optString(k, "").trim()

    private fun instant(s: String): Instant? = try { if (s.isBlank()) null else OffsetDateTime.parse(s).toInstant() } catch (_: Exception) { null }

    /** The Weather Service hard-wraps its text: single line breaks become spaces, blank lines stay paragraphs. */
    fun unwrap(s: String): String = s.replace("\r", "").trim().split(Regex("\n\\s*\n"))
        .joinToString("\n\n") { it.replace(Regex("\\s*\n\\s*"), " ").trim() }.trim()

    private fun severityRank(s: String): Int = when (s.lowercase(Locale.US)) {
        "extreme" -> 0
        "severe" -> 1
        "moderate" -> 2
        "minor" -> 3
        else -> 4
    }

    /**
     * The alerts in a reply from /alerts/active: real ones only (not tests or cancellations), not yet over at [now], one per event and end,
     * warnings first, then watches, then the rest. Never throws: an unreadable reply is no alerts.
     */
    fun parseAlerts(body: String, now: Instant): List<WeatherAlert> {
        val features = try { JSONObject(body).optJSONArray("features") } catch (_: Exception) { null } ?: return emptyList()
        val out = ArrayList<WeatherAlert>()
        for (i in 0 until features.length()) {
            val p = features.optJSONObject(i)?.optJSONObject("properties") ?: continue
            val status = str(p, "status").ifBlank { "Actual" }
            if (!status.equals("Actual", ignoreCase = true)) continue
            if (str(p, "messageType").equals("Cancel", ignoreCase = true)) continue
            val event = str(p, "event")
            if (event.isBlank()) continue
            val ends = instant(str(p, "ends")) ?: instant(str(p, "expires"))
            if (ends != null && !ends.isAfter(now)) continue
            out += WeatherAlert(
                id = str(p, "id").ifBlank { event + i },
                event = event,
                headline = str(p, "headline"),
                severity = str(p, "severity"),
                sender = str(p, "senderName"),
                starts = instant(str(p, "onset")) ?: instant(str(p, "effective")),
                ends = ends,
                description = unwrap(str(p, "description")),
                instruction = unwrap(str(p, "instruction")),
            )
        }
        return out.distinctBy { it.event to it.ends }
            .sortedWith(compareByDescending<WeatherAlert> { it.level }.thenBy { severityRank(it.severity) }.thenBy { it.starts ?: Instant.EPOCH })
    }
}

/** One US Weather Service alert. [level]: 3 a warning, 2 a watch, 1 anything else (advisory, statement). */
data class WeatherAlert(
    val id: String,
    val event: String,
    val headline: String,
    val severity: String,
    val sender: String,
    val starts: Instant?,
    val ends: Instant?,
    val description: String,
    val instruction: String,
) {
    val level: Int get() = when {
        event.contains("Warning", ignoreCase = true) -> 3
        event.contains("Watch", ignoreCase = true) -> 2
        else -> 1
    }
}
