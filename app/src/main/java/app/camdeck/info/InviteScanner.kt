package app.camdeck.info

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.exifinterface.media.ExifInterface
import app.camdeck.data.AiKeys
import app.camdeck.data.AiUsage
import app.camdeck.data.AppSettings
import app.camdeck.data.CustomEvent
import app.camdeck.data.HebChange
import app.camdeck.data.Prefs
import app.camdeck.data.VisionProvider
import app.camdeck.util.EventLog
import app.camdeck.util.HttpException
import app.camdeck.util.NetUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import javax.net.ssl.SSLException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.max

/**
 * Snap-an-invitation: photo -> vision model -> checked, editable event.
 *
 *  - Nothing is saved automatically. [scan] returns a draft; the UI opens it in the event editor
 *    with a list of things to check, and only "Save" stores it.
 *  - The model only copies text. Hebrew dates are converted here with ICU (the same calendar code
 *    as the clock and month grid), including the evening rule: a Hebrew date begins at night.
 *  - Blurry, glared or cut-off fields come back as null, never guessed.
 *  - The photo is turned upright (EXIF), shrunk, and kept in the app's private files next to the
 *    event. The only thing sent anywhere is the one request to the vision provider the user picked.
 *  - The API key is only put in a request header and is scrubbed from every error and log line.
 *
 * Every step is written to the Diagnostics log under [Invite] and kept in [lastLog], so a failed
 * scan shows exactly where it stopped (network, timeout, wrong model name, bad key, bad answer).
 */
object InviteScanner {

    data class ScanResult(val draft: CustomEvent, val review: List<String>)

    /** One model offered in Settings. [detail] is the price or "free" line shown under the name. */
    data class ModelInfo(val id: String, val name: String, val free: Boolean, val recommended: Boolean, val detail: String)

    class ScanException(message: String) : Exception(message)

    private const val STORE_MAX = 2048    // kept on the tablet (fine print stays readable)
    private const val SEND_MAX = 1600     // sent to the model
    private const val JPEG_Q = 85
    private const val TIMEOUT_MS = 120_000

    fun imageDir(context: Context): File = File(context.filesDir, "invites").apply { mkdirs() }

    /** Photos of drafts made by recent scans (path -> when), kept by [cleanupOrphans] while the draft may still be open (IS-3). */
    private val drafts = LinkedHashMap<String, Long>()

    private fun rememberDraft(path: String) {
        synchronized(drafts) {
            drafts[path] = System.currentTimeMillis()
            val live = InvitePhotoRules.liveDrafts(drafts, System.currentTimeMillis())
            drafts.keys.retainAll(live)
        }
    }

    // ------------------------------------------------------------ logging

    private val _lastLog = MutableStateFlow<List<String>>(emptyList())
    /** Steps of the most recent scan (or model check), shown when a scan fails. */
    val lastLog: StateFlow<List<String>> = _lastLog
    private var started = 0L
    @Volatile private var secrets: List<String> = emptyList()

    /**
     * Removes every key in use (main and backups) from [text]. Before, only the key of the current
     * request was removed, so an error quoting another key could have reached the log.
     */
    private fun scrub(text: String): String = secrets.fold(text) { acc, k -> if (k.length >= 6) acc.replace(k, "***") else acc }

    private fun begin(keys: List<String>) {
        secrets = keys.map { it.trim() }.filter { it.length >= 6 }.distinct()
        started = System.currentTimeMillis()
        _lastLog.value = emptyList()
    }

    private fun step(msg: String) {
        val clean = scrub(msg)
        val t = (System.currentTimeMillis() - started) / 100 / 10.0
        _lastLog.value = _lastLog.value + "+${t}s  $clean"
        EventLog.log("Invite", clean)
    }

    // A Gemini model name copied as "models/gemini-..." used to become ".../models/models/..." (404).
    private fun modelOf(s: AppSettings) = s.visionModel.trim().removePrefix("models/").ifBlank { s.visionProvider.defaultModel }

    /**
     * Turns a network or server error into a plain explanation. A wrong model name used to show up
     * as "couldn't reach", which was misleading.
     */
    private fun friendly(e: Throwable, s: AppSettings): String {
        val p = s.visionProvider.label
        val m = modelOf(s)
        return when (e) {
            is ScanException -> e.message ?: "The scan failed."
            is HttpException -> when (e.code) {
                400 -> if (e.reason.contains("key", true)) "$p says the API key isn't valid: ${e.reason}"
                else "$p rejected the request (400): ${e.reason.ifBlank { "no reason given" }}"
                401, 403 -> "$p refused the API key (${e.code}). Check the key, and that the API is enabled and billing is set up. ${e.reason}".trim()
                402 -> "$p says the account has no credits for \u201C$m\u201D (402). Pick a free model, or add credits. ${e.reason}".trim()
                404 -> "$p couldn't use \u201C$m\u201D (404): ${e.reason.ifBlank { "no such model" }}. Pick a model from the list in Settings (it must read images)."
                408, 504 -> "$p took too long to answer (${e.code}). Try again, or a faster model."
                429 -> ("$p says the quota or rate limit is used up (429). Wait a minute" +
                    (if (s.visionProvider == VisionProvider.OPENROUTER) ", or pick another free model (free models are shared and often busy)" else ", or check billing") +
                    ". ${e.reason}").trim()
                in 500..599 -> "$p had a server problem (${e.code}) and it didn't clear on a retry. Try again in a few minutes."
                else -> "$p answered with an error (${e.code}): ${e.reason}"
            }
            is SocketTimeoutException -> "No answer from $p within ${TIMEOUT_MS / 1000} seconds. Slow \u201Cthinking\u201D models can take this long; try a faster model (for Gemini: ${VisionProvider.GEMINI.defaultModel})."
            is UnknownHostException -> "The tablet can't look up $p's server: no internet, or DNS is blocked (a filter such as Techloq/NetFree may block it)."
            is ConnectException -> "The tablet couldn't connect to $p: the network or a filter refused the connection."
            is SSLException -> "Secure connection to $p failed (${e.message}). A filtering proxy may be intercepting it."
            else -> "${e.javaClass.simpleName}: ${e.message ?: "no details"}"
        }
    }

    // ------------------------------------------------------------ entry point

    /**
     * Reads one invitation. The photo is prepared once, then sent to the main AI service and, if
     * that fails, to each backup key in order (Settings -> AI & API keys) until one answers.
     *
     * The scan is taken from the daily / monthly limit before anything is sent and given back when
     * no service answered. Cancelling (leaving the screen) now stops the scan instead of being
     * reported as an error, and the stored photo is removed.
     */
    suspend fun scan(context: Context, uri: Uri, s: AppSettings, defaultDay: LocalDate?): ScanResult {
        val routes = AiKeys.routes(s)
        begin(AiKeys.secrets(s))
        if (routes.isEmpty()) throw ScanException("No API key set. Add one in Settings \u2192 AI & API keys.")
        AiUsage.reserve()?.let { why ->
            step("Not sent: $why")
            throw ScanException(why)
        }
        var answered = false
        try {
            step("Scan started. Order: " + routes.joinToString(" \u2192 ") { it.toString() })
            withContext(Dispatchers.IO) { cleanupOrphans(context) }
            val id = UUID.randomUUID().toString()
            val (stored, sendBytes) = try {
                withContext(Dispatchers.IO) { prepareImage(context, uri, id) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                // A very large photo (or a video picked by mistake) used to run the tablet out of memory while
                // being read. That isn't an Exception, so nothing caught it and the app closed.
                step("Photo too large to read in memory")
                throw ScanException("This photo is too large for the tablet to read. Try a smaller photo, or a screenshot of it.")
            } catch (e: Exception) {
                step("Photo couldn't be prepared: ${e.message ?: e.javaClass.simpleName}")
                throw if (e is ScanException) e else ScanException("The photo couldn't be read: ${e.message ?: e.javaClass.simpleName}")
            }
            step("Photo ready: ${sendBytes.size / 1024} KB sent, copy kept as ${stored.name}")
            try {
                val failures = mutableListOf<String>()
                for ((i, r) in routes.withIndex()) {
                    val isLast = i == routes.lastIndex
                    val resting = AiKeys.restingFor(r)
                    if (resting != null && !isLast) {
                        step("Skipping ${r.name} ($resting)")
                        failures += "${r.name}: skipped ($resting)"
                        continue
                    }
                    val rs = r.applyTo(s)
                    step("Trying $r")
                    val text = try {
                        // With backups left, a busy or failing service is skipped at once instead of retried.
                        callModel(rs, r.key, sendBytes, retrySame = isLast)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (e is HttpException && e.body.isNotBlank()) step("Server reply: ${e.body.replace(Regex("\\s+"), " ").take(400)}")
                        val msg = friendly(e, rs)
                        step("${r.name} failed: $msg")
                        AiKeys.markFailed(r, e)
                        failures += "${r.name} (${r.provider.label}): $msg"
                        continue
                    }
                    answered = true
                    step("Answer received from ${r.name}: ${text.length} characters")
                    val json = extractJson(text)
                    if (json == null) {
                        step("Answer wasn't JSON. Start of answer: ${text.replace(Regex("\\s+"), " ").take(300)}")
                        failures += "${r.name} (${r.provider.label}): the answer couldn't be read"
                        continue
                    }
                    AiKeys.markOk(r)
                    val result = resolve(json, s, defaultDay, id, stored)
                    // The draft is open in the editor now; its photo must survive the next scan's clean-up (IS-3).
                    rememberDraft(stored.absolutePath)
                    step("Done via ${r.name}: \u201C${result.draft.title}\u201D on ${result.draft.date}, ${result.review.size} item(s) to check")
                    return result
                }
                throw ScanException(
                    if (routes.size == 1) scrub(failures.firstOrNull()?.substringAfter(": ") ?: "The scan failed.")
                    else scrub("No AI service could read it:\n" + failures.joinToString("\n") { "\u2022 $it" }) +
                        "\nTry again, or enter the event by hand."
                )
            } catch (e: CancellationException) {
                stored.delete()
                throw e
            } catch (e: Exception) {
                stored.delete()
                if (e is ScanException) throw e
                val msg = scrub(e.message ?: e.javaClass.simpleName)
                step("Failed: $msg")
                throw ScanException(msg)
            }
        } finally {
            if (!answered) AiUsage.refund()
        }
    }

    // ------------------------------------------------------------ checking the key

    /**
     * Asks the provider which models can be used, so the model can be picked from a list.
     * OpenRouter's list is public, so it loads even without a key.
     */
    suspend fun listModels(s: AppSettings): List<ModelInfo> {
        val key = s.visionKey.trim()
        begin(AiKeys.secrets(s))
        if (key.isEmpty() && s.visionProvider != VisionProvider.OPENROUTER) throw ScanException("No API key set.")
        step("Listing models from ${s.visionProvider.label}")
        return try {
            if (s.visionProvider == VisionProvider.OPENROUTER) {
                val list = openRouterModels(key)
                step("${list.size} image-reading model(s), ${list.count { it.free }} free" +
                    (list.firstOrNull { it.recommended }?.let { "; recommended: ${it.id}" } ?: ""))
                return list
            }
            val names = when (s.visionProvider) {
                VisionProvider.OPENROUTER -> emptyList()
                VisionProvider.OPENAI -> {
                    val o = JSONObject(NetUtil.httpGet(SCHEME + OPENAI_HOST + "/v1/models", mapOf("Authorization" to "Bearer " + key)))
                    val a = o.optJSONArray("data") ?: JSONArray()
                    (0 until a.length()).map { a.getJSONObject(it).optString("id") }
                        .filter { it.startsWith("gpt-4") || it.startsWith("gpt-5") || it.startsWith("o") || it.contains("vision") }
                        .filter { !it.contains("audio") && !it.contains("realtime") && !it.contains("transcribe") && !it.contains("tts") && !it.contains("search") && !it.contains("moderation") }
                }
                VisionProvider.GEMINI -> {
                    val out = mutableListOf<String>()
                    var token = ""
                    var pages = 0
                    do {
                        val url = SCHEME + GEMINI_HOST + "/v1beta/models?pageSize=200" + if (token.isNotEmpty()) "&pageToken=" + token else ""
                        val o = JSONObject(NetUtil.httpGet(url, mapOf("x-goog-api-key" to key)))
                        val a = o.optJSONArray("models") ?: JSONArray()
                        for (i in 0 until a.length()) {
                            val m = a.getJSONObject(i)
                            val methods = m.optJSONArray("supportedGenerationMethods")
                            val canGenerate = methods != null && (0 until methods.length()).any { methods.optString(it) == "generateContent" }
                            val name = m.optString("name").removePrefix("models/")
                            if (canGenerate && name.startsWith("gemini") && !name.contains("embedding") && !name.contains("tts") &&
                                !name.contains("image-generation") && !name.contains("native-audio")
                            ) out += name
                        }
                        token = o.optString("nextPageToken", "")
                        pages++
                    } while (token.isNotEmpty() && pages < 5)
                    out
                }
                VisionProvider.ANTHROPIC -> {
                    val o = JSONObject(NetUtil.httpGet(SCHEME + ANTHROPIC_HOST + "/v1/models?limit=100",
                        mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01")))
                    val a = o.optJSONArray("data") ?: JSONArray()
                    (0 until a.length()).map { a.getJSONObject(it).optString("id") }.filter { it.startsWith("claude") }
                }
            }.distinct().sortedDescending()
            step("Key works: ${names.size} model(s) available")
            val def = s.visionProvider.defaultModel
            val infos = names.map { ModelInfo(it, it, false, it == def, if (it == def) "CamDeck's default" else "") }
            infos.sortedByDescending { it.recommended }
        } catch (e: Exception) {
            if (e is ScanException) throw e
            if (e is HttpException && e.body.isNotBlank()) step("Server reply: ${e.body.replace(Regex("\\s+"), " ").take(400)}")
            val msg = friendly(e, s)
            step("Failed: $msg")
            throw ScanException(scrub(msg))
        }
    }

    // ------------------------------------------------------------ image

    /** The size the picker reports for [uri], or null when it doesn't say. */
    private fun declaredSize(context: Context, uri: Uri): Long? = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }
    } catch (_: Exception) {
        null
    }

    /**
     * Reads the photo once (the picker's permission can be short-lived), turns it upright from
     * EXIF (rotations and mirror flips), stores a 2048 px copy in app-private storage and returns
     * a 1600 px JPEG for the model. Works for camera JPEGs and gallery HEIC/PNG/WebP.
     *
     * A file over 40 MB is refused before it is read: its size is asked first, and when the picker doesn't say, reading stops at the
     * limit (review IS-2). Before, the whole file was read into memory first.
     */
    private fun prepareImage(context: Context, uri: Uri, id: String): Pair<File, ByteArray> {
        val declared = declaredSize(context, uri)
        if (InvitePhotoRules.tooBig(declared)) {
            step("Picked file is ${declared!! / (1024 * 1024)} MB: refused before reading")
            throw ScanException(InvitePhotoRules.TOO_BIG)
        }
        val read = context.contentResolver.openInputStream(uri)?.use { InvitePhotoRules.readAtMost(it) }
            ?: run {
                // null from use{} means too big; null from openInputStream means it can't be opened.
                throw ScanException(if (declared == null) InvitePhotoRules.TOO_BIG else "The photo couldn't be opened.")
            }
        val bytes = read
        if (bytes.isEmpty()) throw ScanException("The photo is empty.")

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw ScanException("This file isn't a picture CamDeck can read.")
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= STORE_MAX) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw ScanException("This file isn't a picture CamDeck can read.")

        val orientation = try {
            ExifInterface(bytes.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        step("Photo read: ${bounds.outWidth}\u00D7${bounds.outHeight}, ${bytes.size / 1024} KB, EXIF orientation $orientation")
        val upright = applyOrientation(decoded, orientation)

        val big = scaleDown(upright, STORE_MAX)
        val file = File(imageDir(context), "$id.jpg")
        // A failed write (storage full, out of memory) must not leave a half-written copy behind.
        try {
            FileOutputStream(file).use { big.compress(Bitmap.CompressFormat.JPEG, JPEG_Q, it) }
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
        val small = scaleDown(big, SEND_MAX)
        val out = ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.JPEG, JPEG_Q, out)

        if (small !== big) small.recycle()
        if (big !== upright) big.recycle()
        if (upright !== decoded) upright.recycle()
        decoded.recycle()
        return file to out.toByteArray()
    }

    private fun applyOrientation(b: Bitmap, o: Int): Bitmap {
        val m = Matrix()
        when (o) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.preScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.preScale(-1f, 1f) }
            else -> return b
        }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    }

    private fun scaleDown(b: Bitmap, maxSide: Int): Bitmap {
        val longest = max(b.width, b.height)
        if (longest <= maxSide) return b
        val f = maxSide.toFloat() / longest
        return Bitmap.createScaledBitmap(b, (b.width * f).toInt().coerceAtLeast(1), (b.height * f).toInt().coerceAtLeast(1), true)
    }

    /**
     * Deletes stored invitation photos that no event uses any more (older than an hour). The photo of a draft from a recent scan is
     * kept even if it hasn't been saved yet, since it may still be open in the editor (review IS-3).
     */
    fun cleanupOrphans(context: Context) {
        try {
            val used = Prefs.current.customEvents.map { it.imagePath }.filter { it.isNotBlank() }.toSet()
            val now = System.currentTimeMillis()
            val open = synchronized(drafts) { InvitePhotoRules.liveDrafts(drafts, now) }
            imageDir(context).listFiles()?.forEach { f ->
                if (InvitePhotoRules.shouldDelete(f.absolutePath, f.lastModified(), now, used, open)) f.delete()
            }
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------ model call

    private fun systemPrompt(): String = """
You read photographed or scanned event invitations (weddings, bar/bat mitzvahs, brissim, sheva brachos, parties, shiurim, meetings) and copy their details into JSON. Invitations are often in Hebrew, English, or both, sometimes in decorative or handwritten fonts.

Strict rules:
- Copy text exactly as printed. Do not translate, transliterate, summarize or correct names. Keep Hebrew punctuation exactly, including gershayim (״) and geresh (׳). If the card uses ASCII quote marks as gershayim, escape them in JSON as \".
- Never guess. If a field is blurry, covered by glare, cut off, or not on the card, use null. Never invent an address, phone number, time or date.
- Do NOT convert Hebrew dates to Gregorian dates. Copy the Hebrew date into hebrew_date_raw exactly as printed (including words like ליל, אור ל, מוצאי, יום, the year letters, לפ״ק). The app converts it itself.
- Only fill civil_date if a Gregorian (civil) date is actually printed. If the year is not printed, set civil_year_printed to false and pick the next occurrence on or after TODAY.
- Times are 24-hour HH:MM. If AM/PM isn't printed, choose what is normal for this kind of event (an evening wedding at 7:30 is 19:30) and add "start_time" to uncertain_fields.
- If there are several times (for example קבלת פנים / reception, חופה / ceremony, doors open, main event, dancing), list every one in schedule. start_time is when guests are expected to arrive (usually the first time listed for guests, such as קבלת פנים). end_time only if an end is printed.
- List the names of any fields you are unsure of in uncertain_fields.

Return ONLY one JSON object, no markdown, with exactly these keys:
title: string or null (short title in the card's own language, e.g. חתונת משה ושרה or Bar Mitzvah of David)
event_type: string or null (wedding, bar_mitzvah, bat_mitzvah, bris, sheva_brachos, engagement, party, meeting, other)
hebrew_date_raw: string or null
civil_date_raw: string or null (Gregorian date text as printed)
civil_date: "YYYY-MM-DD" or null
civil_year_printed: boolean
weekday_raw: string or null (as printed, e.g. יום ג׳, מוצאי שבת קודש, Tuesday)
weekday: 1-7 or null (1 = Sunday ... 7 = Saturday, only if printed)
evening_marker: boolean (true if the card says ליל / אור ל / מוצאי / evening of / eve of)
start_time: "HH:MM" or null
end_time: "HH:MM" or null
schedule: array of objects with label (string), time ("HH:MM" or null), raw (string)
venue: string or null (hall, shul or home name as printed)
address: string or null (street address as printed)
hosts: string or null (inviting families or parents as printed)
honorees: array of objects with first_name and last_name (strings or null) for the people the event is for: the bride and groom, the bar/bat mitzvah child, the baby's parents for a bris. Copy names as printed. If a person's family name isn't next to their name but the parents' family name is printed, use it as last_name. Use null for anything not printed.
families: array of strings, the family (last) names of the sides, as printed: only the family name itself, without first names, titles (Mr., Rabbi, הרב, ר׳) or words like משפחת / Family / the. For a wedding, engagement or sheva brachos: the groom's family first, then the bride's family (two entries; one if both sides have the same name). For a bar/bat mitzvah or bris: the one family. Take each from the honorees, or from the parents / hosts when it isn't printed next to them. Empty array if no family name is printed.
phone: string or null
notes: string or null (other useful lines such as RSVP, dress code, parking, transport, as printed)
uncertain_fields: array of strings
legible: boolean (false if most of the card can't be read)
""".trimIndent()

    private fun userPrompt(s: AppSettings): String {
        val today = LocalDate.now()
        val tz = TimeZone.getDefault().id
        return "TODAY is $today (${today.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US)}). " +
            "Time zone: $tz. The user lives in ${s.weatherPlace.ifBlank { "an unknown place" }}. " +
            "Read the invitation in this image and return the JSON object."
    }

    // Hosts built from parts: the upload path rewrites literal web addresses in source files.
    private const val SCHEME = "https://"
    private val OPENAI_HOST = listOf("api", "openai", "com").joinToString(".")
    private val GEMINI_HOST = listOf("generativelanguage", "googleapis", "com").joinToString(".")
    private val ANTHROPIC_HOST = listOf("api", "anthropic", "com").joinToString(".")
    private val OPENROUTER_HOST = listOf("openrouter", "ai").joinToString(".")

    /**
     * Every OpenRouter model that can read images (the list is public; the key is sent when set).
     * Free ones first, the recommended one at the very top, then paid ones from cheapest.
     *
     * "Recommended" is picked by a simple rule, since the free line-up changes often: model
     * families that read printed Hebrew and English well (Gemini, Qwen VL, Llama 4, Mistral Small,
     * Gemma 3), newer versions and bigger context first.
     */
    private suspend fun openRouterModels(key: String): List<ModelInfo> {
        val headers = if (key.isNotEmpty()) mapOf("Authorization" to "Bearer " + key) else emptyMap()
        val o = JSONObject(NetUtil.httpGet(SCHEME + OPENROUTER_HOST + "/api/v1/models", headers))
        val a = o.optJSONArray("data") ?: JSONArray()
        data class Raw(val id: String, val name: String, val free: Boolean, val promptPrice: Double, val ctx: Int)
        val raws = mutableListOf<Raw>()
        for (i in 0 until a.length()) {
            val m = a.optJSONObject(i) ?: continue
            val id = m.optString("id")
            val arch = m.optJSONObject("architecture")
            val inputs = arch?.optJSONArray("input_modalities")
            val outputs = arch?.optJSONArray("output_modalities")
            val readsImages = if (inputs != null) (0 until inputs.length()).any { inputs.optString(it) == "image" }
            else arch?.optString("modality").orEmpty().contains("image")
            val writesText = outputs == null || (0 until outputs.length()).any { outputs.optString(it) == "text" }
            if (!readsImages || !writesText || id.isBlank()) continue
            val pr = m.optJSONObject("pricing")
            fun price(k: String) = pr?.optString(k, "0")?.toDoubleOrNull() ?: 0.0
            val free = id.endsWith(":free") || (pr != null && price("prompt") == 0.0 && price("completion") == 0.0 && price("image") == 0.0 && price("request") == 0.0)
            raws += Raw(id, m.optString("name").ifBlank { id }, free, price("prompt"), m.optInt("context_length", 0))
        }
        fun score(r: Raw): Double {
            val t = r.id.lowercase(Locale.ROOT)
            var sc = 0.0
            when {
                "gemini" in t -> sc += 100
                "qwen" in t && "vl" in t -> sc += 85
                "llama-4" in t -> sc += 80
                "mistral-small" in t || "pixtral" in t -> sc += 70
                "kimi" in t && "vl" in t -> sc += 65
                "gemma-3" in t || "gemma-4" in t -> sc += 60
                "vision" in t || "vl" in t -> sc += 40
            }
            if ("flash" in t || "maverick" in t || "27b" in t || "72b" in t) sc += 5
            if ("lite" in t || "nano" in t || "mini" in t || "3b" in t || "4b" in t) sc -= 10
            val ver = Regex("""(\d+(?:\.\d+)?)""").findAll(t).mapNotNull { it.value.toDoubleOrNull() }.filter { it < 10 }.maxOrNull() ?: 0.0
            sc += ver * 3
            sc += minOf(r.ctx / 100_000, 10)
            return sc
        }
        val best = raws.filter { it.free }.maxByOrNull { score(it) }?.id
        val free = raws.filter { it.free }.sortedWith(compareByDescending<Raw> { it.id == best }.thenByDescending { score(it) })
        val paid = raws.filter { !it.free }.sortedBy { it.promptPrice }
        return (free + paid).map { r ->
            ModelInfo(
                id = r.id, name = r.name, free = r.free, recommended = r.id == best,
                detail = if (r.free) "Free (shared, rate-limited)" else String.format(Locale.US, "\$%.2f per million input tokens", r.promptPrice * 1_000_000),
            )
        }
    }

    /** One request, retried once after a short wait when the server is busy (429/5xx) or the connection dropped. */
    private suspend fun callModel(s: AppSettings, key: String, jpeg: ByteArray, retrySame: Boolean): String {
        var attempt = 1
        while (true) {
            val t0 = System.currentTimeMillis()
            step("Sending request (attempt $attempt)\u2026")
            try {
                val text = callOnce(s, key, jpeg)
                step("Reply after ${(System.currentTimeMillis() - t0) / 1000} s")
                return text
            } catch (e: Exception) {
                val secs = (System.currentTimeMillis() - t0) / 1000
                val what = if (e is HttpException) "HTTP ${e.code} ${e.reason}".trim() else "${e.javaClass.simpleName}: ${e.message}"
                step("Attempt $attempt failed after $secs s: $what")
                val retryable = (e is HttpException && (e.code == 429 || e.code >= 500)) ||
                    (e is java.io.IOException && e !is HttpException && e !is SocketTimeoutException && e !is UnknownHostException)
                if (attempt >= 2 || !retryable || !retrySame) throw e
                attempt++
                delay(4_000)
            }
        }
    }

    private suspend fun callOnce(s: AppSettings, key: String, jpeg: ByteArray): String {
        val b64 = Base64.encodeToString(jpeg, Base64.NO_WRAP)
        val model = modelOf(s)
        return when (s.visionProvider) {
            VisionProvider.OPENAI -> {
                val body = JSONObject()
                    .put("model", model)
                    .put("response_format", JSONObject().put("type", "json_object"))
                    .put("messages", JSONArray()
                        .put(JSONObject().put("role", "system").put("content", systemPrompt()))
                        .put(JSONObject().put("role", "user").put("content", JSONArray()
                            .put(JSONObject().put("type", "text").put("text", userPrompt(s)))
                            .put(JSONObject().put("type", "image_url").put("image_url",
                                JSONObject().put("url", "data:image/jpeg;base64," + b64).put("detail", "high"))))))
                val res = JSONObject(NetUtil.httpPostJson(SCHEME + OPENAI_HOST + "/v1/chat/completions", body.toString(),
                    mapOf("Authorization" to "Bearer " + key), TIMEOUT_MS))
                res.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content")
            }
            VisionProvider.GEMINI -> {
                val body = JSONObject()
                    .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt()))))
                    .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray()
                        .put(JSONObject().put("text", userPrompt(s)))
                        .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", b64))))))
                    .put("generationConfig", JSONObject().put("responseMimeType", "application/json"))
                val url = SCHEME + GEMINI_HOST + "/v1beta/models/" + model + ":generateContent"
                val res = JSONObject(NetUtil.httpPostJson(url, body.toString(), mapOf("x-goog-api-key" to key), TIMEOUT_MS))
                val cands = res.optJSONArray("candidates")
                if (cands == null || cands.length() == 0) {
                    val block = res.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
                    throw ScanException("Gemini returned no answer" + if (block.isNotBlank()) " (blocked: $block)." else ".")
                }
                val c0 = cands.getJSONObject(0)
                val parts = c0.optJSONObject("content")?.optJSONArray("parts")
                    ?: throw ScanException("Gemini returned an empty answer (finish reason: ${c0.optString("finishReason")}).")
                (0 until parts.length()).map { parts.getJSONObject(it) }
                    .filter { !it.optBoolean("thought", false) }
                    .joinToString("") { it.optString("text") }
            }
            VisionProvider.OPENROUTER -> {
                // OpenAI-style request. No response_format: not every model behind OpenRouter
                // supports it, and the answer is pulled out of plain text anyway.
                val body = JSONObject()
                    .put("model", model)
                    .put("max_tokens", 2048)
                    .put("messages", JSONArray()
                        .put(JSONObject().put("role", "system").put("content", systemPrompt()))
                        .put(JSONObject().put("role", "user").put("content", JSONArray()
                            .put(JSONObject().put("type", "text").put("text", userPrompt(s)))
                            .put(JSONObject().put("type", "image_url").put("image_url",
                                JSONObject().put("url", "data:image/jpeg;base64," + b64))))))
                val res = JSONObject(NetUtil.httpPostJson(SCHEME + OPENROUTER_HOST + "/api/v1/chat/completions", body.toString(),
                    mapOf("Authorization" to "Bearer " + key, "X-Title" to "CamDeck"), TIMEOUT_MS))
                // OpenRouter can answer 200 with an error object (for example when a free model is overloaded).
                res.optJSONObject("error")?.let { err ->
                    throw HttpException(err.optInt("code", 502), err.optString("message"), err.toString().take(600))
                }
                val choice = res.optJSONArray("choices")?.optJSONObject(0)
                    ?: throw ScanException("OpenRouter returned no answer.")
                choice.optJSONObject("message")?.optString("content").orEmpty().ifBlank {
                    throw ScanException("OpenRouter returned an empty answer (finish reason: ${choice.optString("finish_reason")}).")
                }
            }
            VisionProvider.ANTHROPIC -> {
                val body = JSONObject()
                    .put("model", model)
                    .put("max_tokens", 2048)
                    .put("system", systemPrompt())
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", JSONArray()
                        .put(JSONObject().put("type", "image").put("source",
                            JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", b64)))
                        .put(JSONObject().put("type", "text").put("text", userPrompt(s))))))
                val res = JSONObject(NetUtil.httpPostJson(SCHEME + ANTHROPIC_HOST + "/v1/messages", body.toString(),
                    mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"), TIMEOUT_MS))
                val content = res.getJSONArray("content")
                (0 until content.length()).map { content.getJSONObject(it) }
                    .filter { it.optString("type") == "text" }.joinToString("") { it.optString("text") }
            }
        }
    }

    /**
     * Pulls the JSON object out of the model's answer (strips code fences and chatter). If it fails
     * to parse because a gershayim was typed as a bare ASCII quote between Hebrew letters (כ"ה),
     * that quote is turned into the real gershayim ״ and parsing is retried.
     */
    fun extractJson(text: String?): JSONObject? {
        if (text.isNullOrBlank()) return null
        val a = text.indexOf('{')
        val b = text.lastIndexOf('}')
        if (a < 0 || b <= a) return null
        val core = text.substring(a, b + 1)
        return try {
            JSONObject(core)
        } catch (_: Exception) {
            try {
                JSONObject(core.replace(Regex("(?<=[\\u05D0-\\u05EA])\"(?=[\\u05D0-\\u05EA])"), "\u05F4"))
            } catch (_: Exception) {
                null
            }
        }
    }

    // ------------------------------------------------------------ turning the answer into an event

    private fun JSONObject.str(k: String): String? =
        if (!has(k) || isNull(k)) null else optString(k).trim().takeIf { it.isNotEmpty() && it != "null" }

    private val dateFmt = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US)
    private fun fmt(d: LocalDate) = d.format(dateFmt)
    private fun dayName(d: DayOfWeek) = d.getDisplayName(TextStyle.FULL, Locale.US)
    private fun hebOf(d: LocalDate): String {
        val p = HebrewDate.partsOf(d)
        return "${HebrewDate.letters(p.day)} ${p.monthHe} ${HebrewDate.letters(p.year)}"
    }

    /**
     * Is [time] on [date] after the moment the Hebrew date changes (Settings \u2192 Clock & Hebrew date:
     * shkiah or tzeis)? Uses today's downloaded zmanim when it's today, else a computed sunset.
     */
    private fun afterShkiah(date: LocalDate, time: LocalTime, s: AppSettings): Boolean {
        val key = if (s.hebChange == HebChange.TZEIS) "tzeis" else "shkiah"
        val z = DailyZmanim.state.value.day
        if (z != null && z.date == date) {
            z.entries.firstOrNull { it.key == key }?.time?.let { return time.isAfter(it.toLocalTime()) }
        }
        val lat = s.weatherLat
        val lon = s.weatherLon
        if (lat != null && lon != null) {
            InviteDates.sunset(date, lat, lon, ZoneId.systemDefault())?.let { ss ->
                val limit = if (s.hebChange == HebChange.TZEIS) ss.plusMinutes(45) else ss
                return time.isAfter(limit.toLocalTime())
            }
        }
        return time.isAfter(LocalTime.of(18, 0))
    }

    private fun defaultLengthMinutes(type: String?, title: String?): Long {
        val t = ((type ?: "") + " " + (title ?: "")).lowercase(Locale.ROOT)
        return when {
            listOf("wedding", "חתונ", "חופה", "נישואי", "sheva", "שבע ברכות").any { it in t } -> 240
            listOf("mitzvah", "מצוה", "מצווה", "engagement", "אירוסין", "וורט", "party").any { it in t } -> 180
            else -> 120
        }
    }

    private val FAMILY_WORD_BEFORE = Regex("^(\u05DC?\u05DE\u05E9\u05E4\u05D7\u05EA|\u05DE\u05E9\u05E4['\u05F3]|the\\s+|family\\s+|mr\\.?\\s+(and|&)\\s+mrs\\.?\\s+)\\s*", RegexOption.IGNORE_CASE)
    private val FAMILY_WORD_AFTER = Regex("\\s+(family|families)$", RegexOption.IGNORE_CASE)

    /** A family name as it should stand in a title: no "\u05DE\u05E9\u05E4\u05D7\u05EA" / "Family" / "the", no stray punctuation. */
    internal fun cleanFamily(raw: String?): String? {
        var n = raw?.trim() ?: return null
        n = n.replace(FAMILY_WORD_BEFORE, "").replace(FAMILY_WORD_AFTER, "")
        n = n.trim().trim(',', '.', '-', '\u2013', ':', ';').trim()
        return n.ifBlank { null }
    }

    /**
     * The title from the sides' family names only: "\u05D7\u05EA\u05D5\u05E0\u05D4: \u05DB\u05D4\u05DF - \u05DC\u05D5\u05D9" / "Wedding: Cohen - Levi", or
     * "Bar Mitzvah: Cohen". [families] (the model's list, groom's side first) is used when it has names, else the honorees' last
     * names. The same family twice (both sides, or two spellings differing only in case) shows once. The label is in Hebrew when
     * the names are. Null when no family name was read. Pure, so it is unit-tested.
     */
    internal fun familiesTitle(type: String?, families: List<String?>, honoreeLastNames: List<String?>): String? {
        val fromFamilies = families.mapNotNull { cleanFamily(it) }
        val names = (fromFamilies.ifEmpty { honoreeLastNames.mapNotNull { cleanFamily(it) } })
            .distinctBy { it.lowercase(Locale.ROOT) }
        if (names.isEmpty()) return null
        val hebrew = names.any { n -> n.any { it in '\u05D0'..'\u05EA' } }
        val label = when (type?.lowercase(Locale.ROOT)) {
            "wedding" -> if (hebrew) "\u05D7\u05EA\u05D5\u05E0\u05D4" else "Wedding"
            "bar_mitzvah" -> if (hebrew) "\u05D1\u05E8 \u05DE\u05E6\u05D5\u05D4" else "Bar Mitzvah"
            "bat_mitzvah" -> if (hebrew) "\u05D1\u05EA \u05DE\u05E6\u05D5\u05D4" else "Bat Mitzvah"
            "bris" -> if (hebrew) "\u05D1\u05E8\u05D9\u05EA" else "Bris"
            "sheva_brachos" -> if (hebrew) "\u05E9\u05D1\u05E2 \u05D1\u05E8\u05DB\u05D5\u05EA" else "Sheva Brachos"
            "engagement" -> if (hebrew) "\u05D0\u05D9\u05E8\u05D5\u05E1\u05D9\u05DF" else "Engagement"
            else -> null
        }
        val joined = names.joinToString(" - ")
        return if (label != null) "$label: $joined" else joined
    }

    private fun stringsOf(a: JSONArray?): List<String?> =
        if (a == null) emptyList() else (0 until a.length()).map { i -> if (a.isNull(i)) null else a.optString(i) }

    fun resolve(o: JSONObject, s: AppSettings, defaultDay: LocalDate?, id: String, image: File?): ScanResult {
        val review = mutableListOf<String>()
        val today = LocalDate.now()

        if (!o.optBoolean("legible", true)) review += "The photo was hard to read. Check every field."
        val unsureArr = o.optJSONArray("uncertain_fields")
        val unsure = if (unsureArr == null) emptyList() else (0 until unsureArr.length()).mapNotNull { i -> unsureArr.optString(i).takeIf { v -> v.isNotBlank() } }
        if (unsure.isNotEmpty()) review += "The scanner wasn't sure about: " + unsure.joinToString(", ") { it.replace('_', ' ') } + "."

        val type = o.str("event_type")
        val modelTitle = o.str("title")
        val honorees = o.optJSONArray("honorees")
        val people = if (honorees == null) emptyList() else (0 until honorees.length()).mapNotNull { honorees.optJSONObject(it) }
        val namesTitle = if (s.inviteLastFirst) {
            familiesTitle(type, stringsOf(o.optJSONArray("families")), people.map { it.str("last_name") })
        } else null
        val title = namesTitle ?: modelTitle ?: type?.replace('_', ' ')?.replaceFirstChar { it.uppercase() }
        if (title == null) review += "No title found: add one."
        val hebRaw = o.str("hebrew_date_raw")
        val weekdayRaw = o.str("weekday_raw")
        val weekdayNum = if (o.has("weekday") && !o.isNull("weekday")) o.optInt("weekday", 0) else null
        val weekday = InviteDates.parseWeekday(weekdayRaw) ?: InviteDates.weekdayFromNumber(weekdayNum)
        val eveningMarker = o.optBoolean("evening_marker", false) || InviteDates.hasEveningMarker(hebRaw, weekdayRaw)
        val start = InviteDates.parseTime(o.str("start_time"))
        var end = InviteDates.parseTime(o.str("end_time"))

        // ---- civil date printed on the card
        val printed: LocalDate? = o.str("civil_date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val civil: LocalDate? = if (printed != null && !o.optBoolean("civil_year_printed", true)) {
            // Year not printed: recompute locally instead of trusting the model's year.
            val month = printed.month
            val dom = printed.dayOfMonth
            var c = runCatching { LocalDate.of(today.year, month, dom) }.getOrNull() ?: printed
            if (c.isBefore(today)) c = c.plusYears(1)
            review += "Year not printed: assumed ${c.year}."
            c
        } else {
            printed
        }

        // ---- Hebrew date, converted locally
        val h = InviteDates.parseHebrew(hebRaw)
        if (hebRaw != null && h == null) review += "Couldn't read the Hebrew date \u201C$hebRaw\u201D: check the date."
        val hebDay: LocalDate? = when {
            h == null -> null
            h.year != null -> InviteDates.toCivil(h, h.year)
            else -> InviteDates.upcoming(h, today)
        }
        if (h != null) {
            if (hebDay == null) review += "\u201C$hebRaw\u201D doesn't exist in that year (that month has 29 days): check the date."
            else if (h.year == null) review += "Hebrew year not printed: assumed the coming \u201C$hebRaw\u201D (${fmt(hebDay)})."
        }
        step("Dates: printed ${civil ?: "none"}, Hebrew \u201C${hebRaw ?: "none"}\u201D \u2192 ${hebDay ?: "none"}, weekday ${weekday ?: "none"}, evening $eveningMarker")

        // ---- pick the date. A Hebrew date starts the evening before, so both are possible.
        val date: LocalDate
        when {
            civil != null && hebDay != null -> {
                date = civil
                val ok = civil == hebDay || (civil == hebDay.minusDays(1) && (eveningMarker || (start != null && afterShkiah(civil, start, s))))
                if (!ok) review += "The two dates on the card don't match: ${fmt(civil)} is ${hebOf(civil)}, but the card also says \u201C$hebRaw\u201D (${fmt(hebDay)}). Using ${fmt(civil)}."
            }
            civil != null -> date = civil
            hebDay != null -> {
                val evening = hebDay.minusDays(1)
                date = when {
                    weekday != null && hebDay.dayOfWeek == weekday -> hebDay
                    weekday != null && evening.dayOfWeek == weekday -> {
                        review += "\u201C$hebRaw\u201D begins the evening before; the card's ${dayName(weekday)} means ${fmt(evening)}."
                        evening
                    }
                    eveningMarker -> {
                        review += "The card says it's the night of \u201C$hebRaw\u201D, which begins the evening before: ${fmt(evening)}."
                        evening
                    }
                    else -> hebDay
                }
                if (weekday != null && date.dayOfWeek != weekday) {
                    review += "The weekday on the card (${dayName(weekday)}) doesn't match \u201C$hebRaw\u201D (${fmt(hebDay)}): check the date."
                }
                if (date == hebDay && weekday == null && !eveningMarker && start != null && afterShkiah(hebDay, start, s)) {
                    review += "Evening event: some invitations give the Hebrew date that starts that night, which would be ${fmt(evening)}. Using ${fmt(hebDay)}."
                }
            }
            else -> {
                date = defaultDay ?: today
                review += "No date found on the invitation: set the date."
            }
        }
        if (civil != null && weekday != null && civil.dayOfWeek != weekday) {
            review += "The weekday on the card (${dayName(weekday)}) doesn't match ${fmt(civil)}: check the date."
        }
        if (date.isBefore(today)) review += "This date has already passed."

        // ---- times
        if (start == null) {
            review += "No time found: saved as all-day. Turn off \u201CAll day\u201D to set a time."
            end = null
        } else {
            val e0 = end
            if (e0 == null) {
                val mins = defaultLengthMinutes(type, title)
                val e = start.plusMinutes(mins)
                end = if (e.isBefore(start)) LocalTime.of(23, 59) else e
                review += "End time not printed: assumed ${mins / 60} hours."
            } else if (!e0.isAfter(start)) {
                review += "It ends after midnight ($e0); the end is set to 11:59 PM."
                end = LocalTime.of(23, 59)
            }
            if (start.hour < 7) review += "Check the time: $start is very early. AM/PM may have been misread."
        }

        // ---- notes: everything on the card that isn't a field, full schedule kept
        val lines = mutableListOf<String>()
        hebRaw?.let { lines += it }
        o.str("civil_date_raw")?.let { if (it != hebRaw) lines += it }
        val sched = o.optJSONArray("schedule")
        if (sched != null && sched.length() > 0) {
            for (i in 0 until sched.length()) {
                val item = sched.optJSONObject(i) ?: continue
                val label = item.str("label") ?: item.str("raw") ?: continue
                val t = InviteDates.parseTime(item.str("time"))
                lines += "\u2022 " + label + (if (t != null) "  $t" else "")
            }
        }
        // The full names stay in the notes, since the title now has the family names only.
        val fullNames = people.mapNotNull { p -> listOfNotNull(p.str("first_name"), p.str("last_name")).joinToString(" ").ifBlank { null } }.distinct()
        if (namesTitle != null && fullNames.isNotEmpty()) lines += fullNames.joinToString(" & ")
        o.str("hosts")?.let { lines += it }
        o.str("phone")?.let { lines += "\u260E " + it }
        o.str("notes")?.let { lines += it }
        if (namesTitle != null && modelTitle != null && modelTitle != namesTitle) lines += modelTitle
        lines += "(From a scanned invitation)"

        val location = listOfNotNull(o.str("venue"), o.str("address")).joinToString(", ")
        val draft = CustomEvent(
            id = id,
            title = title ?: "",
            date = date,
            start = start,
            end = if (start == null) null else end,
            notes = lines.joinToString("\n"),
            showInClock = true,
            location = location,
            imagePath = image?.absolutePath ?: "",
            hebrewDateRaw = hebRaw ?: "",
        )
        return ScanResult(draft, review.distinct())
    }
}
