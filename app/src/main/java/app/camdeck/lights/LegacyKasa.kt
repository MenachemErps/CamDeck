package app.camdeck.lights

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

/*
 * The old local Kasa protocol ("legacy" / IOT family), spoken by HS220 hardware 1.x, 2.x and, as measured on this household's
 * switches, hardware 3.0 with firmware 1.0.10 and 1.0.11. TCP (and UDP for discovery) port 9999, no login. Used in rules mode (testing
 * phase) by [RuleSync], [LegacyPlan] and [LegacyTools]; the Kasa-account path ([LightSync] with rules mode off) uses TpLinkClient
 * (AES/KLAP) instead.
 *
 * What was measured on the real switches (hs220_probe.py / hs220_dimtest.py, Dec 10-11 2026, and the tablet on Dec 11), and is relied
 * on here:
 *  - rules can be read, added and deleted; editing only works with every dropped field filled in, so callers should add the new
 *    rule and then delete the old one instead of editing;
 *  - one-time rules fire by themselves within seconds, and stay in the list afterwards with enable 0;
 *  - a rule cannot carry a brightness: only on (sact 1) or off (sact 0);
 *  - setting the brightness while the light is off does not turn it on, and a plain scheduled ON then comes up at that level;
 *  - the switch refuses a rule at the same weekday and minute as one it already holds (error -12, "rule is conflict").
 * Not yet measured: firing with the internet unplugged, rules surviving a power cut, the rule capacity, future-dated one-time rules,
 * weekly and sunset rules actually firing, a one-time rule whose minute has already started, and daylight saving time.
 */

/** The framing and XOR "autokey" obfuscation of the legacy protocol. Pure, so it is unit-tested. */
object LegacyCodec {
    private const val START = 171

    fun encrypt(plain: ByteArray): ByteArray {
        var key = START
        val out = ByteArray(plain.size)
        for (i in plain.indices) {
            key = key xor (plain[i].toInt() and 0xFF)
            out[i] = key.toByte()
        }
        return out
    }

    fun decrypt(data: ByteArray): ByteArray {
        var key = START
        val out = ByteArray(data.size)
        for (i in data.indices) {
            val c = data[i].toInt() and 0xFF
            out[i] = (key xor c).toByte()
            key = c
        }
        return out
    }

    /** One TCP message: the length of the encrypted body (4 bytes, big-endian), then the body. */
    fun frame(json: String): ByteArray {
        val body = encrypt(json.toByteArray(Charsets.UTF_8))
        return ByteBuffer.allocate(4 + body.size).putInt(body.size).put(body).array()
    }
}

/**
 * Schedule rules in the shapes the switches accepted. Times are the switch's own local wall clock; days are Sunday first. Pure, so
 * it is unit-tested.
 */
object LegacyRules {
    /** Every rule CamDeck writes has a name starting with this, so rules made in another app are never touched. */
    const val OWNER_PREFIX = "camdeck:"

    private val SUNDAY_FIRST = listOf(
        DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY, DayOfWeek.SATURDAY,
    )

    /** The 7 day flags, Sunday first. */
    fun wday(days: Set<DayOfWeek>): JSONArray {
        val a = JSONArray()
        for (d in SUNDAY_FIRST) a.put(if (d in days) 1 else 0)
        return a
    }

    private fun base(name: String, on: Boolean): JSONObject {
        require(name.isNotBlank()) { "a rule needs a name" }
        val r = JSONObject()
            .put("name", name).put("enable", 1).put("sact", if (on) 1 else 0)
            .put("etime_opt", -1).put("emin", 0).put("eact", -1)
        // The ON rules that were tested carried this; the switch keeps transition_period and drops everything else in s_dimmer.
        if (on) r.put("s_dimmer", JSONObject().put("transition_period", 1000))
        return r
    }

    /** On or off once, at [at] (switch local time). */
    fun once(name: String, on: Boolean, at: LocalDateTime): JSONObject =
        base(name, on).put("repeat", 0).put("wday", wday(setOf(at.dayOfWeek))).put("stime_opt", 0)
            .put("smin", at.hour * 60 + at.minute).put("year", at.year).put("month", at.monthValue).put("day", at.dayOfMonth)

    /** On or off every week on [days] at [minute] after midnight. [today] fills the date fields the tested rules carried. */
    fun weekly(name: String, on: Boolean, days: Set<DayOfWeek>, minute: Int, today: LocalDate): JSONObject {
        require(days.isNotEmpty()) { "a weekly rule needs at least one day" }
        require(minute in 0..1439) { "minute must be 0..1439" }
        return base(name, on).put("repeat", 1).put("wday", wday(days)).put("stime_opt", 0).put("smin", minute)
            .put("year", today.year).put("month", today.monthValue).put("day", today.dayOfMonth)
    }

    /**
     * On or off every week on [days] at sunset plus [offsetMinutes] (negative = before). The switch computes the time itself from its
     * own location and stores it in smin. That it really fires then is NOT yet measured.
     */
    fun weeklySunset(name: String, on: Boolean, days: Set<DayOfWeek>, offsetMinutes: Int, today: LocalDate): JSONObject {
        require(days.isNotEmpty()) { "a weekly rule needs at least one day" }
        require(offsetMinutes in -720..720) { "offset must be within 12 hours" }
        return base(name, on).put("repeat", 1).put("wday", wday(days)).put("stime_opt", 2).put("soffset", offsetMinutes)
            .put("year", today.year).put("month", today.monthValue).put("day", today.dayOfMonth)
    }

    fun isOwned(rule: JSONObject): Boolean = rule.optString("name").startsWith(OWNER_PREFIX)

    private fun num(o: JSONObject, k: String): Int = when (val v = o.opt(k)) {
        is Boolean -> if (v) 1 else 0
        is Number -> v.toInt()
        is String -> v.trim().toIntOrNull() ?: Int.MIN_VALUE
        else -> Int.MIN_VALUE
    }

    private fun days(o: JSONObject): List<Int> = o.optJSONArray("wday")?.let { a -> (0 until a.length()).map { a.optInt(it) } }.orEmpty()

    /**
     * Does the rule the switch stored ([stored]) do what was sent ([sent])? Only what decides when and what it fires is compared. The
     * switch drops some fields on purpose (the end-time fields, the date of a weekly rule, everything in s_dimmer but
     * transition_period, and smin of a sunset rule is filled in by the switch), so those are not compared; comparing them made every
     * rule look different. A one-time rule that has fired has enable 0 and so no longer matches.
     */
    fun matches(sent: JSONObject, stored: JSONObject): Boolean {
        if (sent.optString("name") != stored.optString("name")) return false
        for (k in listOf("enable", "repeat", "stime_opt", "sact")) if (num(sent, k) != num(stored, k)) return false
        if (days(sent) != days(stored)) return false
        if (num(sent, "stime_opt") == 0) {
            if (num(sent, "smin") != num(stored, "smin")) return false
        } else if (num(sent, "soffset") != num(stored, "soffset")) {
            return false
        }
        if (num(sent, "repeat") == 0) for (k in listOf("year", "month", "day")) if (num(sent, k) != num(stored, k)) return false
        return true
    }

    /** A rule CamDeck owns that can never fire again: a one-time rule the switch has run (it leaves it there with enable 0). */
    fun isSpent(rule: JSONObject): Boolean = isOwned(rule) && num(rule, "repeat") == 0 && num(rule, "enable") == 0
}

/**
 * One legacy switch. Every call is blocking (use a background thread) and opens its own TCP connection, which the switches handle
 * fine; calls on one client run one at a time. Only ever throws [TpLinkException]:
 *  - [TpLinkClient.ERR_HTTP]: no connection or no answer to a read;
 *  - [TpLinkClient.ERR_AMBIGUOUS]: a change was sent and its answer was lost or unreadable, so it may or may not have been done.
 *    Read the switch back instead of sending it again (sending an add twice would make two rules);
 *  - the switch's own err_code (for example -3, invalid argument, or -12, a rule already at that time) when it refused a command.
 */
class LegacyKasaClient(val host: String, private val port: Int = PORT, private val timeoutMs: Int = 5_000) {

    companion object {
        const val PORT = 9999
        private const val MAX_REPLY = 1_000_000
    }

    data class Rules(val list: List<JSONObject>, val enabled: Boolean)

    enum class Preset { DONE, LIGHT_IS_ON, NOT_CONFIRMED }

    private fun ambiguous(why: String) =
        TpLinkException(TpLinkClient.errorText(TpLinkClient.ERR_AMBIGUOUS) + " (" + why + ")", TpLinkClient.ERR_AMBIGUOUS)

    /** Sends {module: {cmd: args}} and returns the command's answer. [change] marks a command that changes the switch. */
    @Synchronized
    fun request(module: String, cmd: String, args: JSONObject? = null, change: Boolean = false): JSONObject {
        val frame = LegacyCodec.frame(JSONObject().put(module, JSONObject().put(cmd, args ?: JSONObject())).toString())
        var sent = false
        val raw: ByteArray = try {
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), timeoutMs)
                s.soTimeout = timeoutMs
                val out = s.getOutputStream()
                out.write(frame)
                out.flush()
                sent = true
                val input = DataInputStream(s.getInputStream())
                val n = input.readInt()
                if (n < 0 || n > MAX_REPLY) throw IOException("implausible answer length " + n)
                ByteArray(n).also { input.readFully(it) }
            }
        } catch (e: IOException) {
            if (sent && change) throw ambiguous(e.message ?: "no answer")
            throw TpLinkException("No answer from the switch at " + host + " (" + (e.message ?: "timeout") + ")", TpLinkClient.ERR_HTTP)
        } catch (e: SecurityException) {
            throw TpLinkException("CamDeck isn't allowed to reach the local network (" + e.javaClass.simpleName + ")", TpLinkClient.ERR_HTTP)
        }
        val o = try {
            JSONObject(String(LegacyCodec.decrypt(raw), Charsets.UTF_8))
        } catch (e: JSONException) {
            if (change) throw ambiguous("unreadable answer")
            throw TpLinkException("The switch at " + host + " answered, but its answer couldn't be read")
        }
        val m = o.optJSONObject(module) ?: throw TpLinkException("The switch didn't answer for " + module, -1)
        val c = m.optJSONObject(cmd) ?: m
        val code = c.optInt("err_code", 0)
        if (code != 0) {
            val msg = c.optString("err_msg").takeIf { it.isNotBlank() }?.let { ": " + it }.orEmpty()
            throw TpLinkException("The switch refused " + module + "." + cmd + " (error " + code + msg + ")", code)
        }
        return c
    }

    /** model, hw_ver, sw_ver, relay_state, brightness, mic_type, alias, ... */
    fun sysinfo(): JSONObject = request("system", "get_sysinfo")

    fun setOn(on: Boolean) {
        request("system", "set_relay_state", JSONObject().put("state", if (on) 1 else 0), change = true)
    }

    /** Sets the dimmer level. On a lit light this changes it at once; to prepare a scheduled ON use [presetBrightnessWhileOff]. */
    fun setBrightness(level: Int) {
        require(level in 1..100) { "brightness must be 1..100" }
        request("smartlife.iot.dimmer", "set_brightness", JSONObject().put("brightness", level), change = true)
    }

    /**
     * Sets the level a plain scheduled ON will come up at, without turning the light on (measured on fw 1.0.10). Does nothing when the
     * light is on, so a lit light is never changed. If the light came on anyway (a firmware that behaves differently), it is turned
     * off again and an error says this switch can't be preset.
     */
    fun presetBrightnessWhileOff(level: Int): Preset {
        require(level in 1..100) { "brightness must be 1..100" }
        if (sysinfo().optInt("relay_state", 1) != 0) return Preset.LIGHT_IS_ON
        setBrightness(level)
        val after = sysinfo()
        if (after.optInt("relay_state", 0) != 0) {
            try { setOn(false) } catch (_: TpLinkException) {}
            throw TpLinkException("The light turned on when its level was set, so this switch can't be preset while off")
        }
        return if (after.optInt("brightness", -1) == level) Preset.DONE else Preset.NOT_CONFIRMED
    }

    /** The switch's own local wall clock. */
    fun clock(): LocalDateTime {
        val t = request("time", "get_time")
        return try {
            LocalDateTime.of(t.getInt("year"), t.getInt("month"), t.getInt("mday"), t.getInt("hour"), t.getInt("min"), t.getInt("sec"))
        } catch (e: Exception) {
            throw TpLinkException("The switch's clock couldn't be read (" + e.javaClass.simpleName + ")")
        }
    }

    /** Every rule stored on the switch (CamDeck's and others'), and whether its schedule is switched on as a whole. */
    fun rules(): Rules {
        val c = request("schedule", "get_rules")
        val a = c.optJSONArray("rule_list") ?: JSONArray()
        return Rules((0 until a.length()).mapNotNull { a.optJSONObject(it) }, c.optInt("enable", 0) != 0)
    }

    /** Adds [rule] and returns the id the switch gave it. An answer without an id counts as lost: read back to find out. */
    fun addRule(rule: JSONObject): String {
        val id = request("schedule", "add_rule", rule, change = true).optString("id")
        if (id.isBlank()) throw ambiguous("the switch answered without a rule id")
        return id
    }

    fun deleteRule(id: String) {
        require(id.isNotBlank()) { "no rule id" }
        request("schedule", "delete_rule", JSONObject().put("id", id), change = true)
    }
}
