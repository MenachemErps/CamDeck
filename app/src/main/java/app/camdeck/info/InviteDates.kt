package app.camdeck.info

import android.icu.util.HebrewCalendar
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan
import android.icu.util.Calendar as IcuCalendar

/**
 * Date helpers for scanned invitations.
 *
 * The vision model only copies text off the card; it never does calendar math. A printed Hebrew
 * date such as "כ״ה בכסלו תשפ״ז" is parsed here and converted with the same ICU HebrewCalendar that
 * [HebrewDate] uses everywhere else in CamDeck, so the clock, the month grid and scanned events
 * always agree.
 */
object InviteDates {

    /** A parsed Hebrew date. [month] is the ICU month index (0 = Tishrei ... 12 = Elul). */
    data class HDate(val day: Int, val month: Int, val year: Int?, val adarSpecified: Boolean = false)

    // ------------------------------------------------------------ Hebrew text helpers

    private const val GERESH = '\u05F3'
    private const val GERSHAYIM = '\u05F4'

    /** Strips niqqud, quote marks and bidi controls; turns separators into spaces. Used only for parsing. */
    fun normalize(s: String): String {
        val sb = StringBuilder()
        for (ch in s) {
            when {
                ch in '\u0591'..'\u05C7' && ch != '\u05BE' -> {}                       // niqqud, cantillation
                ch == GERESH || ch == GERSHAYIM || ch == '"' || ch == '\'' || ch == '`' ||
                    ch == '\u201C' || ch == '\u201D' || ch == '\u2018' || ch == '\u2019' || ch == '\u00B4' -> {}
                ch == '\u05BE' || ch == '-' || ch == '\u2013' || ch == '\u2014' || ch == ',' || ch == '.' ||
                    ch == '(' || ch == ')' || ch == '/' -> sb.append(' ')
                ch == '\u200F' || ch == '\u200E' || ch == '\u202A' || ch == '\u202B' || ch == '\u202C' ||
                    ch == '\u2066' || ch == '\u2067' || ch == '\u2068' || ch == '\u2069' -> {}  // bidi marks
                else -> sb.append(ch)
            }
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    private val LETTER_VALUE = mapOf(
        'א' to 1, 'ב' to 2, 'ג' to 3, 'ד' to 4, 'ה' to 5, 'ו' to 6, 'ז' to 7, 'ח' to 8, 'ט' to 9,
        'י' to 10, 'כ' to 20, 'ך' to 20, 'ל' to 30, 'מ' to 40, 'ם' to 40, 'נ' to 50, 'ן' to 50,
        'ס' to 60, 'ע' to 70, 'פ' to 80, 'ף' to 80, 'צ' to 90, 'ץ' to 90,
        'ק' to 100, 'ר' to 200, 'ש' to 300, 'ת' to 400,
    )

    private fun isHebLetter(c: Char) = c in '\u05D0'..'\u05EA'

    /** Hebrew-letter number (gematria) or plain digits. Null when it isn't a number. */
    fun numberValue(token: String): Int? {
        val t = token.trim()
        if (t.isEmpty()) return null
        if (t.all { it.isDigit() }) return t.toIntOrNull()
        if (!t.all { isHebLetter(it) }) return null
        var sum = 0
        for (c in t) sum += LETTER_VALUE[c] ?: return null
        return sum
    }

    // Longest names first so "אדר ב" wins over "אדר", "מנחם אב" over "אב".
    private val HE_MONTHS: List<Pair<String, Int>> = listOf(
        "מר חשון" to 1, "מרחשוון" to 1, "מרחשון" to 1, "חשוון" to 1, "חשון" to 1,
        "אדר ראשון" to 5, "אדר שני" to 6, "אדר א" to 5, "אדר ב" to 6,
        "מנחם אב" to 11,
        "תשרי" to 0, "כסליו" to 2, "כסלו" to 2, "טבת" to 3, "שבט" to 4, "אדר" to 6,
        "ניסן" to 7, "אייר" to 8, "איר" to 8, "סיוון" to 9, "סיון" to 9,
        "תמוז" to 10, "אב" to 11, "אלול" to 12,
    )

    private val EN_MONTHS: List<Pair<String, Int>> = listOf(
        "adar ii" to 6, "adar 2" to 6, "adar beit" to 6, "adar sheni" to 6,
        "adar i" to 5, "adar 1" to 5, "adar aleph" to 5, "adar rishon" to 5,
        "marcheshvan" to 1, "cheshvan" to 1, "heshvan" to 1, "chesvan" to 1,
        "tishrei" to 0, "tishri" to 0, "kislev" to 2, "teves" to 3, "tevet" to 3, "shevat" to 4, "shvat" to 4,
        "adar" to 6, "nissan" to 7, "nisan" to 7, "iyyar" to 8, "iyar" to 8, "sivan" to 9,
        "tammuz" to 10, "tamuz" to 10, "menachem av" to 11, "av" to 11, "elul" to 12,
    )

    /**
     * Parses a printed Hebrew date. Handles gershayim (״ ׳) and their ASCII look-alikes, niqqud,
     * the "ב" / "ל" prefixes ("בכסלו", "לחודש כסלו", "בכ״ה"), letter or digit days and years
     * ("תשפ״ז", "התשפ״ז", "5787", "תשפ"ז לפ"ק") and English transliterations ("25 Kislev 5787").
     * Returns null when no month name can be found.
     */
    fun parseHebrew(raw: String?): HDate? {
        if (raw.isNullOrBlank()) return null
        val n = normalize(raw)
        val tokens = n.split(' ').filter { it.isNotBlank() }
        if (tokens.isEmpty()) return null

        // Find the month (Hebrew first, then English).
        var monthIdx = -1
        var monthStart = -1
        var monthLen = 0
        var adarSpecified = false
        outer@ for ((name, idx) in HE_MONTHS) {
            val parts = name.split(' ')
            for (i in tokens.indices) {
                if (i + parts.size > tokens.size) break
                var ok = true
                for (k in parts.indices) {
                    var tok = tokens[i + k]
                    if (k == 0 && tok.length > parts[0].length && (tok.startsWith("ב") || tok.startsWith("ל"))) {
                        tok = tok.substring(1)
                    }
                    if (tok != parts[k]) { ok = false; break }
                }
                if (ok) {
                    monthIdx = idx; monthStart = i; monthLen = parts.size
                    adarSpecified = name.startsWith("אדר ")
                    break@outer
                }
            }
        }
        if (monthIdx < 0) {
            val lower = tokens.map { it.lowercase(Locale.US) }
            outer2@ for ((name, idx) in EN_MONTHS) {
                val parts = name.split(' ')
                for (i in lower.indices) {
                    if (i + parts.size > lower.size) break
                    if (parts.indices.all { lower[i + it] == parts[it] }) {
                        monthIdx = idx; monthStart = i; monthLen = parts.size
                        adarSpecified = name.startsWith("adar ")
                        break@outer2
                    }
                }
            }
        }
        if (monthIdx < 0) return null

        // Day: the nearest number token before the month (skipping "יום", "לחודש", "ב").
        var day: Int? = null
        var j = monthStart - 1
        while (j >= 0 && day == null) {
            // "בכ״ה" = ב + כ״ה. The only day written with a leading ב is ב׳ itself, so a longer
            // token starting with ב has the prefix stripped.
            val tok = if (tokens[j].length >= 2 && tokens[j].startsWith("ב")) tokens[j].substring(1) else tokens[j]
            val v = numberValue(tok)
            if (v != null && v in 1..30) day = v
            else if (tokens[j] !in setOf("יום", "לחודש", "חודש", "ב", "of", "the")) break
            j--
        }
        // English style: "Kislev 25 5787"
        if (day == null && monthStart + monthLen < tokens.size) {
            val v = numberValue(tokens[monthStart + monthLen])
            if (v != null && v in 1..30) day = v
        }
        val d = day ?: return null

        // Year: the first number after the month that looks like a year.
        var year: Int? = null
        for (k in monthStart + monthLen until tokens.size) {
            val t = tokens[k]
            if (t in setOf("שנת", "לפק", "לפ", "ק", "year")) continue
            // "התשפ״ז": a leading ה on a letter year means 5000 (checked first: as a plain sum it
            // would read as 792).
            val v = if (t.length >= 3 && t.startsWith("ה") && t.all { isHebLetter(it) }) {
                numberValue(t.substring(1))?.let { it + 5000 }
            } else {
                numberValue(t)
            }
            if (v != null) {
                val y = if (v < 1000) v + 5000 else v
                if (y in 5600..6200) { year = y; break }
            }
        }
        return HDate(d, monthIdx, year, adarSpecified)
    }

    fun isLeap(hebYear: Int) = ((7 * hebYear + 1) % 19) < 7

    /**
     * Civil (daytime) date of a Hebrew date, using ICU like the rest of CamDeck.
     * Adar I in a common year becomes Adar; plain "Adar" in a leap year is Adar II (ICU's ADAR),
     * which is where Purim and most simchas fall. Returns null when the day doesn't exist (for
     * example 30 Kislev in a short year).
     */
    fun toCivil(h: HDate, year: Int): LocalDate? {
        var month = h.month
        if (month == 5 && !isLeap(year)) month = 6
        return try {
            val hc = HebrewCalendar(year, month, h.day)
            val check = HebrewCalendar()
            check.timeInMillis = hc.timeInMillis
            if (check.get(IcuCalendar.DAY_OF_MONTH) != h.day || check.get(IcuCalendar.MONTH) != month) return null
            val local = Instant.ofEpochMilli(hc.timeInMillis).atZone(ZoneId.systemDefault()).toLocalDate()
            // Guard against a time-zone shift landing on the day before.
            if (HebrewDate.partsOf(local).day == h.day) local else local.plusDays(1)
        } catch (_: Exception) {
            null
        }
    }

    /** Current Hebrew year (daytime count, like [HebrewDate.partsOf]). */
    fun hebrewYearOf(date: LocalDate): Int = HebrewDate.partsOf(date).year

    /** When no year is printed: the next time this Hebrew date comes, counting today. */
    fun upcoming(h: HDate, today: LocalDate): LocalDate? {
        val y = hebrewYearOf(today)
        for (yy in listOf(y, y + 1, y + 2)) {
            val d = toCivil(h, yy) ?: continue
            if (!d.isBefore(today)) return d
        }
        return null
    }

    // ------------------------------------------------------------ weekdays

    /**
     * Weekday from text: Hebrew ("יום ג׳", "שלישי", "שבת", "מוצאי שבת", "מוצ״ש") or English.
     * Returns the civil weekday the event is on; "מוצאי שבת" means Saturday night.
     */
    fun parseWeekday(raw: String?): DayOfWeek? {
        if (raw.isNullOrBlank()) return null
        val n = normalize(raw)
        val lower = n.lowercase(Locale.US)
        if ("מוצאי שבת" in n || "מוצש" in n || "motzei shabbat" in lower || "motzei shabbos" in lower || "saturday night" in lower) {
            return DayOfWeek.SATURDAY
        }
        val heWords = listOf(
            "ראשון" to DayOfWeek.SUNDAY, "שני" to DayOfWeek.MONDAY, "שלישי" to DayOfWeek.TUESDAY,
            "רביעי" to DayOfWeek.WEDNESDAY, "חמישי" to DayOfWeek.THURSDAY, "שישי" to DayOfWeek.FRIDAY,
            "שבת" to DayOfWeek.SATURDAY,
        )
        val tokens = n.split(' ')
        for (i in tokens.indices) {
            val t = tokens[i].removePrefix("ב").let { if (it.isEmpty()) tokens[i] else it }
            heWords.firstOrNull { it.first == tokens[i] || it.first == t }?.let { return it.second }
            // "יום ג׳" -> letter after "יום"
            if ((tokens[i] == "יום" || tokens[i] == "ביום") && i + 1 < tokens.size) {
                val idx = listOf("א", "ב", "ג", "ד", "ה", "ו").indexOf(tokens[i + 1])
                if (idx >= 0) return DayOfWeek.of(if (idx == 0) 7 else idx)
            }
        }
        val en = listOf(
            "sunday" to DayOfWeek.SUNDAY, "monday" to DayOfWeek.MONDAY, "tuesday" to DayOfWeek.TUESDAY,
            "wednesday" to DayOfWeek.WEDNESDAY, "thursday" to DayOfWeek.THURSDAY, "friday" to DayOfWeek.FRIDAY,
            "saturday" to DayOfWeek.SATURDAY, "sun" to DayOfWeek.SUNDAY, "mon" to DayOfWeek.MONDAY,
            "tue" to DayOfWeek.TUESDAY, "wed" to DayOfWeek.WEDNESDAY, "thu" to DayOfWeek.THURSDAY,
            "fri" to DayOfWeek.FRIDAY, "sat" to DayOfWeek.SATURDAY,
        )
        val words = lower.split(' ')
        en.firstOrNull { it.first in words }?.let { return it.second }
        return null
    }

    /** "1 = Sunday ... 7 = Saturday" number from the model, as a weekday. */
    fun weekdayFromNumber(n: Int?): DayOfWeek? = when (n) {
        null -> null
        1 -> DayOfWeek.SUNDAY
        in 2..7 -> DayOfWeek.of(n - 1)
        else -> null
    }

    /** Words that mean "the evening that begins this Hebrew date": ליל, אור ל..., מוצאי, erev/eve of. */
    fun hasEveningMarker(vararg texts: String?): Boolean = texts.any { t ->
        if (t.isNullOrBlank()) return@any false
        val n = normalize(t)
        val lower = n.lowercase(Locale.US)
        n.split(' ').any { it == "ליל" || it == "בליל" || it == "לליל" || it == "אור" || it == "מוצאי" || it == "במוצאי" } ||
            "night of" in lower || "evening of" in lower || "eve of" in lower || "motzei" in lower
    }

    // ------------------------------------------------------------ times

    /** "19:30", "19.30", "7:30 PM", "7 pm", "1930" -> time. Null when unreadable. */
    fun parseTime(raw: String?): LocalTime? {
        if (raw.isNullOrBlank()) return null
        val t = raw.trim().lowercase(Locale.US)
        if (t.length == 4 && t.all { it.isDigit() }) {
            val hh = t.substring(0, 2).toIntOrNull() ?: return null
            val mm = t.substring(2).toIntOrNull() ?: return null
            return if (hh in 0..23 && mm in 0..59) LocalTime.of(hh, mm) else null
        }
        val m = Regex("""(\d{1,2})(?:[:.](\d{2}))?\s*(am|pm|a\.m\.|p\.m\.)?""").find(t) ?: return null
        var h = m.groupValues[1].toIntOrNull() ?: return null
        val min = m.groupValues[2].ifEmpty { "0" }.toIntOrNull() ?: return null
        val ap = m.groupValues[3]
        if (ap.startsWith("p") && h < 12) h += 12
        if (ap.startsWith("a") && h == 12) h = 0
        return if (h in 0..23 && min in 0..59) LocalTime.of(h, min) else null
    }

    // ------------------------------------------------------------ sunset

    /**
     * Approximate sunset (within a couple of minutes) for any date, so a scanned evening event can
     * be compared with shkiah even when it's months away. For today CamDeck's downloaded zmanim are
     * used instead (see [InviteScanner]).
     */
    fun sunset(date: LocalDate, lat: Double, lon: Double, zone: ZoneId = ZoneId.systemDefault()): LocalDateTime? {
        fun rad(d: Double) = Math.toRadians(d)
        fun deg(r: Double) = Math.toDegrees(r)
        fun norm(v: Double, m: Double): Double { var x = v % m; if (x < 0) x += m; return x }
        val n = date.dayOfYear
        val lngHour = lon / 15.0
        val t = n + ((18.0 - lngHour) / 24.0)
        val mAnom = 0.9856 * t - 3.289
        val l = norm(mAnom + 1.916 * sin(rad(mAnom)) + 0.020 * sin(rad(2 * mAnom)) + 282.634, 360.0)
        var ra = norm(deg(atan(0.91764 * tan(rad(l)))), 360.0)
        ra += floor(l / 90.0) * 90.0 - floor(ra / 90.0) * 90.0
        ra /= 15.0
        val sinDec = 0.39782 * sin(rad(l))
        val cosDec = cos(asin(sinDec))
        val cosH = (cos(rad(90.833)) - sinDec * sin(rad(lat))) / (cosDec * cos(rad(lat)))
        if (cosH > 1 || cosH < -1) return null
        val h = deg(acos(cosH)) / 15.0
        val localT = h + ra - 0.06571 * t - 6.622
        val ut = norm(localT - lngHour, 24.0)
        val secs = (ut * 3600).toLong()
        val utc = date.atStartOfDay().toInstant(ZoneOffset.UTC).plusSeconds(secs)
        var local = utc.atZone(zone).toLocalDateTime()
        // Sunset in the western hemisphere can fall after midnight UTC; keep it on [date].
        if (local.toLocalDate().isAfter(date)) local = local.minusDays(1)
        if (local.toLocalDate().isBefore(date)) local = local.plusDays(1)
        return local
    }
}
