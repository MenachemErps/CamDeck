package app.camdeck.info

import android.icu.util.HebrewCalendar
import app.camdeck.data.AppSettings
import app.camdeck.data.Prefs
import app.camdeck.util.EventLog
import app.camdeck.util.NetUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import android.icu.util.Calendar as IcuCalendar

/** Hebrew dates, computed offline with Android's built-in ICU HebrewCalendar. */
object HebrewDate {
    private val months = arrayOf(
        "Tishrei", "Cheshvan", "Kislev", "Teves", "Shevat", "Adar I", "Adar",
        "Nisan", "Iyar", "Sivan", "Tammuz", "Av", "Elul"
    )
    private val monthsHe = arrayOf(
        "\u05EA\u05E9\u05E8\u05D9", "\u05D7\u05E9\u05D5\u05DF", "\u05DB\u05E1\u05DC\u05D5", "\u05D8\u05D1\u05EA",
        "\u05E9\u05D1\u05D8", "\u05D0\u05D3\u05E8 \u05D0\u05F3", "\u05D0\u05D3\u05E8", "\u05E0\u05D9\u05E1\u05DF",
        "\u05D0\u05D9\u05D9\u05E8", "\u05E1\u05D9\u05D5\u05DF", "\u05EA\u05DE\u05D5\u05D6", "\u05D0\u05D1", "\u05D0\u05DC\u05D5\u05DC"
    )
    private const val ADAR_II_HE = "\u05D0\u05D3\u05E8 \u05D1\u05F3"

    data class Parts(val day: Int, val month: Int, val year: Int, val monthName: String, val monthHe: String)

    fun parts(millis: Long, afterSunset: Boolean = false): Parts {
        val hc = HebrewCalendar()
        hc.timeInMillis = millis
        if (afterSunset) hc.add(IcuCalendar.DAY_OF_MONTH, 1)
        val year = hc.get(IcuCalendar.YEAR)
        val month = hc.get(IcuCalendar.MONTH)
        val day = hc.get(IcuCalendar.DAY_OF_MONTH)
        val leap = ((7 * year + 1) % 19) < 7
        val name = if (month == 6 && leap) "Adar II" else months.getOrElse(month) { "" }
        val he = if (month == 6 && leap) ADAR_II_HE else monthsHe.getOrElse(month) { "" }
        return Parts(day, month, year, name, he)
    }

    /** Hebrew date for the daytime of a civil date. */
    fun partsOf(date: LocalDate): Parts =
        parts(date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())

    /**
     * The month to use in [year] for a date that is in [month] (ICU numbering) of some other year.
     * Adar I only exists in leap years, so in a plain year it falls back to Adar (6). Adar (6) stays 6:
     * it is Adar II in a leap year, which is where a date in Adar of a plain year moves to.
     */
    fun monthIn(year: Int, month: Int): Int = if (month == 5 && ((7 * year + 1) % 19) >= 7) 6 else month

    /**
     * The civil date of Hebrew day [day] of [month] (ICU numbering) in Hebrew [year], or null when that
     * date does not exist that year (30 Cheshvan, 30 Kislev and a missing Adar I). Computed offline.
     */
    fun civilDate(year: Int, month: Int, day: Int): LocalDate? {
        return try {
            val hc = HebrewCalendar()
            hc.clear()
            hc.set(IcuCalendar.YEAR, year)
            hc.set(IcuCalendar.MONTH, month)
            hc.set(IcuCalendar.DAY_OF_MONTH, day)
            hc.set(IcuCalendar.HOUR_OF_DAY, 12)
            val millis = hc.timeInMillis
            // A date that doesn't exist rolls into a neighbouring month; reading it back catches that.
            val check = HebrewCalendar()
            check.timeInMillis = millis
            if (check.get(IcuCalendar.YEAR) != year || check.get(IcuCalendar.MONTH) != month || check.get(IcuCalendar.DAY_OF_MONTH) != day) return null
            java.time.Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate()
        } catch (_: Exception) {
            null
        }
    }

    /** "16 Kislev 5785", or the same in Hebrew letters, from the parts of a Hebrew date. */
    fun label(day: Int, month: Int, year: Int, hebrew: Boolean): String {
        val leap = ((7 * year + 1) % 19) < 7
        return if (hebrew) {
            val he = if (month == 6 && leap) ADAR_II_HE else monthsHe.getOrElse(month) { "" }
            "${letters(day)} $he ${letters(year)}"
        } else {
            val name = if (month == 6 && leap) "Adar II" else months.getOrElse(month) { "" }
            "$day $name $year"
        }
    }

    /**
     * Today's Hebrew date for the clock. [rolled] = the evening part: after shkiah (or tzeis)
     * the Hebrew date is already the next day; [nightLabel] then says so ("ליל" / "Night of").
     */
    fun clockText(millis: Long, rolled: Boolean, hebrew: Boolean, nightLabel: Boolean): String {
        val base = if (hebrew) formatHebrew(millis, rolled) else format(millis, rolled)
        if (!rolled || !nightLabel) return base
        return if (hebrew) "\u05DC\u05D9\u05DC $base" else "Night of $base"
    }

    /** "16 Kislev 5787" */
    fun format(millis: Long, afterSunset: Boolean): String {
        val p = parts(millis, afterSunset)
        return "${p.day} ${p.monthName} ${p.year}"
    }

    /** "ט״ז כסלו תשפ״ז" */
    fun formatHebrew(millis: Long, afterSunset: Boolean): String {
        val p = parts(millis, afterSunset)
        return "${letters(p.day)} ${p.monthHe} ${letters(p.year)}"
    }

    /**
     * A number in Hebrew letters with geresh/gershayim. Thousands are dropped, as is usual for
     * years (5787 -> תשפ״ז). 15 and 16 are written ט״ו and ט״ז.
     */
    fun letters(n0: Int): String {
        var n = n0 % 1000
        if (n <= 0) return ""
        val ones = arrayOf("", "\u05D0", "\u05D1", "\u05D2", "\u05D3", "\u05D4", "\u05D5", "\u05D6", "\u05D7", "\u05D8")
        val tens = arrayOf("", "\u05D9", "\u05DB", "\u05DC", "\u05DE", "\u05E0", "\u05E1", "\u05E2", "\u05E4", "\u05E6")
        val sb = StringBuilder()
        for ((v, l) in listOf(400 to "\u05EA", 300 to "\u05E9", 200 to "\u05E8", 100 to "\u05E7")) {
            while (n >= v) { sb.append(l); n -= v }
        }
        when (n) {
            15 -> sb.append("\u05D8\u05D5")
            16 -> sb.append("\u05D8\u05D6")
            else -> { sb.append(tens[n / 10]); sb.append(ones[n % 10]) }
        }
        val s = sb.toString()
        return if (s.length == 1) s + "\u05F3" else s.dropLast(1) + "\u05F4" + s.last()
    }

    /** Day of month 1..30 in Hebrew letters. */
    fun gematria(n: Int): String = letters(n)

    /** Header text for a civil month, e.g. "Kislev \u2013 Teves 5787". */
    fun monthRange(ym: YearMonth): String {
        val a = partsOf(ym.atDay(1))
        val b = partsOf(ym.atEndOfMonth())
        return when {
            a.monthName == b.monthName && a.year == b.year -> "${a.monthName} ${a.year}"
            a.year == b.year -> "${a.monthName} \u2013 ${b.monthName} ${b.year}"
            else -> "${a.monthName} ${a.year} \u2013 ${b.monthName} ${b.year}"
        }
    }

    /** Same in Hebrew: "כסלו – טבת תשפ״ז". */
    fun monthRangeHebrew(ym: YearMonth): String {
        val a = partsOf(ym.atDay(1))
        val b = partsOf(ym.atEndOfMonth())
        return when {
            a.monthHe == b.monthHe && a.year == b.year -> "${a.monthHe} ${letters(a.year)}"
            a.year == b.year -> "${a.monthHe} \u2013 ${b.monthHe} ${letters(b.year)}"
            else -> "${a.monthHe} ${letters(a.year)} \u2013 ${b.monthHe} ${letters(b.year)}"
        }
    }
}

private val HEBCAL_HOST = listOf("www", "hebcal", "com").joinToString(".")

/** Israel uses a different holiday and parsha schedule. */
fun inIsrael(lat: Double, lon: Double) = lat in 29.4..33.4 && lon in 34.2..35.95

/** One Hebcal calendar entry. [hebrew] is Hebcal's Hebrew title (blank if none). */
data class HolidayItem(
    val date: LocalDate,
    val title: String,
    val category: String,
    val major: Boolean,
    val hebrew: String = "",
    val time: java.time.LocalDateTime? = null,   // candle lighting / havdalah time
)

/**
 * Holidays, Rosh Chodesh, candle lighting, havdalah and parsha for a whole month, from Hebcal
 * (free, nonprofit, no ads, CC BY 4.0). Location-based: candle times use the weather location.
 * This is also where the weekly "Candle lighting" and "Shabbos/Yom Tov ends" zmanim come from.
 */
object HebcalMonth {
    private val _data = MutableStateFlow<Map<String, List<HolidayItem>>>(emptyMap())
    val data: StateFlow<Map<String, List<HolidayItem>>> = _data
    private val fetchedAt = ConcurrentHashMap<String, Long>()

    /**
     * For each month on screen, the place and candle minutes it was loaded for (the same key as the download and disk
     * cache). Guarded by `this`. Before, the screen was keyed by month only, so after the location or candle minutes
     * changed the old place's candle and havdalah times stayed up until a download succeeded (for good when offline).
     */
    private val shownKey = HashMap<String, String>()

    suspend fun load(ym: YearMonth, s: AppSettings) {
        val lat = s.weatherLat ?: return
        val lon = s.weatherLon ?: return
        val key = "$ym@${String.format(Locale.US, "%.2f,%.2f", lat, lon)}/${s.candleMinutes}"
        val monthKey = ym.toString()
        if (synchronized(this) { shownKey[monthKey] } != key) {
            // First load of this month, or the settings changed: show the saved copy for these settings, or nothing
            // until the download arrives, rather than times for somewhere else.
            val cached = Prefs.getCache("hebcal_$key")?.let { raw ->
                try { parse(JSONObject(raw)) } catch (_: Exception) { null }
            }
            synchronized(this) {
                shownKey[monthKey] = key
                _data.value = if (cached != null) _data.value + (monthKey to cached) else _data.value - monthKey
            }
        }
        val last = fetchedAt[key]
        if (last != null && System.currentTimeMillis() - last < 12 * 3600_000L) return
        val url = "https://" + HEBCAL_HOST + "/hebcal?v=1&cfg=json&maj=on&min=on&mod=on&nx=on&mf=on&ss=on&s=on&c=on&M=on" +
            "&b=${s.candleMinutes}&year=${ym.year}&month=${ym.monthValue}" +
            "&geo=pos&latitude=${String.format(Locale.US, "%.4f", lat)}&longitude=${String.format(Locale.US, "%.4f", lon)}" +
            "&tzid=${TimeZone.getDefault().id}&i=${if (inIsrael(lat, lon)) "on" else "off"}"
        try {
            val body = NetUtil.httpGet(url)
            val items = parse(JSONObject(body))
            // Only show it if the settings haven't moved on while it downloaded; it is still saved for next time.
            synchronized(this) {
                if (shownKey[monthKey] == key) _data.value = _data.value + (monthKey to items)
            }
            fetchedAt[key] = System.currentTimeMillis()
            Prefs.putCache("hebcal_$key", body)
        } catch (e: CancellationException) {
            // The loop that asked was stopped (Settings opened, location changed): not a failed download. Before, this
            // was logged as "Hebcal month ... failed" every time Settings was opened during a download.
            throw e
        } catch (e: Exception) {
            EventLog.log("Calendar", "Hebcal month $ym failed: ${e.message}")
        }
    }

    private fun parse(o: JSONObject): List<HolidayItem> {
        val arr = o.optJSONArray("items") ?: return emptyList()
        val out = mutableListOf<HolidayItem>()
        for (i in 0 until arr.length()) {
            val it = arr.optJSONObject(i) ?: continue
            val dateStr = it.optString("date")
            if (dateStr.length < 10) continue
            val date = try { LocalDate.parse(dateStr.substring(0, 10)) } catch (_: Exception) { continue }
            val category = it.optString("category")
            val subcat = it.optString("subcat")
            val major = category == "holiday" && (subcat == "major" || it.optBoolean("yomtov", false))
            val he = it.optString("hebrew").let { h -> if (h == "null") "" else h }
            val time = if (dateStr.contains("T")) {
                try { OffsetDateTime.parse(dateStr).atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime() } catch (_: Exception) { null }
            } else null
            out += HolidayItem(date, it.optString("title"), category, major, he, time)
        }
        return out.sortedBy { it.date }
    }
}
