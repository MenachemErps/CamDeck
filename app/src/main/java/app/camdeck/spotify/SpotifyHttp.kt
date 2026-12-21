package app.camdeck.spotify

import app.camdeck.util.CleartextRule
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/** One answer from Spotify. [retryAfterSec] is the `Retry-After` header (0 when absent). [code] is the HTTP status. */
data class SpotifyResponse(val code: Int, val body: String, val retryAfterSec: Int)

/**
 * Every call to Spotify goes through here, over the one [OkHttpClient] of the app's Spotify code (a second client would be a second
 * TLS handshake on the first tap, section 11.2). The calls run on an IO thread and check the address with [CleartextRule] first.
 *
 * A network error is not caught here: callers catch it. Nothing in here puts an answer, an address or a header into an exception
 * message, so a token can't end up in a log through it.
 */
object SpotifyHttp {
    /** The most of an answer that is read. Spotify's biggest answers (50 albums) are far below this. */
    private const val MAX_BODY_BYTES = 512 * 1024
    private const val CONNECT_TIMEOUT_SEC = 10L
    private const val READ_TIMEOUT_SEC = 15L
    /** The whole call, from connecting to the last byte of the answer: a stalled answer can't hold a command or a load for long. */
    private const val CALL_TIMEOUT_SEC = 30L
    private const val READ_CHUNK = 8 * 1024
    private val JSON = "application/json".toMediaType()

    private val client = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_SEC, TimeUnit.SECONDS)
        .callTimeout(CALL_TIMEOUT_SEC, TimeUnit.SECONDS)
        .build()

    suspend fun get(url: String, bearer: String?): SpotifyResponse = exec(url, bearer) { it.get() }

    /** PUT or POST. An empty body is sent when [jsonBody] is null (Spotify's pause, next and previous calls have none). */
    suspend fun send(method: String, url: String, bearer: String?, jsonBody: String?): SpotifyResponse =
        exec(url, bearer) { it.method(method, (jsonBody ?: "").toRequestBody(if (jsonBody == null) null else JSON)) }

    /** A form post (`application/x-www-form-urlencoded`), used only for the token calls. */
    suspend fun postForm(url: String, fields: Map<String, String>): SpotifyResponse {
        val form = FormBody.Builder()
        for ((k, v) in fields) form.add(k, v)
        val body = form.build()
        return exec(url, null) { it.post(body) }
    }

    private suspend fun exec(url: String, bearer: String?, shape: (Request.Builder) -> Request.Builder): SpotifyResponse {
        CleartextRule.requireAllowed(url)
        val request = build(url, bearer, shape)
        return withContext(Dispatchers.IO) {
            ensureActive()
            val call = client.newCall(request)
            // A cancelled coroutine cancels the call at once, so it doesn't wait out the timeout (and a cancelled command
            // doesn't keep the command lock until then). Same pattern as ProtectClips.
            try {
                coroutineScope {
                    val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
                        try { awaitCancellation() } finally { call.cancel() }
                    }
                    try {
                        call.execute().use { r ->
                            val retry = r.header("Retry-After")?.trim()?.toIntOrNull()?.coerceAtLeast(0) ?: 0
                            SpotifyResponse(r.code, readText(r.body), retry)
                        }
                    } finally { watcher.cancel() }
                }
            } catch (e: IOException) {
                // The call was cancelled by the watcher: that is a cancellation (thrown here), not a network failure for the caller.
                ensureActive()
                throw e
            }
        }
    }

    /** OkHttp's own complaint about a bad address or header repeats the address or the token, so it is replaced by a fixed sentence. */
    private fun build(url: String, bearer: String?, shape: (Request.Builder) -> Request.Builder): Request =
        try {
            val b = Request.Builder().url(url)
            if (bearer != null) b.header("Authorization", "Bearer $bearer")
            shape(b).build()
        } catch (_: IllegalArgumentException) {
            throw IOException("Spotify call couldn't be built")
        }

    /** The answer as text, never more than [MAX_BODY_BYTES]: a longer one is refused, not cut (a cut answer would be bad JSON). */
    private fun readText(body: ResponseBody?): String {
        if (body == null) return ""
        val out = ByteArrayOutputStream()
        val buf = ByteArray(READ_CHUNK)
        body.byteStream().use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (out.size() + n > MAX_BODY_BYTES) throw IOException("Spotify's answer was too long")
                out.write(buf, 0, n)
            }
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }
}
