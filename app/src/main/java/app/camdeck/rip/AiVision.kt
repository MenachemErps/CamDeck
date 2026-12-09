package app.camdeck.rip

import app.camdeck.data.AiKeys
import app.camdeck.data.AppSettings
import app.camdeck.data.VisionProvider
import app.camdeck.info.InviteScanner
import app.camdeck.util.EventLog
import app.camdeck.util.HttpException
import app.camdeck.util.NetBudget
import app.camdeck.util.NetUtil
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Base64
import kotlin.coroutines.cancellation.CancellationException

/**
 * Asks the AI service already set up for CamDeck (the main key, then each backup key, exactly like the invitation scanner and
 * the Fact and Vort buttons) to read a photo of a CD case, or to guess an album from a folder name. The answer is only ever a
 * guess: it is checked against MusicBrainz and shown to you before anything is saved with those names.
 */
object AiVision {
    data class Guess(
        val artist: String,
        val album: String,
        val year: String,
        val tracks: List<String>,
        val confidence: String,
        val notes: String,
    ) {
        val usable: Boolean get() = artist.isNotBlank() && album.isNotBlank()
    }

    class AiException(message: String) : Exception(message)

    private const val TIMEOUT_MS = 90_000
    private val SECURE = "https" + ":" + "//"
    private val OPENAI_HOST = listOf("api", "openai", "com").joinToString(".")
    private val GEMINI_HOST = listOf("generativelanguage", "googleapis", "com").joinToString(".")
    private val ANTHROPIC_HOST = listOf("api", "anthropic", "com").joinToString(".")
    private val OPENROUTER_HOST = listOf("openrouter", "ai").joinToString(".")

    // ------------------------------------------------------------ parsing (no network, so it can be tested)

    /** "3. Title" and "3) Title" lose their number; a title that merely starts with digits ("1984") is left alone. */
    fun cleanTitle(t: String): String = t.trim().replace(Regex("^\\s*\\d{1,3}\\s*[.)\\-:]\\s*"), "").trim()

    fun parseGuess(o: JSONObject): Guess {
        fun str(k: String): String = if (o.isNull(k)) "" else o.optString(k).trim()
        val tracks = ArrayList<String>()
        val a = o.optJSONArray("tracks")
        if (a != null) {
            for (i in 0 until a.length()) tracks += if (a.isNull(i)) "" else cleanTitle(a.optString(i))
        }
        val year = Regex("(19|20)\\d{2}").find(str("year"))?.value ?: ""
        return Guess(str("artist"), str("album"), year, tracks, str("confidence").lowercase(), str("notes"))
    }

    // ------------------------------------------------------------ prompts

    private fun photoSystem(): String = """
You identify music albums from a photo of a CD case, booklet or disc, for a family's music library.

Reply with ONLY one JSON object, no markdown:
{"artist": "...", "album": "...", "year": "YYYY or empty", "tracks": ["title 1", "title 2"], "confidence": "high | medium | low", "notes": "one short sentence"}

Rules:
- Copy the artist and album exactly as printed. Keep Hebrew, Yiddish and other scripts as printed; do not translate or transliterate.
- List "tracks" only if the track list is printed and readable in the photo, in order, without the track numbers. Otherwise return an empty list. Never recall track titles from memory.
- If you recognise the album but the photo does not show everything, you may fill in artist, album and year from the album you recognise, and say so in notes.
- If the photo is not a music item or cannot be read, return empty strings and say why in notes.
- Never invent a name, a year or a track.
""".trimIndent()

    private fun photoUser(trackCount: Int): String =
        "This is a photo of a CD or its case. The disc has $trackCount audio tracks. Identify the album."

    private fun folderSystem(): String = """
You help name music folders copied from a USB drive. You are given a folder name and some file names. Work out the artist, album and year only when the names make it clear.

Reply with ONLY one JSON object, no markdown:
{"artist": "...", "album": "...", "year": "YYYY or empty", "tracks": [], "confidence": "high | medium | low", "notes": "one short sentence"}

Rules:
- Keep Hebrew and other scripts as written. Never invent a name; leave a field empty when unsure.
- Always return an empty tracks list.
""".trimIndent()

    // ------------------------------------------------------------ entry points

    suspend fun identifyPhoto(s: AppSettings, jpeg: ByteArray, trackCount: Int): Guess =
        parseGuess(ask(s, photoSystem(), photoUser(trackCount), jpeg, "album photo"))

    suspend fun identifyFolder(s: AppSettings, folder: String, files: List<String>): Guess {
        val user = "Folder: $folder\nFiles:\n" + files.take(40).joinToString("\n")
        return parseGuess(ask(s, folderSystem(), user, null, "folder name"))
    }

    // ------------------------------------------------------------ AI call (same order and rest rules as the other AI features)

    private suspend fun ask(s: AppSettings, system: String, user: String, jpeg: ByteArray?, what: String): JSONObject {
        val routes = AiKeys.routes(s)
        if (routes.isEmpty()) throw AiException("Set up an AI key first: Settings \u2192 AI & API keys.")
        var lastMsg = ""
        for ((i, r) in routes.withIndex()) {
            val isLast = i == routes.lastIndex
            val resting = AiKeys.restingFor(r)
            if (resting != null && !isLast) {
                EventLog.log("Rip", "Skipping ${r.name} ($resting)")
                continue
            }
            val rs = r.applyTo(s)
            EventLog.log("Rip", "Asking $r about the $what")
            var attempt = 1
            while (true) {
                try {
                    NetBudget.awaitQuiet()
                    val text = callOnce(rs, r.key, r.modelOrDefault, system, user, jpeg)
                    val o = InviteScanner.extractJson(text) ?: throw AiException("The answer couldn't be read. Try again.")
                    AiKeys.markOk(r)
                    return o
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (isLast && attempt < 2 && e is HttpException && (e.code == 429 || e.code >= 500)) {
                        attempt++
                        delay(4_000)
                        continue
                    }
                    AiKeys.markFailed(r, e)
                    lastMsg = AiKeys.scrub(friendly(e, rs), s)
                    EventLog.log("Rip", "${r.name} failed: $lastMsg")
                    break
                }
            }
        }
        throw AiException(if (routes.size > 1) "No AI service answered. Last error: $lastMsg" else lastMsg)
    }

    private fun friendly(e: Throwable, s: AppSettings): String {
        val p = s.visionProvider.label
        return when (e) {
            is AiException -> e.message ?: "Something went wrong."
            is HttpException -> when (e.code) {
                401, 403 -> "$p refused the API key (${e.code}). Check it in Settings \u2192 AI & API keys."
                402 -> "$p says the account has no credits (402)."
                404 -> "$p doesn't know the model set in Settings \u2192 AI & API keys (404)."
                429 -> "$p is busy or the quota is used up (429)."
                in 500..599 -> "$p had a server problem (${e.code})."
                else -> "$p answered with an error (${e.code}): ${e.reason}"
            }
            is SocketTimeoutException -> "$p didn't answer in time."
            is UnknownHostException -> "No internet, or a filter is blocking $p."
            else -> "${e.javaClass.simpleName}: ${e.message ?: "no details"}"
        }
    }

    private suspend fun callOnce(s: AppSettings, key: String, model: String, system: String, user: String, jpeg: ByteArray?): String {
        val b64 = jpeg?.let { Base64.getEncoder().encodeToString(it) }
        return when (s.visionProvider) {
            VisionProvider.OPENAI, VisionProvider.OPENROUTER -> {
                val content: Any = if (b64 == null) user else JSONArray()
                    .put(JSONObject().put("type", "text").put("text", user))
                    .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$b64")))
                val messages = JSONArray()
                    .put(JSONObject().put("role", "system").put("content", system))
                    .put(JSONObject().put("role", "user").put("content", content))
                if (s.visionProvider == VisionProvider.OPENAI) {
                    val body = JSONObject().put("model", model).put("response_format", JSONObject().put("type", "json_object")).put("messages", messages)
                    val res = JSONObject(NetUtil.httpPostJson(SECURE + OPENAI_HOST + "/v1/chat/completions", body.toString(),
                        mapOf("Authorization" to "Bearer " + key), TIMEOUT_MS))
                    res.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content")
                } else {
                    val body = JSONObject().put("model", model).put("max_tokens", 2000).put("temperature", 0.1).put("messages", messages)
                    val res = JSONObject(NetUtil.httpPostJson(SECURE + OPENROUTER_HOST + "/api/v1/chat/completions", body.toString(),
                        mapOf("Authorization" to "Bearer " + key, "X-Title" to "CamDeck"), TIMEOUT_MS))
                    res.optJSONObject("error")?.let { err ->
                        throw HttpException(err.optInt("code", 502), err.optString("message"), err.toString().take(600))
                    }
                    res.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
                        .ifBlank { throw AiException("OpenRouter returned an empty answer.") }
                }
            }
            VisionProvider.GEMINI -> {
                val parts = JSONArray().put(JSONObject().put("text", user))
                if (b64 != null) parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", b64)))
                val body = JSONObject()
                    .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
                    .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
                    .put("generationConfig", JSONObject().put("responseMimeType", "application/json").put("temperature", 0.1))
                val url = SECURE + GEMINI_HOST + "/v1beta/models/" + model + ":generateContent"
                val res = JSONObject(NetUtil.httpPostJson(url, body.toString(), mapOf("x-goog-api-key" to key), TIMEOUT_MS))
                val out = res.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                    ?: throw AiException("Gemini returned no answer.")
                (0 until out.length()).map { out.getJSONObject(it) }.filter { !it.optBoolean("thought", false) }.joinToString("") { it.optString("text") }
            }
            VisionProvider.ANTHROPIC -> {
                val content = JSONArray()
                if (b64 != null) content.put(JSONObject().put("type", "image")
                    .put("source", JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", b64)))
                content.put(JSONObject().put("type", "text").put("text", user))
                val body = JSONObject().put("model", model).put("max_tokens", 2000).put("system", system)
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
                val res = JSONObject(NetUtil.httpPostJson(SECURE + ANTHROPIC_HOST + "/v1/messages", body.toString(),
                    mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"), TIMEOUT_MS))
                val arr = res.getJSONArray("content")
                (0 until arr.length()).map { arr.getJSONObject(it) }.filter { it.optString("type") == "text" }.joinToString("") { it.optString("text") }
            }
        }
    }
}
