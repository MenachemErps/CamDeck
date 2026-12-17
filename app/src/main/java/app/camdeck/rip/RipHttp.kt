package app.camdeck.rip

import app.camdeck.util.HttpException
import app.camdeck.util.NetRead
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * A small GET helper for MusicBrainz and the Cover Art Archive: it sends a polite User-Agent, stops at a size limit and
 * follows redirects (the cover art service always answers with one) but only to encrypted addresses.
 */
object RipHttp {
    const val USER_AGENT = "CamDeck/1.0 (personal home display)"
    private val SECURE = "https" + ":" + "//"

    fun get(url: String, accept: String? = null, timeoutMs: Int = 20_000, maxBytes: Int = 12 * 1024 * 1024): ByteArray {
        var current = url
        for (hop in 0..5) {
            val c = URL(current).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000
            c.readTimeout = timeoutMs
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", USER_AGENT)
            if (accept != null) c.setRequestProperty("Accept", accept)
            try {
                val code = c.responseCode
                if (code in 300..399) {
                    val next = c.getHeaderField("Location") ?: throw IOException("A redirect had no address")
                    current = URL(URL(current), next).toString()
                    if (!current.startsWith(SECURE)) throw IOException("Refused a redirect to an unencrypted address")
                    continue
                }
                if (code !in 200..299) {
                    val body = try { c.errorStream?.let { NetRead.readCapped(it, NetRead.MAX_ERROR, cut = true) } } catch (_: Exception) { null }
                    throw HttpException(code, body.orEmpty().take(200), body.orEmpty().take(2000))
                }
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                c.inputStream.use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > maxBytes) throw IOException("The answer was too large")
                    }
                }
                return out.toByteArray()
            } finally {
                c.disconnect()
            }
        }
        throw IOException("Too many redirects")
    }
}
