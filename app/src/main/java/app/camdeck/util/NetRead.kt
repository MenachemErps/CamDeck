package app.camdeck.util

import java.io.IOException
import java.io.InputStream

/**
 * Reading a server's answer with a size limit (review BUG-5). No Android in here, so it can be tested.
 *
 * Answers used to be read whole with readText(), with no limit, so a broken or hostile server (or a wrong address that streams
 * forever) could run the tablet out of memory. Every text answer read through NetUtil goes through here now.
 */
object NetRead {
    /** Largest ordinary answer (characters): far more than any weather forecast or AI reply. */
    const val MAX_TEXT = 8 * 1024 * 1024
    /** Largest error answer kept (characters). Only the start is shown or logged anyway. */
    const val MAX_ERROR = 4000

    class TooLarge(max: Int) : IOException("The server's answer was larger than ${max / 1024} KB")

    /**
     * Reads [input] as UTF-8 text, at most [max] characters. Past that it throws [TooLarge], or with [cut] keeps the first [max]
     * characters and stops reading. The stream is always closed.
     */
    fun readCapped(input: InputStream, max: Int, cut: Boolean = false): String =
        input.bufferedReader(Charsets.UTF_8).use { r ->
            val sb = StringBuilder()
            val buf = CharArray(8192)
            while (true) {
                val n = r.read(buf)
                if (n < 0) break
                if (sb.length + n > max) {
                    if (cut) {
                        sb.append(buf, 0, max - sb.length)
                        break
                    }
                    throw TooLarge(max)
                }
                sb.append(buf, 0, n)
            }
            sb.toString()
        }

    /**
     * What to log for an address that couldn't be parsed (review BUG-4). Before, NetUtil.redact() returned the address as it was,
     * login and stream token included. Now any login is masked and everything after the host is cut.
     */
    fun redactUnparsed(url: String): String {
        val t = LogRedactor.redact(url.trim())
        val i = t.indexOf("://")
        if (i < 0) return "(address hidden)"
        val rest = t.substring(i + 3)
        val end = rest.indexOfAny(charArrayOf('/', '?', '#', ' ')).let { if (it < 0) rest.length else it }
        return t.substring(0, i + 3) + rest.substring(0, end) + if (end < rest.length) "/\u2026" else ""
    }
}
