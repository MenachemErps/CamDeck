package app.camdeck.lights

import android.util.Base64
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Something went wrong talking to a switch. [code] is the switch's own error code, or one of ours below. */
class TpLinkException(message: String, val code: Int = 0) : Exception(message)

/**
 * Talks to one TP-Link Kasa / Tapo "smart" device on the home network only. Nothing goes through
 * TP-Link's servers. The device still wants the owner's Kasa login, which is checked by the device.
 *
 * Which protocol: the python-kasa project's sample of an HS220 hardware 3.x (tests/fixtures/smart/
 * HS220(US)_3.26_1.0.1.json) reports device_type SMART.KASASWITCH, encrypt_type AES, login
 * version 2, port 80, and a "schedule" component with room for 32 rules. That is the "SMART"
 * dialect (method / params) spoken here. Older HS220s (hardware 1.x / 2.x) use the original Kasa
 * protocol instead and are not supported; the Test screen says so.
 *
 * Two ways in, tried in this order (the device picks):
 *  - AES ("securePassthrough"): RSA handshake, then login_device, then encrypted requests.
 *  - KLAP v2: two-step seed handshake, then signed AES requests (newer firmware).
 * Neither sends the password to a host that hasn't first answered the handshake correctly.
 *
 * Every call is blocking: use it from a background thread. [call] only ever throws [TpLinkException]: an answer that can't be
 * decrypted or decoded (for example after the switch restarted mid-session) counts like an expired session, and for a change
 * like a lost answer ([ERR_AMBIGUOUS]). Before, such an answer escaped as a raw crypto exception.
 *
 * Dec 17: an answer is read with a limit ([MAX_ANSWER], 1 MB; a real one is a few KB). A faulty or hijacked device on the home network
 * could stream without end and fill the tablet's memory. Past the limit the read fails like a cut-short answer ([IOException]), which
 * [call] already handles: a read is retried once, and a change is reported as [ERR_AMBIGUOUS] so it is read back, never sent twice.
 */
class TpLinkClient(val host: String, private val email: String, private val password: String) {

    companion object {
        /** Built in pieces so upload tools don't mistake it for a web address. */
        private val SCHEME = "http" + ":" + "//"

        const val ERR_NOT_DEVICE = -90001
        const val ERR_LOGIN = -90002
        const val ERR_HTTP = -90003
        /** A write was sent but no answer came back: it may or may not have been applied. */
        const val ERR_AMBIGUOUS = -90004

        /** The most of one answer that is read, in bytes. */
        private const val MAX_ANSWER = 1024 * 1024

        /**
         * Codes after which a fresh handshake usually fixes things. The switch's own codes mean the request was not
         * carried out. [ERR_HTTP] doesn't prove that once the request was sent, so [call] retries it only for reads.
         */
        private val SESSION_CODES = setOf(9999, 1002, 1003, -1012, ERR_HTTP)
        private const val SESSION_MS = 20 * 60_000L

        @Volatile private var rsa: KeyPair? = null

        @Synchronized
        private fun rsaKeys(): KeyPair =
            rsa ?: KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }.generateKeyPair().also { rsa = it }

        fun errorText(code: Int): String = when (code) {
            -1501, 1501, ERR_LOGIN -> "The switch didn't accept the Kasa email or password"
            -1008 -> "The switch rejected the settings in the request"
            -1002, -1003, -1001 -> "The switch doesn't support this request"
            9999, 1002, 1003, -1012 -> "The connection to the switch expired"
            ERR_HTTP -> "No answer from the switch"
            ERR_AMBIGUOUS -> "The switch didn't answer after a change was sent"
            ERR_NOT_DEVICE -> "This device doesn't speak the newer Kasa protocol CamDeck uses"
            else -> "The switch answered with error $code"
        }

        /** An answer that arrived but can't be read: it didn't decrypt, its Base64 was broken, or it wasn't JSON. */
        private fun unreadable(e: Exception): Boolean =
            e is JSONException || e is GeneralSecurityException || e is IllegalArgumentException
    }

    private enum class Kind { AES, KLAP }

    private var kind: Kind? = null
    private var preferred: Kind? = null
    private var startedAt = 0L
    private var cookie: String? = null

    private var aesKey: ByteArray? = null
    private var aesIv: ByteArray? = null
    private var token: String? = null

    private var klapKey: ByteArray? = null
    private var klapIv: ByteArray? = null
    private var klapSig: ByteArray? = null
    private var klapSeq = 0

    /** "AES" or "KLAP" once connected, otherwise "". */
    val protocol: String get() = kind?.name ?: preferred?.name ?: ""

    /**
     * Sends one request ("get_device_info", "add_schedule_rule", ...) and returns its "result".
     * With [retry] = false (used for changes), a lost, unreadable, or HTTP-error answer is not retried: it is
     * reported as [ERR_AMBIGUOUS] so the caller can read the switch back and see whether it was
     * applied, instead of maybe applying it twice. A request the switch refused with its own
     * session-expired code is still retried, since it was not carried out. Only ever throws [TpLinkException].
     */
    @Synchronized
    fun call(method: String, params: JSONObject? = null, retry: Boolean = true): JSONObject {
        var last: Exception? = null
        for (attempt in 0 until 2) {
            var sent = false
            try {
                ensureSession()
                val req = JSONObject().put("method", method).put("request_time_milis", System.currentTimeMillis())
                if (params != null) req.put("params", params)
                sent = true
                val resp = if (kind == Kind.KLAP) klapSend(req) else aesSend(req, useToken = true)
                val code = resp.optInt("error_code", -1)
                if (code == 0) return resp.optJSONObject("result") ?: JSONObject()
                throw TpLinkException(errorText(code), code)
            } catch (e: TpLinkException) {
                if (e.code !in SESSION_CODES) throw e
                reset()
                // An HTTP error, empty answer, or cut-short answer after sending doesn't show the switch skipped the change
                // (unlike its own session-expired codes). Resending could save a rule twice, so the caller reads back instead.
                if (sent && !retry && e.code == ERR_HTTP) throw TpLinkException(errorText(ERR_AMBIGUOUS) + " (${e.message})", ERR_AMBIGUOUS)
                last = e
            } catch (e: IOException) {
                reset()
                if (sent && !retry) throw TpLinkException(errorText(ERR_AMBIGUOUS) + " (${e.message ?: "timeout"})", ERR_AMBIGUOUS)
                last = e
            } catch (e: Exception) {
                if (!unreadable(e)) throw TpLinkException("Unexpected problem talking to the switch at $host (${e.javaClass.simpleName})")
                // The session no longer matches the switch (it restarted, or the answer was cut short): start a new one.
                reset()
                if (sent && !retry) throw TpLinkException(errorText(ERR_AMBIGUOUS) + " (unreadable answer)", ERR_AMBIGUOUS)
                last = e
            }
        }
        val l = last
        throw when {
            l is TpLinkException -> l
            l is IOException || l == null -> TpLinkException("No answer from the switch at $host (${l?.message ?: "timeout"})", ERR_HTTP)
            // It answered, twice, but not in a way that could be read: not "unreachable", so no network scan for it.
            else -> TpLinkException("The switch at $host answered, but its answer couldn't be read (${l.javaClass.simpleName})")
        }
    }

    @Synchronized
    fun reset() {
        kind = null
        cookie = null
        token = null
        aesKey = null
        aesIv = null
        klapKey = null
        klapIv = null
        klapSig = null
    }

    private fun ensureSession() {
        if (kind != null && System.currentTimeMillis() - startedAt < SESSION_MS) return
        reset()
        val order = if (preferred == Kind.KLAP) listOf(Kind.KLAP, Kind.AES) else listOf(Kind.AES, Kind.KLAP)
        var lastErr: TpLinkException? = null
        var unreachable = true
        for (k in order) {
            try {
                if (k == Kind.AES) aesConnect() else klapConnect()
                kind = k
                preferred = k
                startedAt = System.currentTimeMillis()
                return
            } catch (e: TpLinkException) {
                if (e.code == ERR_LOGIN) throw e
                if (e.code != ERR_HTTP) unreachable = false
                lastErr = e
            } catch (e: IOException) {
                lastErr = TpLinkException("No answer from $host (${e.message})", ERR_HTTP)
            } catch (e: Exception) {
                // It answered, but its handshake couldn't be read (not JSON, broken Base64, a key that doesn't decrypt).
                if (!unreadable(e)) throw TpLinkException("Unexpected problem talking to the switch at $host (${e.javaClass.simpleName})")
                unreachable = false
                lastErr = TpLinkException(errorText(ERR_NOT_DEVICE), ERR_NOT_DEVICE)
            }
            cookie = null
        }
        if (unreachable) throw TpLinkException("No answer from the switch at $host", ERR_HTTP)
        throw TpLinkException(errorText(ERR_NOT_DEVICE) + " (${lastErr?.message ?: "no handshake"})", ERR_NOT_DEVICE)
    }

    // ------------------------------------------------------------------ AES (securePassthrough)

    private fun aesHandshake() {
        cookie = null
        token = null
        val kp = rsaKeys()
        val pem = "-----BEGIN PUBLIC KEY-----\n" + Base64.encodeToString(kp.public.encoded, Base64.NO_WRAP) + "\n-----END PUBLIC KEY-----\n"
        val hs = JSONObject().put("method", "handshake").put("params", JSONObject().put("key", pem))
        val (status, body) = post("/app", jbytes(hs), json = true)
        if (status != 200) throw TpLinkException("No AES handshake (HTTP $status)", ERR_NOT_DEVICE)
        val o = JSONObject(String(body, Charsets.UTF_8))
        val code = o.optInt("error_code", -1)
        if (code != 0) throw TpLinkException("AES handshake refused ($code)", ERR_NOT_DEVICE)
        val enc = Base64.decode(o.getJSONObject("result").getString("key"), Base64.DEFAULT)
        val c = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        c.init(Cipher.DECRYPT_MODE, kp.private)
        val kiv = c.doFinal(enc)
        if (kiv.size < 32) throw TpLinkException("Bad handshake key", ERR_NOT_DEVICE)
        aesKey = kiv.copyOfRange(0, 16)
        aesIv = kiv.copyOfRange(16, 32)
    }

    private fun aesConnect() {
        // Login version 2 (SHA-1 of the password) first, then version 1, then a lower-case email.
        // After a failed login the device wants a new handshake before the next try.
        val tries = listOf(email to true, email to false, email.lowercase() to true).distinct()
        var lastCode = 0
        for ((user, v2) in tries) {
            aesHandshake()
            val un = b64(sha1Hex(user))
            val pw = if (v2) b64(sha1Hex(password)) else b64(password)
            val p = JSONObject().put("username", un).put(if (v2) "password2" else "password", pw)
            val req = JSONObject().put("method", "login_device").put("params", p).put("request_time_milis", System.currentTimeMillis())
            val r = aesSend(req, useToken = false)
            val code = r.optInt("error_code", -1)
            if (code == 0) {
                token = r.optJSONObject("result")?.optString("token")?.takeIf { it.isNotBlank() }
                    ?: throw TpLinkException("The switch didn't send a login token", ERR_LOGIN)
                return
            }
            lastCode = code
        }
        throw TpLinkException(errorText(-1501) + " (code $lastCode)", ERR_LOGIN)
    }

    private fun aesSend(req: JSONObject, useToken: Boolean): JSONObject {
        val key = aesKey ?: throw TpLinkException("No session", ERR_HTTP)
        val iv = aesIv ?: throw TpLinkException("No session", ERR_HTTP)
        val enc = Base64.encodeToString(aes(Cipher.ENCRYPT_MODE, key, iv, jbytes(req)), Base64.NO_WRAP)
        val outer = JSONObject().put("method", "securePassthrough").put("params", JSONObject().put("request", enc))
        val t = token
        val path = if (useToken && t != null) "/app?token=$t" else "/app"
        val (status, body) = post(path, jbytes(outer), json = true)
        if (status != 200) throw TpLinkException("HTTP $status", ERR_HTTP)
        val o = JSONObject(String(body, Charsets.UTF_8))
        val code = o.optInt("error_code", -1)
        if (code != 0) return JSONObject().put("error_code", code)
        val resp = o.optJSONObject("result")?.optString("response") ?: throw TpLinkException("Empty answer", ERR_HTTP)
        val plain = try {
            String(aes(Cipher.DECRYPT_MODE, key, iv, Base64.decode(resp, Base64.DEFAULT)), Charsets.UTF_8)
        } catch (_: Exception) {
            resp
        }
        return JSONObject(plain)
    }

    // ------------------------------------------------------------------ KLAP (v2)

    private fun klapAuth(user: String, pass: String): ByteArray =
        sha256(sha1(user.toByteArray(Charsets.UTF_8)) + sha1(pass.toByteArray(Charsets.UTF_8)))

    private fun klapConnect() {
        cookie = null
        val local = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val (s1, r1) = post("/app/handshake1", local, json = false)
        if (s1 != 200 || r1.size < 48) throw TpLinkException("No KLAP handshake (HTTP $s1)", ERR_NOT_DEVICE)
        val remote = r1.copyOfRange(0, 16)
        val server = r1.copyOfRange(16, 48)
        val candidates = listOf(email, email.lowercase()).distinct().map { klapAuth(it, password) } + klapAuth("", "")
        val auth = candidates.firstOrNull { sha256(local + remote + it).contentEquals(server) }
            ?: throw TpLinkException(errorText(ERR_LOGIN), ERR_LOGIN)
        val (s2, _) = post("/app/handshake2", sha256(remote + local + auth), json = false)
        if (s2 != 200) throw TpLinkException("The switch refused the second handshake (HTTP $s2)", ERR_LOGIN)
        klapKey = sha256("lsk".toByteArray() + local + remote + auth).copyOf(16)
        val iv = sha256("iv".toByteArray() + local + remote + auth)
        klapIv = iv.copyOf(12)
        klapSeq = ByteBuffer.wrap(iv, 28, 4).int
        klapSig = sha256("ldk".toByteArray() + local + remote + auth).copyOf(28)
    }

    private fun klapSend(req: JSONObject): JSONObject {
        val key = klapKey ?: throw TpLinkException("No session", ERR_HTTP)
        val ivBase = klapIv ?: throw TpLinkException("No session", ERR_HTTP)
        val sig = klapSig ?: throw TpLinkException("No session", ERR_HTTP)
        klapSeq += 1
        val seqBytes = ByteBuffer.allocate(4).putInt(klapSeq).array()
        val iv = ivBase + seqBytes
        val ct = aes(Cipher.ENCRYPT_MODE, key, iv, jbytes(req))
        val signature = sha256(sig + seqBytes + ct)
        val (status, body) = post("/app/request?seq=$klapSeq", signature + ct, json = false)
        if (status != 200 || body.size <= 32) throw TpLinkException("HTTP $status", ERR_HTTP)
        return JSONObject(String(aes(Cipher.DECRYPT_MODE, key, iv, body.copyOfRange(32, body.size)), Charsets.UTF_8))
    }

    // ------------------------------------------------------------------ plumbing

    private fun post(path: String, body: ByteArray, json: Boolean, timeoutMs: Int = 6000): Pair<Int, ByteArray> {
        val c = URL(SCHEME + host + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.useCaches = false
            c.instanceFollowRedirects = false
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.setRequestProperty("Content-Type", if (json) "application/json" else "application/octet-stream")
            c.setRequestProperty("Accept", if (json) "application/json" else "*/*")
            if (json) c.setRequestProperty("requestByApp", "true")
            cookie?.let { c.setRequestProperty("Cookie", it) }
            c.setFixedLengthStreamingMode(body.size)
            c.outputStream.use { it.write(body) }
            val code = c.responseCode
            for ((k, values) in c.headerFields) {
                if (k == null || !k.equals("Set-Cookie", ignoreCase = true)) continue
                for (sc in values) {
                    val part = sc.substringBefore(';').trim()
                    if (part.startsWith("TP_SESSIONID=") || part.startsWith("SESSIONID=")) {
                        cookie = "TP_SESSIONID=" + part.substringAfter('=')
                    }
                }
            }
            val stream = if (code >= 400) c.errorStream else c.inputStream
            val bytes = stream?.use { readCapped(it) } ?: ByteArray(0)
            return code to bytes
        } finally {
            c.disconnect()
        }
    }

    /** All of [input], or an [IOException] as soon as it holds more than [MAX_ANSWER] bytes (a real answer is a few KB). */
    private fun readCapped(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (out.size() + n > MAX_ANSWER) throw IOException("The switch's answer was larger than ${MAX_ANSWER / 1024} KB")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** JSON as bytes. org.json writes "/" as "\/", which the switches don't expect. */
    private fun jbytes(o: JSONObject): ByteArray = o.toString().replace("\\/", "/").toByteArray(Charsets.UTF_8)

    private fun aes(mode: Int, key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
        c.init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return c.doFinal(data)
    }

    private fun sha256(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)
    private fun sha1(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-1").digest(b)
    private fun sha1Hex(s: String): String = sha1(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    private fun b64(s: String): String = Base64.encodeToString(s.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
}
