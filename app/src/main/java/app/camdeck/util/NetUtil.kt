package app.camdeck.util

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL

/**
 * A server answered with an error. [code] is the HTTP status, [reason] the server's own short
 * message (when it sent one) and [body] the first part of its reply, for the log.
 */
class HttpException(val code: Int, val reason: String, val body: String) :
    IOException(if (reason.isBlank()) "HTTP $code" else "HTTP $code: $reason")

object NetUtil {
    data class Endpoint(val host: String, val port: Int)

    private fun reasonOf(body: String?): String =
        body?.let { Regex("\"message\"\\s*:\\s*\"([^\"]+)").find(it)?.groupValues?.get(1) }.orEmpty().take(240)

    /** SEC-4: plain http only to the home network ([CleartextRule]); every internet service CamDeck uses is https. */
    private fun requireSecure(url: String) {
        if (!CleartextRule.allowed(url)) throw IOException("Plain http to an internet address isn't allowed; https is needed.")
    }

    fun endpoint(url: String): Endpoint? {
        val u = try { Uri.parse(url.trim()) } catch (_: Exception) { return null }
        val host = u.host?.takeIf { it.isNotBlank() } ?: return null
        val port = if (u.port > 0) u.port else when (u.scheme?.lowercase()) {
            "rtsps" -> 322
            "http" -> 80
            "https" -> 443
            else -> 554
        }
        return Endpoint(host, port)
    }

    /** TCP connect test of the stream port. Returns null when reachable, or an error string. */
    suspend fun tcpProbe(ep: Endpoint, timeoutMs: Int = 3000): String? = withContext(Dispatchers.IO) {
        try {
            Socket().use { it.connect(InetSocketAddress(ep.host, ep.port), timeoutMs) }
            null
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        }
    }

    /**
     * Hide credentials and most of the stream token so logs can be shared safely. An address that can't be parsed is cut after
     * its host with any login masked ([NetRead.redactUnparsed]); before, it was returned as it was (review BUG-4).
     */
    fun redact(url: String): String {
        return try {
            val u = Uri.parse(url)
            val host = u.host ?: return NetRead.redactUnparsed(url)
            val port = if (u.port > 0) ":${u.port}" else ""
            val segs = u.pathSegments.joinToString("/") { s -> if (s.length > 6) s.take(4) + "\u2026" else s }
            "${u.scheme}://${if (u.userInfo != null) "***@" else ""}$host$port/$segs"
        } catch (_: Exception) {
            NetRead.redactUnparsed(url)
        }
    }

    fun isRtsps(url: String): Boolean = url.trim().startsWith("rtsps://", ignoreCase = true)

    /**
     * Turns an encrypted RTSPS link into the plain RTSP link for the same stream.
     *  - UniFi Protect shows rtsps://HOST:7441/TOKEN?enableSrtp; the plain stream is rtsp://HOST:7447/TOKEN.
     *  - Port 7441 becomes 7447. Any other explicit port is kept. With no port, the rtsp default (554) applies.
     *  - The enableSrtp parameter is removed; other query parameters are kept.
     * Returns null when the link is not rtsps://.
     */
    fun rtspsToRtsp(url: String): String? {
        val t = url.trim()
        if (!isRtsps(t)) return null
        var rest = t.substring("rtsps://".length)
        var query = ""
        val q = rest.indexOf('?')
        if (q >= 0) {
            query = rest.substring(q + 1)
            rest = rest.substring(0, q)
        }
        rest = rest.replaceFirst(Regex(":7441(?=/|$)"), ":7447")
        val kept = query.split('&').filter { p ->
            p.isNotBlank() && !p.substringBefore('=').equals("enableSrtp", ignoreCase = true)
        }
        return "rtsp://" + rest + if (kept.isEmpty()) "" else "?" + kept.joinToString("&")
    }

    /**
     * Puts a camera login into the address: rtsp://user:pass@host:554/path. Special characters
     * (@ : / # and so on) are encoded so they can't break the address. A login already typed into
     * the address is replaced when [user] is filled in, and kept when it is empty.
     *
     * The old login is found by the last "@" before any "?" or "#". Before, it was looked for only
     * before the first "/", so a typed-in password containing "/" (or an extra "@") wasn't removed
     * and the result had two logins in it.
     */
    fun withCredentials(url: String, user: String, pass: String): String {
        val t = url.trim()
        if (user.isBlank()) return t
        val i = t.indexOf("://")
        if (i < 0) return t
        val scheme = t.substring(0, i + 3)
        var rest = t.substring(i + 3)
        val end = rest.indexOfAny(charArrayOf('?', '#')).let { if (it < 0) rest.length else it }
        val at = if (end > 0) rest.lastIndexOf('@', end - 1) else -1
        if (at >= 0) rest = rest.substring(at + 1)
        val login = Uri.encode(user.trim(), null) + if (pass.isNotEmpty()) ":" + Uri.encode(pass, null) else ""
        return "$scheme$login@$rest"
    }

    /** The URL a camera will actually play, after optional rtsps -> rtsp conversion. */
    fun effectiveUrl(url: String, autoConvert: Boolean): String =
        if (autoConvert) rtspsToRtsp(url) ?: url.trim() else url.trim()

    /**
     * POST a JSON body and return the response. Used for the invitation scanner. [timeoutMs] is
     * long because vision models can take a while on a large photo. Secrets go in [headers], never
     * in the address, so they can't end up in an error message. The answer is read with a size cap ([NetRead], review BUG-5).
     * Plain http is refused unless the address is on the home network ([requireSecure], SEC-4).
     */
    suspend fun httpPostJson(url: String, body: String, headers: Map<String, String>, timeoutMs: Int = 120_000): String =
        withContext(Dispatchers.IO) {
            requireSecure(url)
            val bytes = body.toByteArray(Charsets.UTF_8)
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000
            c.readTimeout = timeoutMs
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("User-Agent", "CamDeck/1.0 (personal home display)")
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.setFixedLengthStreamingMode(bytes.size)
            try {
                c.outputStream.use { it.write(bytes) }
                val code = c.responseCode
                if (code !in 200..299) {
                    val err = try { c.errorStream?.let { NetRead.readCapped(it, NetRead.MAX_ERROR, cut = true) } } catch (_: Exception) { null }
                    throw HttpException(code, reasonOf(err), err.orEmpty().take(600))
                }
                NetRead.readCapped(c.inputStream, NetRead.MAX_TEXT)
            } finally {
                c.disconnect()
            }
        }

    /**
     * GET [url] and return the body. [headers] are added to (or replace) the defaults. The answer is read with a size cap.
     * Plain http is refused unless the address is on the home network ([requireSecure], SEC-4).
     */
    suspend fun httpGet(url: String, headers: Map<String, String> = emptyMap()): String = withContext(Dispatchers.IO) {
        requireSecure(url)
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 15_000
        c.setRequestProperty("User-Agent", "CamDeck/1.0 (personal home display)")
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        try {
            val code = c.responseCode
            if (code !in 200..299) {
                // Include the server's own short reason (Google and NWS explain bad keys or places).
                val body = try { c.errorStream?.let { NetRead.readCapped(it, NetRead.MAX_ERROR, cut = true) } } catch (_: Exception) { null }
                throw HttpException(code, reasonOf(body), body.orEmpty().take(600))
            }
            NetRead.readCapped(c.inputStream, NetRead.MAX_TEXT)
        } finally {
            c.disconnect()
        }
    }
}
