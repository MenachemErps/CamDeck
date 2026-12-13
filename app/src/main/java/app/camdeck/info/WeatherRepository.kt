package app.camdeck.info

import app.camdeck.data.AppSettings
import app.camdeck.data.Prefs
import app.camdeck.data.WeatherSource
import app.camdeck.util.EventLog
import app.camdeck.util.NetUtil
import app.camdeck.util.SunCalc
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.Locale

data class DayForecast(
    val date: LocalDate,
    val code: Int,
    val max: Double,
    val min: Double,
    val precipPct: Int,
    val precipAmount: Double = 0.0,     // mm, or inches when fahrenheit; -1 = source gives no amounts
    val uvMax: Double = 0.0,
    val windMax: Double = 0.0,
    val sunrise: LocalDateTime? = null,
    val sunset: LocalDateTime? = null,
)

data class HourForecast(
    val time: LocalDateTime,
    val code: Int,
    val temp: Double,
    val precipPct: Int,
    val isDay: Boolean,
    val precipAmount: Double = 0.0,
)

data class Weather(
    val temp: Double,
    val feelsLike: Double,
    val code: Int,
    val isDay: Boolean,
    val wind: Double,
    val humidity: Int,
    val hours: List<HourForecast>,
    val days: List<DayForecast>,
    val sunrise: LocalDateTime?,
    val sunset: LocalDateTime?,
    val fahrenheit: Boolean,
    val fetchedAt: Long,
    val condText: String = "",     // the source's own wording for "now", when it has one
    val source: String = "Open-Meteo",
)

data class Place(val name: String, val detail: String, val lat: Double, val lon: Double)

/**
 * Weather from one of three sources (Settings \u2192 Weather):
 *  - Open-Meteo: free, no key, worldwide, model data (CC BY 4.0).
 *  - US National Weather Service (weather.gov): free, no key, US only. The forecasters' own forecast.
 *  - Google Weather API: needs an API key with billing enabled; 10,000 calls a month are free.
 * If the chosen source fails, Open-Meteo is used and the detail view says so.
 *
 * Every source is turned into the same Weather object, then cleaned up the same way: a rain or
 * snow icon is only kept when rain is actually likely (see [clean]).
 *
 * Day or night (sun or moon icon): the Weather Service's "daytime" flag means 6 AM to 6 PM, not the real sun, so a
 * clear December evening at 5 PM showed a sun and a clear July evening at 7 PM a moon. Its hours and "now" are now
 * judged by the calculated sunrise and sunset ([SunCalc.isDaylight]). For every source, "now" is checked again against
 * today's sunrise and sunset each time the forecast is cleaned up, so a forecast saved in daylight doesn't keep its sun
 * after dark when the app restarts.
 *
 * Hours: every hour the source gives is kept, up to [MAX_HOURS] (Open-Meteo: 10 days, the Weather
 * Service: about 7, Google: 24 because each extra page is a billed call), so tapping a day in the
 * forecast can show that day's hours. The hourly strips on screen still show only the next 48.
 *
 * Addresses are built as SCHEME + HOST + path from separate pieces: the upload path rewrites
 * anything that looks like a full web address inside a string template.
 */
object WeatherRepository {
    private const val SCHEME = "https://"
    private val FORECAST_HOST = listOf("api", "open-meteo", "com").joinToString(".")
    private val GEO_HOST = listOf("geocoding-api", "open-meteo", "com").joinToString(".")
    private val NWS_HOST = listOf("api", "weather", "gov").joinToString(".")
    private val GOOGLE_HOST = listOf("weather", "googleapis", "com").joinToString(".")
    private const val UA = "CamDeck/1.0 (personal home display)"
    /** 10 days of hours. */
    const val MAX_HOURS = 240

    private val _state = MutableStateFlow<Weather?>(null)
    val state: StateFlow<Weather?> = _state
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error
    private var cacheLoaded = false

    /**
     * Shows the last forecast at start-up, before the network is up, for every source. The card
     * marks it as old ("Updated 3 h ago") until a refresh succeeds. Before, only Open-Meteo replies
     * were kept, so with the National Weather Service (the default) or Google the card was empty
     * after every reboot.
     */
    private fun loadCache() {
        if (cacheLoaded) return
        cacheLoaded = true
        Prefs.getCache("weather_obj")?.let { raw ->
            try {
                _state.value = clean(fromJson(JSONObject(raw)))
                return
            } catch (_: Exception) {
            }
        }
        // Older versions: raw Open-Meteo reply.
        val raw = Prefs.getCache("weather") ?: return
        try {
            val o = JSONObject(raw)
            // Only Open-Meteo replies are cached as raw text; others are re-fetched at start.
            if (o.optString("src", "om") == "om") {
                _state.value = clean(parse(JSONObject(o.getString("body")), o.getBoolean("f"), o.getLong("t")))
            }
        } catch (_: Exception) {
        }
    }

    suspend fun refresh(s: AppSettings) {
        loadCache()
        val lat = s.weatherLat ?: return
        val lon = s.weatherLon ?: return
        val now = System.currentTimeMillis()
        val primary = try {
            when (s.weatherSource) {
                WeatherSource.OPEN_METEO -> fetchOpenMeteo(s, lat, lon, now)
                WeatherSource.NWS -> fetchNws(s, lat, lon, now)
                WeatherSource.GOOGLE -> {
                    if (s.googleWeatherKey.isBlank()) throw IllegalStateException("no API key set")
                    fetchGoogle(s, lat, lon, now)
                }
            }
        } catch (e: CancellationException) {
            // The refresh was stopped (settings changed, the card left the screen): not a failure. Before, this was
            // treated as "source failed", tried the backup source on a cancelled job and showed "...was cancelled".
            throw e
        } catch (e: Exception) {
            EventLog.log("Weather", "${s.weatherSource.short} failed: ${e.message}")
            if (s.weatherSource == WeatherSource.OPEN_METEO) {
                _error.value = e.message ?: "Weather unavailable"
                return
            }
            try {
                fetchOpenMeteo(s, lat, lon, now).copy(source = "Open-Meteo (${s.weatherSource.short} failed: ${e.message})")
            } catch (e2: CancellationException) {
                throw e2
            } catch (e2: Exception) {
                _error.value = e2.message ?: "Weather unavailable"
                EventLog.log("Weather", "Open-Meteo fallback failed: ${e2.message}")
                return
            }
        }
        _state.value = clean(primary)
        _error.value = null
        try {
            Prefs.putCache("weather_obj", toJson(primary).toString())
        } catch (e: Exception) {
            EventLog.log("Weather", "Could not save the forecast for next start: ${e.message}")
        }
    }

    // ---------------------------------------------------------------- Open-Meteo

    private suspend fun fetchOpenMeteo(s: AppSettings, lat: Double, lon: Double, now: Long): Weather {
        val unit = if (s.fahrenheit) "&temperature_unit=fahrenheit&wind_speed_unit=mph&precipitation_unit=inch" else "&wind_speed_unit=kmh"
        val url = SCHEME + FORECAST_HOST + "/v1/forecast" +
            "?latitude=" + fmt(lat) + "&longitude=" + fmt(lon) +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m,is_day" +
            "&hourly=temperature_2m,weather_code,precipitation_probability,precipitation,is_day" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,precipitation_sum," +
            "uv_index_max,wind_speed_10m_max,sunrise,sunset" +
            "&timezone=auto&forecast_days=10" + unit
        val body = NetUtil.httpGet(url)
        val w = parse(JSONObject(body), s.fahrenheit, now)
        // A failed save (storage full) must not throw away the forecast that just arrived.
        try {
            Prefs.putCache("weather", JSONObject().put("src", "om").put("body", body).put("f", s.fahrenheit).put("t", now).toString())
        } catch (e: Exception) {
            EventLog.log("Weather", "Could not save the Open-Meteo reply: ${e.message}")
        }
        return w
    }

    // ---------------------------------------------------------------- National Weather Service

    private suspend fun fetchNws(s: AppSettings, lat: Double, lon: Double, now: Long): Weather {
        val headers = mapOf("User-Agent" to UA, "Accept" to "application/geo+json")
        val point = String.format(Locale.US, "%.4f,%.4f", lat, lon)
        val points = JSONObject(NetUtil.httpGet(SCHEME + NWS_HOST + "/points/" + point, headers))
        val props = points.getJSONObject("properties")
        val hourlyUrl = props.getString("forecastHourly")
        val dailyUrl = props.getString("forecast")
        val units = if (s.fahrenheit) "us" else "si"
        val hourly = JSONObject(NetUtil.httpGet(hourlyUrl + "?units=" + units, headers)).getJSONObject("properties").getJSONArray("periods")
        val daily = JSONObject(NetUtil.httpGet(dailyUrl + "?units=" + units, headers)).getJSONObject("properties").getJSONArray("periods")
        val zone = ZoneId.systemDefault()

        val hours = mutableListOf<HourForecast>()
        val humidity = hourly.optJSONObject(0)?.optJSONObject("relativeHumidity")?.optInt("value", 0) ?: 0
        for (i in 0 until hourly.length()) {
            val p = hourly.getJSONObject(i)
            val t = OffsetDateTime.parse(p.getString("startTime")).atZoneSameInstant(zone).toLocalDateTime()
            val pct = p.optJSONObject("probabilityOfPrecipitation")?.let { if (it.isNull("value")) 0 else it.optInt("value") } ?: 0
            // The middle of the hour decides: the hour of sunset shows the sun only if most of it is still light.
            val day = SunCalc.isDaylight(t.plusMinutes(30), lat, lon) ?: p.optBoolean("isDaytime", true)
            hours += HourForecast(t, nwsCode(p.optString("shortForecast")), p.optDouble("temperature"), pct, day, -1.0)
            if (hours.size >= MAX_HOURS) break
        }
        // Daily periods come as day / night pairs ("Tonight" first in the evening).
        val byDate = linkedMapOf<LocalDate, MutableList<JSONObject>>()
        for (i in 0 until daily.length()) {
            val p = daily.getJSONObject(i)
            val d = OffsetDateTime.parse(p.getString("startTime")).atZoneSameInstant(zone).toLocalDate()
            byDate.getOrPut(d) { mutableListOf() } += p
        }
        val days = byDate.map { (d, ps) ->
            val day = ps.firstOrNull { it.optBoolean("isDaytime") }
            val night = ps.firstOrNull { !it.optBoolean("isDaytime") }
            val main = day ?: night!!
            val pct = ps.maxOf { p -> p.optJSONObject("probabilityOfPrecipitation")?.let { if (it.isNull("value")) 0 else it.optInt("value") } ?: 0 }
            // Today after dark only has "Tonight": use the hourly temperatures still to come for the high.
            val hoursToday = hours.filter { it.time.toLocalDate() == d }.map { it.temp }
            val max = day?.optDouble("temperature") ?: hoursToday.maxOrNull() ?: main.optDouble("temperature")
            val min = night?.optDouble("temperature") ?: hoursToday.minOrNull() ?: main.optDouble("temperature")
            DayForecast(d, nwsCode(main.optString("shortForecast")), max, min, pct, -1.0)
        }
        val first = hours.firstOrNull()
        val windText = hourly.optJSONObject(0)?.optString("windSpeed").orEmpty()
        val wind = Regex("""\d+""").findAll(windText).map { it.value.toDouble() }.maxOrNull() ?: 0.0
        // NWS has no sunrise/sunset: take them from today's zmanim when loaded, otherwise calculate
        // them on the tablet (before, they stayed empty until the next refresh after the zmanim).
        val today = LocalDate.now()
        val z = DailyZmanim.state.value.day?.takeIf { it.date == today }
        return Weather(
            temp = first?.temp ?: 0.0,
            feelsLike = first?.temp ?: 0.0,
            code = first?.code ?: 3,
            isDay = SunCalc.isDaylight(LocalDateTime.now(), lat, lon) ?: first?.isDay ?: true,
            wind = wind,
            humidity = humidity,
            hours = hours,
            days = days,
            sunrise = z?.entries?.firstOrNull { it.key == "netz" }?.time ?: SunCalc.sunrise(today, lat, lon),
            sunset = z?.entries?.firstOrNull { it.key == "shkiah" }?.time ?: SunCalc.sunset(today, lat, lon),
            fahrenheit = s.fahrenheit,
            fetchedAt = now,
            condText = hourly.optJSONObject(0)?.optString("shortForecast").orEmpty(),
            source = "US National Weather Service",
        )
    }

    /** NWS short forecast text ("Chance Light Rain", "Mostly Sunny") -> WMO weather code. */
    private fun nwsCode(text: String): Int {
        val t = text.lowercase(Locale.US)
        return when {
            "thunder" in t -> 95
            "freezing" in t || "sleet" in t -> 66
            "snow" in t || "flurr" in t -> if ("light" in t || "chance" in t) 71 else 73
            "drizzle" in t -> 53
            "showers" in t -> if ("heavy" in t) 82 else 80
            "rain" in t -> when {
                "heavy" in t -> 65
                "light" in t || "chance" in t || "slight" in t -> 61
                else -> 63
            }
            "fog" in t || "haze" in t || "smoke" in t -> 45
            "mostly cloudy" in t || "considerable cloud" in t -> 3
            "partly" in t -> 2
            "mostly sunny" in t || "mostly clear" in t -> 1
            "cloudy" in t || "overcast" in t -> 3
            "sunny" in t || "clear" in t || "fair" in t -> 0
            else -> 2
        }
    }

    // ---------------------------------------------------------------- Google Weather API

    private suspend fun fetchGoogle(s: AppSettings, lat: Double, lon: Double, now: Long): Weather {
        val base = SCHEME + GOOGLE_HOST + "/v1"
        val q = "key=" + URLEncoder.encode(s.googleWeatherKey.trim(), "UTF-8") +
            "&location.latitude=" + fmt(lat) + "&location.longitude=" + fmt(lon) +
            "&unitsSystem=" + (if (s.fahrenheit) "IMPERIAL" else "METRIC")
        val zone = ZoneId.systemDefault()
        fun local(ts: String?): LocalDateTime? =
            try { if (ts.isNullOrBlank()) null else Instant.parse(ts).atZone(zone).toLocalDateTime() } catch (_: Exception) { null }

        val cur = JSONObject(NetUtil.httpGet(base + "/currentConditions:lookup?" + q))
        // 24 hours (one page = one billable call). 3 calls per refresh, every 20 minutes, is about
        // 6,500 calls a month: inside the 10,000 free.
        val hours = mutableListOf<HourForecast>()
        val ho = JSONObject(NetUtil.httpGet(base + "/forecast/hours:lookup?" + q + "&hours=24&pageSize=24"))
        val arr = ho.optJSONArray("forecastHours") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val h = arr.getJSONObject(i)
            val t = local(h.optJSONObject("interval")?.optString("startTime")) ?: continue
            val pr = h.optJSONObject("precipitation")
            hours += HourForecast(
                t, googleCode(h.optJSONObject("weatherCondition")?.optString("type").orEmpty()),
                h.optJSONObject("temperature")?.optDouble("degrees") ?: 0.0,
                pr?.optJSONObject("probability")?.optInt("percent", 0) ?: 0,
                h.optBoolean("isDaytime", true),
                pr?.optJSONObject("qpf")?.optDouble("quantity", 0.0) ?: 0.0,
            )
        }
        val dObj = JSONObject(NetUtil.httpGet(base + "/forecast/days:lookup?" + q + "&days=10&pageSize=10"))
        val dArr = dObj.optJSONArray("forecastDays") ?: JSONArray()
        val days = mutableListOf<DayForecast>()
        for (i in 0 until dArr.length()) {
            val d = dArr.getJSONObject(i)
            val dd = d.optJSONObject("displayDate") ?: continue
            val date = LocalDate.of(dd.optInt("year"), dd.optInt("month"), dd.optInt("day"))
            val dayPart = d.optJSONObject("daytimeForecast")
            val nightPart = d.optJSONObject("nighttimeForecast")
            val sun = d.optJSONObject("sunEvents")
            days += DayForecast(
                date = date,
                code = googleCode((dayPart ?: nightPart)?.optJSONObject("weatherCondition")?.optString("type").orEmpty()),
                max = d.optJSONObject("maxTemperature")?.optDouble("degrees") ?: 0.0,
                min = d.optJSONObject("minTemperature")?.optDouble("degrees") ?: 0.0,
                precipPct = maxOf(gPct(dayPart), gPct(nightPart)),
                precipAmount = gQpf(dayPart) + gQpf(nightPart),
                uvMax = (dayPart?.optInt("uvIndex", 0) ?: 0).toDouble(),
                windMax = dayPart?.optJSONObject("wind")?.optJSONObject("gust")?.optDouble("value", 0.0) ?: 0.0,
                sunrise = local(sun?.optString("sunriseTime")),
                sunset = local(sun?.optString("sunsetTime")),
            )
        }
        val today = days.firstOrNull { it.date == LocalDate.now() }
        return Weather(
            temp = cur.optJSONObject("temperature")?.optDouble("degrees") ?: 0.0,
            feelsLike = cur.optJSONObject("feelsLikeTemperature")?.optDouble("degrees") ?: 0.0,
            code = googleCode(cur.optJSONObject("weatherCondition")?.optString("type").orEmpty()),
            isDay = cur.optBoolean("isDaytime", true),
            wind = cur.optJSONObject("wind")?.optJSONObject("speed")?.optDouble("value", 0.0) ?: 0.0,
            humidity = cur.optInt("relativeHumidity", 0),
            hours = hours,
            days = days,
            sunrise = today?.sunrise,
            sunset = today?.sunset,
            fahrenheit = s.fahrenheit,
            fetchedAt = now,
            condText = cur.optJSONObject("weatherCondition")?.optJSONObject("description")?.optString("text").orEmpty(),
            source = "Google",
        )
    }

    private fun gPct(p: JSONObject?): Int = p?.optJSONObject("precipitation")?.optJSONObject("probability")?.optInt("percent", 0) ?: 0

    private fun gQpf(p: JSONObject?): Double = p?.optJSONObject("precipitation")?.optJSONObject("qpf")?.optDouble("quantity", 0.0) ?: 0.0

    /** Google condition type ("MOSTLY_CLOUDY", "LIGHT_RAIN"...) -> WMO weather code. */
    private fun googleCode(type: String): Int {
        val t = type.uppercase(Locale.US)
        return when {
            "THUNDER" in t -> 95
            "HAIL" in t -> 96
            "FREEZING" in t || "SLEET" in t || "ICE" in t -> 66
            "SNOW" in t -> if ("LIGHT" in t || "CHANCE" in t || "SCATTERED" in t) 71 else if ("HEAVY" in t) 75 else 73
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

    // ---------------------------------------------------------------- shared clean-up

    private fun isWet(code: Int) = code in 51..67 || code in 71..86 || code in 95..99

    /**
     * Is it light now, by the forecast's own sunrise and sunset for today? When those aren't today's (an old saved
     * forecast, a source without them), the source's own answer stays.
     */
    private fun dayNow(w: Weather): Boolean {
        val rise = w.sunrise ?: return w.isDay
        val set = w.sunset ?: return w.isDay
        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        if (rise.toLocalDate() != today || set.toLocalDate() != today) return w.isDay
        return !now.isBefore(rise) && now.isBefore(set)
    }

    /**
     * Weather models often mark a whole day (or hour) as "rain" for a trace that never reaches the
     * ground. A rain/snow icon is kept only when [rainWorthShowing]; otherwise it becomes cloudy.
     * "Now" is checked against the next two hours, and today against the hours still to come.
     * Day or night for "now" is checked against today's sunrise and sunset ([dayNow]).
     */
    private fun clean(w: Weather): Weather {
        val hours = w.hours.map { h -> if (isWet(h.code) && !rainWorthShowing(h.precipPct, h.precipAmount, w.fahrenheit)) h.copy(code = 3) else h }
        val wh = w.copy(hours = hours)
        val days = w.days.map { d ->
            val today = d.date == LocalDate.now()
            val pct = if (today) rainChanceAhead(wh, 24) else d.precipPct
            val amt = if (today) rainAmountAhead(wh, 24) else d.precipAmount
            if (isWet(d.code) && !rainWorthShowing(pct, amt, w.fahrenheit)) d.copy(code = 3) else d
        }
        val nowPct = rainChanceAhead(wh, 2)
        val nowAmt = rainAmountAhead(wh, 2)
        val code = if (isWet(w.code) && !rainWorthShowing(nowPct, nowAmt, w.fahrenheit)) 3 else w.code
        return w.copy(hours = hours, days = days, code = code, isDay = dayNow(w), condText = if (code != w.code) "" else w.condText)
    }

    suspend fun search(query: String): List<Place> {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val body = NetUtil.httpGet(SCHEME + GEO_HOST + "/v1/search?name=" + q + "&count=8&language=en&format=json")
        val arr = JSONObject(body).optJSONArray("results") ?: return emptyList()
        val out = mutableListOf<Place>()
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            val detail = listOf(r.optString("admin1"), r.optString("country"))
                .filter { it.isNotBlank() }.joinToString(", ")
            out += Place(r.optString("name"), detail, r.optDouble("latitude"), r.optDouble("longitude"))
        }
        return out
    }

    /**
     * Chance of rain from now through the next [hours] hours. The daily "max probability" counts
     * hours that already passed (and is often high for a trace that never reaches the ground),
     * which is why the card used to show 100% on a dry day.
     */
    fun rainChanceAhead(w: Weather, hours: Int = 12): Int {
        val from = LocalDateTime.now().withMinute(0).withSecond(0).withNano(0)
        return w.hours.filter { !it.time.isBefore(from) }.take(hours).maxOfOrNull { it.precipPct } ?: 0
    }

    /** Expected rain or snow amount over the next [hours] hours; -1 when the source doesn't give amounts. */
    fun rainAmountAhead(w: Weather, hours: Int = 12): Double {
        val from = LocalDateTime.now().withMinute(0).withSecond(0).withNano(0)
        val hs = w.hours.filter { !it.time.isBefore(from) }.take(hours)
        if (hs.isNotEmpty() && hs.all { it.precipAmount < 0 }) return -1.0
        return hs.sumOf { it.precipAmount.coerceAtLeast(0.0) }
    }

    /**
     * True when rain is worth mentioning: a real chance and a measurable amount. Sources without
     * amounts (the National Weather Service) need a 40% chance instead.
     */
    fun rainWorthShowing(pct: Int, amount: Double, fahrenheit: Boolean): Boolean =
        if (amount < 0) pct >= 40 else pct >= 30 && amount >= (if (fahrenheit) 0.01 else 0.2)

    /** "0.12 in" / "3.1 mm", or "" when the source gives no amounts. */
    fun amountText(v: Double, fahrenheit: Boolean): String = when {
        v < 0 -> ""
        fahrenheit -> String.format(Locale.US, "%.2f in", v)
        else -> String.format(Locale.US, "%.1f mm", v)
    }

    private fun fmt(v: Double) = String.format(Locale.US, "%.4f", v)

    private fun parseTime(s: String?): LocalDateTime? =
        try { if (s.isNullOrBlank() || s == "null") null else LocalDateTime.parse(s) } catch (_: Exception) { null }

    private fun dbl(a: JSONArray?, i: Int): Double {
        if (a == null || a.isNull(i)) return 0.0
        val v = a.optDouble(i, 0.0)
        return if (v.isNaN()) 0.0 else v
    }

    private fun int(a: JSONArray?, i: Int): Int = if (a == null || a.isNull(i)) 0 else a.optInt(i, 0)

    private fun parse(o: JSONObject, fahrenheit: Boolean, fetchedAt: Long): Weather {
        val c = o.getJSONObject("current")
        val d = o.getJSONObject("daily")
        val times = d.getJSONArray("time")
        val codes = d.getJSONArray("weather_code")
        val maxes = d.getJSONArray("temperature_2m_max")
        val mins = d.getJSONArray("temperature_2m_min")
        val precip = d.optJSONArray("precipitation_probability_max")
        val precipSum = d.optJSONArray("precipitation_sum")
        val uv = d.optJSONArray("uv_index_max")
        val windMax = d.optJSONArray("wind_speed_10m_max")
        val sunrises = d.optJSONArray("sunrise")
        val sunsets = d.optJSONArray("sunset")
        val days = mutableListOf<DayForecast>()
        for (i in 0 until times.length()) {
            days += DayForecast(
                date = LocalDate.parse(times.getString(i)),
                code = codes.optInt(i),
                max = maxes.optDouble(i),
                min = mins.optDouble(i),
                precipPct = int(precip, i),
                precipAmount = dbl(precipSum, i),
                uvMax = dbl(uv, i),
                windMax = dbl(windMax, i),
                sunrise = parseTime(sunrises?.optString(i)),
                sunset = parseTime(sunsets?.optString(i)),
            )
        }

        val hours = mutableListOf<HourForecast>()
        val h = o.optJSONObject("hourly")
        if (h != null) {
            val hTimes = h.optJSONArray("time")
            val hTemps = h.optJSONArray("temperature_2m")
            val hCodes = h.optJSONArray("weather_code")
            val hPrecip = h.optJSONArray("precipitation_probability")
            val hAmount = h.optJSONArray("precipitation")
            val hDay = h.optJSONArray("is_day")
            val nowHour = parseTime(c.optString("time"))?.withMinute(0)?.withSecond(0)
            if (hTimes != null && hTemps != null && hCodes != null) {
                for (i in 0 until hTimes.length()) {
                    val t = parseTime(hTimes.optString(i)) ?: continue
                    if (nowHour != null && t.isBefore(nowHour)) continue
                    hours += HourForecast(
                        time = t,
                        code = hCodes.optInt(i),
                        temp = hTemps.optDouble(i),
                        precipPct = int(hPrecip, i),
                        isDay = (hDay?.optInt(i, 1) ?: 1) == 1,
                        precipAmount = dbl(hAmount, i),
                    )
                    if (hours.size >= MAX_HOURS) break
                }
            }
        }

        return Weather(
            temp = c.optDouble("temperature_2m"),
            feelsLike = c.optDouble("apparent_temperature"),
            code = c.optInt("weather_code"),
            isDay = c.optInt("is_day", 1) == 1,
            wind = c.optDouble("wind_speed_10m"),
            humidity = c.optInt("relative_humidity_2m"),
            hours = hours,
            days = days,
            sunrise = parseTime(sunrises?.optString(0)),
            sunset = parseTime(sunsets?.optString(0)),
            fahrenheit = fahrenheit,
            fetchedAt = fetchedAt,
        )
    }

    // ---------------------------------------------------------------- saved copy (any source)

    /** JSON can't hold NaN (a missing temperature); store 0 instead of failing the whole save. */
    private fun num(v: Double): Double = if (v.isNaN() || v.isInfinite()) 0.0 else v

    private fun toJson(w: Weather): JSONObject {
        val hours = JSONArray()
        w.hours.forEach { h ->
            hours.put(
                JSONObject().put("t", h.time.toString()).put("c", h.code).put("tp", num(h.temp))
                    .put("p", h.precipPct).put("d", h.isDay).put("a", num(h.precipAmount))
            )
        }
        val days = JSONArray()
        w.days.forEach { d ->
            days.put(
                JSONObject().put("dt", d.date.toString()).put("c", d.code).put("mx", num(d.max)).put("mn", num(d.min))
                    .put("p", d.precipPct).put("a", num(d.precipAmount)).put("uv", num(d.uvMax)).put("w", num(d.windMax))
                    .put("sr", d.sunrise?.toString() ?: "").put("ss", d.sunset?.toString() ?: "")
            )
        }
        return JSONObject()
            .put("temp", num(w.temp)).put("feels", num(w.feelsLike)).put("code", w.code).put("isDay", w.isDay)
            .put("wind", num(w.wind)).put("hum", w.humidity)
            .put("sr", w.sunrise?.toString() ?: "").put("ss", w.sunset?.toString() ?: "")
            .put("f", w.fahrenheit).put("at", w.fetchedAt).put("cond", w.condText).put("src", w.source)
            .put("hours", hours).put("days", days)
    }

    private fun fromJson(o: JSONObject): Weather {
        val ha = o.optJSONArray("hours") ?: JSONArray()
        val hours = (0 until ha.length()).mapNotNull { i ->
            val h = ha.optJSONObject(i) ?: return@mapNotNull null
            val t = parseTime(h.optString("t")) ?: return@mapNotNull null
            HourForecast(t, h.optInt("c"), h.optDouble("tp", 0.0), h.optInt("p"), h.optBoolean("d", true), h.optDouble("a", 0.0))
        }
        val da = o.optJSONArray("days") ?: JSONArray()
        val days = (0 until da.length()).mapNotNull { i ->
            val d = da.optJSONObject(i) ?: return@mapNotNull null
            val date = try { LocalDate.parse(d.optString("dt")) } catch (_: Exception) { null } ?: return@mapNotNull null
            DayForecast(
                date, d.optInt("c"), d.optDouble("mx", 0.0), d.optDouble("mn", 0.0), d.optInt("p"),
                d.optDouble("a", 0.0), d.optDouble("uv", 0.0), d.optDouble("w", 0.0),
                parseTime(d.optString("sr")), parseTime(d.optString("ss")),
            )
        }
        return Weather(
            temp = o.optDouble("temp", 0.0),
            feelsLike = o.optDouble("feels", 0.0),
            code = o.optInt("code", 3),
            isDay = o.optBoolean("isDay", true),
            wind = o.optDouble("wind", 0.0),
            humidity = o.optInt("hum", 0),
            hours = hours,
            days = days,
            sunrise = parseTime(o.optString("sr")),
            sunset = parseTime(o.optString("ss")),
            fahrenheit = o.optBoolean("f", true),
            fetchedAt = o.optLong("at", 0L),
            condText = o.optString("cond"),
            source = o.optString("src", "Open-Meteo"),
        )
    }

    /** WMO weather code -> emoji + short description. */
    fun describe(code: Int, isDay: Boolean = true): Pair<String, String> = when (code) {
        0 -> (if (isDay) "\u2600\uFE0F" else "\uD83C\uDF19") to "Clear"
        1 -> (if (isDay) "\uD83C\uDF24\uFE0F" else "\uD83C\uDF19") to "Mostly clear"
        2 -> (if (isDay) "\u26C5" else "\u2601\uFE0F") to "Partly cloudy"
        3 -> "\u2601\uFE0F" to "Cloudy"
        45, 48 -> "\uD83C\uDF2B\uFE0F" to "Fog"
        51, 53, 55 -> "\uD83C\uDF26\uFE0F" to "Drizzle"
        56, 57 -> "\uD83C\uDF27\uFE0F" to "Freezing drizzle"
        61 -> "\uD83C\uDF27\uFE0F" to "Light rain"
        63 -> "\uD83C\uDF27\uFE0F" to "Rain"
        65 -> "\uD83C\uDF27\uFE0F" to "Heavy rain"
        66, 67 -> "\uD83C\uDF27\uFE0F" to "Freezing rain"
        71 -> "\uD83C\uDF28\uFE0F" to "Light snow"
        73 -> "\uD83C\uDF28\uFE0F" to "Snow"
        75 -> "\u2744\uFE0F" to "Heavy snow"
        77 -> "\uD83C\uDF28\uFE0F" to "Snow grains"
        80, 81 -> "\uD83C\uDF26\uFE0F" to "Showers"
        82 -> "\u26C8\uFE0F" to "Heavy showers"
        85, 86 -> "\uD83C\uDF28\uFE0F" to "Snow showers"
        95 -> "\u26C8\uFE0F" to "Thunderstorm"
        96, 99 -> "\u26C8\uFE0F" to "Thunderstorm, hail"
        else -> "\uD83C\uDF21\uFE0F" to "\u2014"
    }
}
