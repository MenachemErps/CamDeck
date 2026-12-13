package app.camdeck.info

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import app.camdeck.data.AppSettings
import app.camdeck.util.EventLog
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.MlKit
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max

/**
 * TEST (Settings \u2192 Calendar & events \u2192 Invitation scanner): reads an ENGLISH invitation on the tablet with Google ML Kit
 * text recognition (Latin script, model bundled in the app), with no API key and nothing sent anywhere for the reading.
 *
 * ML Kit only returns lines of text, and it can't read Hebrew. [parse] picks the date, times, weekday, event type, family
 * names, hall, address and phone out of that text with simple English rules and builds the same JSON the AI scanner returns,
 * so [InviteScanner.resolve] does the rest exactly as for an AI scan (date checks, end time, notes, family-name title).
 * The result always opens in the editor with a note to check everything; nothing is saved until "Save".
 *
 * Nothing of ML Kit starts until a test scan runs (its automatic start-up is removed in the manifest), and the recognizer is
 * closed right after each scan.
 */
object InviteOcr {
    const val NOTE = "Read on the tablet by Google ML Kit (English-only test). Hebrew isn't read and the fields are guessed from the text: check everything."

    private const val STORE_MAX = 2048
    private const val JPEG_Q = 85
    private val lock = Mutex()
    @Volatile private var started = false

    private fun log(msg: String) = EventLog.log("Invite", msg)

    private fun start(context: Context) {
        if (started) return
        try {
            MlKit.initialize(context.applicationContext)
        } catch (_: IllegalStateException) {
            // Already set up (the photo check may have started it).
        }
        started = true
    }

    suspend fun scan(context: Context, uri: Uri, s: AppSettings, defaultDay: LocalDate?): InviteScanner.ScanResult {
        log("Test scan on the tablet (ML Kit, English only) started")
        withContext(Dispatchers.IO) { InviteScanner.cleanupOrphans(context) }
        val id = UUID.randomUUID().toString()
        val stored = try {
            withContext(Dispatchers.IO) { storeUpright(context, uri, id) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: OutOfMemoryError) {
            throw InviteScanner.ScanException("This photo is too large for the tablet to read. Try a smaller photo.")
        } catch (e: Exception) {
            throw if (e is InviteScanner.ScanException) e else InviteScanner.ScanException("The photo couldn't be read: ${e.message ?: e.javaClass.simpleName}")
        }
        try {
            val t0 = System.currentTimeMillis()
            val text = recognize(context, stored)
            log("ML Kit read ${text.length} characters in ${System.currentTimeMillis() - t0} ms")
            if (text.isBlank()) throw InviteScanner.ScanException("No English text was found on the card. This test reader can't read Hebrew; tap Aa to switch back to the AI scanner.")
            val json = parse(text, LocalDate.now())
            val r = InviteScanner.resolve(json, s, defaultDay, id, stored)
            log("Test scan done: \u201C${r.draft.title}\u201D on ${r.draft.date}, ${r.review.size} item(s) to check")
            return InviteScanner.ScanResult(r.draft, (listOf(NOTE) + r.review).distinct())
        } catch (e: CancellationException) {
            stored.delete()
            throw e
        } catch (e: OutOfMemoryError) {
            // Only running out of memory is turned into a message; any other Error is left to crash as it should.
            stored.delete()
            log("Test scan failed: out of memory")
            throw InviteScanner.ScanException("The tablet ran out of memory reading this photo. Try a smaller photo.")
        } catch (e: Exception) {
            stored.delete()
            log("Test scan failed: ${e.javaClass.simpleName}: ${e.message}")
            throw if (e is InviteScanner.ScanException) e else InviteScanner.ScanException("The on-tablet reader failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** Runs ML Kit on the stored photo. The recognizer and the picture are released right after. */
    private suspend fun recognize(context: Context, file: File): String = lock.withLock {
        start(context)
        val bmp = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(file.absolutePath) }
            ?: throw InviteScanner.ScanException("The photo couldn't be read.")
        val rec = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            rec.process(InputImage.fromBitmap(bmp, 0)).awaitTask().text
        } finally {
            try { rec.close() } catch (_: Exception) {}
            bmp.recycle()
        }
    }

    /** Reads the photo once, turns it upright from EXIF and keeps a copy (at most 2048 px) next to the event, like the AI scan. */
    private fun storeUpright(context: Context, uri: Uri, id: String): File {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw InviteScanner.ScanException("The photo couldn't be opened.")
        if (bytes.isEmpty()) throw InviteScanner.ScanException("The photo is empty.")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw InviteScanner.ScanException("This file isn't a picture CamDeck can read.")
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= STORE_MAX) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw InviteScanner.ScanException("This file isn't a picture CamDeck can read.")
        val orientation = try {
            ExifInterface(bytes.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val m = Matrix()
        val turn = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> { m.postRotate(90f); true }
            ExifInterface.ORIENTATION_ROTATE_180 -> { m.postRotate(180f); true }
            ExifInterface.ORIENTATION_ROTATE_270 -> { m.postRotate(270f); true }
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> { m.preScale(-1f, 1f); true }
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> { m.preScale(1f, -1f); true }
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.preScale(-1f, 1f); true }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.preScale(-1f, 1f); true }
            else -> false
        }
        val upright = if (turn) Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true) else decoded
        val file = File(InviteScanner.imageDir(context), "$id.jpg")
        try {
            FileOutputStream(file).use { upright.compress(Bitmap.CompressFormat.JPEG, JPEG_Q, it) }
        } catch (e: Throwable) {
            file.delete()
            throw e
        } finally {
            if (upright !== decoded) upright.recycle()
            decoded.recycle()
        }
        return file
    }

    private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { c ->
        addOnSuccessListener { if (c.isActive) c.resume(it) }
        addOnFailureListener { if (c.isActive) c.resumeWithException(it) }
        addOnCanceledListener { c.cancel() }
    }

    // ------------------------------------------------------------ English text -> the scanner's JSON (pure, no Android)

    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private const val MONTH_RX = "(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)"
    private val IC = setOf(RegexOption.IGNORE_CASE)
    private val NUM_DATE = Regex("\\b$MONTH_RX\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?\\b(?:,?\\s*(\\d{4}))?", IC)
    private val DAY_FIRST = Regex("\\b(\\d{1,2})(?:st|nd|rd|th)?\\s+(?:of\\s+)?$MONTH_RX\\b\\.?(?:,?\\s*(\\d{4}))?", IC)
    private val WORD_DATE = Regex("\\b((?:twenty|thirty)[\\s-][a-z]+|[a-z]+)\\s+(?:day\\s+)?of\\s+$MONTH_RX\\b", IC)
    private val SLASH_DATE = Regex("\\b(\\d{1,2})/(\\d{1,2})/(\\d{4}|\\d{2})\\b")
    private val YEAR_DIGITS = Regex("\\b(20\\d{2})\\b")
    private val YEAR_WORDS = Regex("two\\s+thousand(?:\\s+and)?\\s+([a-z]+(?:[\\s-][a-z]+)?)", IC)
    private val WEEKDAY = Regex("\\b(sunday|monday|tuesday|wednesday|thursday|friday|saturday)\\b", IC)
    private val WEEKDAYS = listOf("sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday")
    private val DIGIT_TIME = Regex("(?<![\\d/])(\\d{1,2})(?:[:.](\\d{2}))?\\s*(a\\.?\\s?m\\.?|p\\.?\\s?m\\.?|o['\u2019]?clock)?(?![\\d/])", IC)
    private val HOUR_WORDS = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve")
    private val WORD_TIME = Regex(
        "\\b(half\\s+past\\s+|quarter\\s+past\\s+|quarter\\s+to\\s+)?(one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve)" +
            "(?:\\s+(o['\u2019]?clock|fifteen|thirty|forty[\\s-]five))?" +
            "(?:\\s*(in\\s+the\\s+morning|in\\s+the\\s+afternoon|in\\s+the\\s+evening|at\\s+night|a\\.?\\s?m\\.?|p\\.?\\s?m\\.?))?(?![a-z])", IC)
    private val STREET = Regex("^\\s*\\d{1,6}[A-Za-z]?\\s+.*\\b(street|st|avenue|ave|road|rd|boulevard|blvd|lane|ln|drive|dr|place|pl|way|parkway|pkwy|court|ct|highway|hwy|turnpike|tpke|terrace)\\b", IC)
    private val CITY = Regex("^[A-Za-z .'-]+,\\s*[A-Za-z]{2}\\.?\\s*\\d{5}(?:-\\d{4})?\\s*$")
    private val VENUE = Regex("\\b(hall|ballroom|manor|palace|gardens?|center|centre|synagogue|congregation|shul|temple|hotel|caterers?|catering|terrace|plaza|estate|club|lounge|chateau|yeshiva|beis|bais|beth)\\b", IC)
    private val PHONE = Regex("(?:\\+?1[\\s.-]?)?\\(?\\b\\d{3}\\)?[\\s.-]?\\d{3}[\\s.-]?\\d{4}\\b")
    private val NOTE_RX = Regex("\\b(rsvp|r\\.s\\.v\\.p|kindly|reply|dress|attire|black tie|parking|valet)\\b", IC)
    private val COUPLE = Regex("\\b(?:mr|rabbi|dr|rav|reb)\\.?\\s*(?:and|&)\\s*(?:mrs|rebbetzin|dr|ms)\\.?\\s+", IC)
    private val THE_FAMILY = Regex("\\bthe\\s+([A-Za-z'\u2019-]+)\\s+famil(?:y|ies)\\b", IC)
    private val STOP = setOf(
        "request", "requests", "invite", "invites", "cordially", "together", "the", "of", "and", "with", "joyfully", "proudly",
        "at", "on", "in", "to", "your", "you", "honour", "honor", "pleasure", "company", "presence", "would", "like", "are",
        "is", "their", "his", "her", "family", "families", "warmly", "happily", "announce",
    )
    private val TYPE_LABEL = mapOf(
        "wedding" to "Wedding", "bar_mitzvah" to "Bar Mitzvah", "bat_mitzvah" to "Bat Mitzvah", "bris" to "Bris",
        "sheva_brachos" to "Sheva Brachos", "engagement" to "Engagement", "party" to "Party",
    )
    private val UNITS = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve",
        "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen")
    private val TENS = mapOf("twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50, "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90)
    private val ORDINALS = mapOf(
        "first" to 1, "second" to 2, "third" to 3, "fourth" to 4, "fifth" to 5, "sixth" to 6, "seventh" to 7, "eighth" to 8, "ninth" to 9,
        "tenth" to 10, "eleventh" to 11, "twelfth" to 12, "thirteenth" to 13, "fourteenth" to 14, "fifteenth" to 15, "sixteenth" to 16,
        "seventeenth" to 17, "eighteenth" to 18, "nineteenth" to 19, "twentieth" to 20, "thirtieth" to 30,
    )

    private fun words(s: String): List<String> = s.lowercase(Locale.ROOT).split(Regex("[\\s-]+")).filter { it.isNotBlank() }

    /** "fifteenth" = 15, "twenty-first" = 21. */
    internal fun ordinalWords(s: String): Int? {
        val w = words(s)
        if (w.size == 1) return ORDINALS[w[0]]
        if (w.size == 2) {
            val t = TENS[w[0]] ?: return null
            val u = ORDINALS[w[1]] ?: return null
            if (u in 1..9) return t + u
        }
        return null
    }

    /** "twenty six" / "twenty-six" = 26, "seven" = 7 (0..99). A second word that isn't a unit is ignored. */
    internal fun numberWords(s: String): Int? {
        val w = words(s)
        if (w.isEmpty()) return null
        UNITS.indexOf(w[0]).takeIf { it >= 0 }?.let { return it }
        val t = TENS[w[0]] ?: return null
        val u = w.getOrNull(1)?.let { UNITS.indexOf(it) }?.takeIf { it in 1..9 } ?: 0
        return t + u
    }

    private fun monthOf(word: String): Int = MONTHS.indexOf(word.lowercase(Locale.ROOT).take(3)) + 1

    private fun hhmm(t: LocalTime) = String.format(Locale.US, "%02d:%02d", t.hour, t.minute)

    /** The time and whether AM/PM was printed. Without AM/PM, 1-11 o'clock is taken as evening (the usual for invitations). */
    private fun toTime(h0: Int, min: Int, marker: String?): Pair<LocalTime, Boolean>? {
        if (h0 !in 0..23 || min !in 0..59) return null
        val m = marker.orEmpty().lowercase(Locale.ROOT).replace(Regex("[.\\s]"), "")
        val pm = m.startsWith("pm") || "evening" in m || "afternoon" in m || "night" in m
        val am = m.startsWith("am") || "morning" in m
        var h = h0
        var sure = true
        when {
            h0 >= 13 || h0 == 0 -> {}
            pm -> if (h0 < 12) h = h0 + 12
            am -> if (h0 == 12) h = 0
            else -> {
                if (h0 in 1..11) h = h0 + 12
                sure = false
            }
        }
        return LocalTime.of(h, min) to sure
    }

    /** The first time printed in [line], in digits (7:30 PM, 7 o'clock) or words (half past seven in the evening). */
    internal fun timeIn(line: String): Pair<LocalTime, Boolean>? {
        val found = mutableListOf<Pair<Int, Pair<LocalTime, Boolean>>>()
        DIGIT_TIME.findAll(line).forEach { m ->
            val min = m.groupValues[2]
            val mark = m.groupValues[3]
            if (min.isEmpty() && mark.isEmpty()) return@forEach
            val h = m.groupValues[1].toIntOrNull() ?: return@forEach
            toTime(h, if (min.isEmpty()) 0 else min.toInt(), mark)?.let { found += m.range.first to it }
        }
        WORD_TIME.findAll(line).forEach { m ->
            val prefix = m.groupValues[1].lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()
            val minWord = m.groupValues[3].lowercase(Locale.ROOT)
            val mark = m.groupValues[4]
            if (prefix.isEmpty() && minWord.isEmpty() && mark.isEmpty()) return@forEach
            var h = HOUR_WORDS.indexOf(m.groupValues[2].lowercase(Locale.ROOT)) + 1
            if (h <= 0) return@forEach
            var mm = when {
                minWord.startsWith("fifteen") -> 15
                minWord.startsWith("thirty") -> 30
                minWord.startsWith("forty") -> 45
                else -> 0
            }
            when {
                prefix.startsWith("half") -> mm = 30
                prefix.startsWith("quarter past") -> mm = 15
                prefix.startsWith("quarter to") -> { mm = 45; h = if (h == 1) 12 else h - 1 }
            }
            toTime(h, mm, mark)?.let { found += m.range.first to it }
        }
        return found.minByOrNull { it.first }?.second
    }

    /** The first civil date in [t]: "December 15, 2026", "15th of December", "the fifteenth of December", "12/15/2026". */
    internal fun findDate(t: String, today: LocalDate): Triple<LocalDate, Boolean, String>? {
        data class Hit(val at: Int, val month: Int, val day: Int, val year: Int?, val raw: String)
        val hits = mutableListOf<Hit>()
        NUM_DATE.findAll(t).forEach { m ->
            hits += Hit(m.range.first, monthOf(m.groupValues[1]), m.groupValues[2].toInt(), m.groupValues[3].toIntOrNull(), m.value)
        }
        DAY_FIRST.findAll(t).forEach { m ->
            hits += Hit(m.range.first, monthOf(m.groupValues[2]), m.groupValues[1].toInt(), m.groupValues[3].toIntOrNull(), m.value)
        }
        WORD_DATE.findAll(t).forEach { m ->
            val d = ordinalWords(m.groupValues[1]) ?: return@forEach
            val after = t.substring(m.range.last + 1, minOf(t.length, m.range.last + 120))
            val y = YEAR_DIGITS.find(after)?.groupValues?.get(1)?.toIntOrNull()
                ?: YEAR_WORDS.find(after)?.let { yw -> numberWords(yw.groupValues[1])?.let { 2000 + it } }
            hits += Hit(m.range.first, monthOf(m.groupValues[2]), d, y, m.value)
        }
        SLASH_DATE.findAll(t).forEach { m ->
            val yy = m.groupValues[3].toInt()
            hits += Hit(m.range.first, m.groupValues[1].toInt(), m.groupValues[2].toInt(), if (yy < 100) 2000 + yy else yy, m.value)
        }
        for (h in hits.sortedBy { it.at }) {
            if (h.month !in 1..12) continue
            val d = runCatching { LocalDate.of(h.year ?: today.year, h.month, h.day) }.getOrNull() ?: continue
            return Triple(d, h.year != null, h.raw.trim())
        }
        return null
    }

    private fun eventType(l: String): String? = when {
        Regex("\\bbar[\\s-]+mitzva").containsMatchIn(l) -> "bar_mitzvah"
        Regex("\\bba[ts][\\s-]+mitzva").containsMatchIn(l) -> "bat_mitzvah"
        Regex("\\b(bris|brit\\s+milah|shalom\\s+zachar)\\b").containsMatchIn(l) -> "bris"
        Regex("\\bsheva\\s+b(e)?rach").containsMatchIn(l) -> "sheva_brachos"
        Regex("\\b(engagement|l['\u2019]?chaim|vort)\\b").containsMatchIn(l) -> "engagement"
        Regex("\\b(wedding|marriage|chuppah?|chupah|chasunah?|nuptials)\\b").containsMatchIn(l) -> "wedding"
        Regex("\\b(birthday|party|celebration)\\b").containsMatchIn(l) -> "party"
        else -> null
    }

    private fun tidy(n: String): String =
        if (n.length > 1 && n == n.uppercase(Locale.ROOT)) n.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) } else n

    /** Family names in the order printed: "Mr. and Mrs. Moshe Cohen" gives Cohen, "the Levi family" gives Levi. At most two. */
    internal fun families(t: String): List<String> {
        val out = mutableListOf<Pair<Int, String>>()
        COUPLE.findAll(t).forEach { m ->
            val rest = t.substring(m.range.last + 1).substringBefore('\n')
            val name = mutableListOf<String>()
            for (tok in rest.split(Regex("\\s+")).filter { it.isNotBlank() }) {
                val clean = tok.trim(',', ';', ':', '.', '!', '"', '\u201C', '\u201D')
                if (clean.isEmpty() || !clean[0].isUpperCase() || clean.lowercase(Locale.ROOT) in STOP) break
                name += clean
                if (name.size == 4 || tok.endsWith(",")) break
            }
            name.lastOrNull { it.length > 1 }?.let { out += m.range.first to tidy(it) }
        }
        THE_FAMILY.findAll(t).forEach { m ->
            val n = m.groupValues[1]
            if (n.isNotEmpty() && n.lowercase(Locale.ROOT) !in STOP && n[0].isUpperCase()) out += m.range.first to tidy(n)
        }
        return out.sortedBy { it.first }.map { it.second }.distinctBy { it.lowercase(Locale.ROOT) }.take(2)
    }

    /** Builds the AI scanner's JSON from the recognized English text. Fields it can't find are left out (null). */
    internal fun parse(text: String, today: LocalDate): JSONObject {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val flat = lines.joinToString("\n")
        val o = JSONObject()
        val unsure = mutableListOf<String>()

        val type = eventType(flat.lowercase(Locale.ROOT))
        type?.let { o.put("event_type", it) }

        val date = findDate(flat, today)
        if (date != null) {
            o.put("civil_date", date.first.toString())
            o.put("civil_year_printed", date.second)
            o.put("civil_date_raw", date.third)
        } else {
            o.put("civil_year_printed", true)
        }

        WEEKDAY.find(flat)?.let { m ->
            val w = m.groupValues[1].lowercase(Locale.ROOT)
            o.put("weekday_raw", w.replaceFirstChar { it.titlecase(Locale.ROOT) })
            o.put("weekday", WEEKDAYS.indexOf(w) + 1)
        }
        o.put("evening_marker", false)

        val sched = JSONArray()
        var start: LocalTime? = null
        for (line in lines) {
            val hit = timeIn(line) ?: continue
            if (start == null) {
                start = hit.first
                if (!hit.second) unsure += "start_time"
            }
            if (sched.length() < 8) sched.put(JSONObject().put("label", line).put("time", hhmm(hit.first)).put("raw", line))
        }
        start?.let { o.put("start_time", hhmm(it)) }
        o.put("schedule", sched)

        lines.firstOrNull { STREET.containsMatchIn(it) }?.let { a ->
            val next = lines.getOrNull(lines.indexOf(a) + 1)
            o.put("address", if (next != null && CITY.matches(next)) "$a, $next" else a)
        }
        lines.firstOrNull { VENUE.containsMatchIn(it) && !STREET.containsMatchIn(it) && timeIn(it) == null }?.let { o.put("venue", it) }
        PHONE.find(flat)?.let { o.put("phone", it.value.trim()) }
        lines.filter { NOTE_RX.containsMatchIn(it) }.take(4).joinToString("\n").takeIf { it.isNotBlank() }?.let { o.put("notes", it) }

        val fams = families(flat)
        o.put("families", JSONArray(fams))
        o.put("honorees", JSONArray())
        if (fams.isNotEmpty()) unsure += "families"
        val label = TYPE_LABEL[type]
        val title = when {
            label != null && fams.isNotEmpty() -> "$label: " + fams.joinToString(" - ")
            label != null -> label
            fams.isNotEmpty() -> fams.joinToString(" - ")
            else -> null
        }
        title?.let { o.put("title", it) }
        o.put("uncertain_fields", JSONArray(unsure.distinct()))
        o.put("legible", lines.size >= 3)
        return o
    }
}
