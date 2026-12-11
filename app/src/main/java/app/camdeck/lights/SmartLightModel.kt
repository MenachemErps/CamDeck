package app.camdeck.lights

import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

/*
 * What the Smart-rules lighting (TESTING PHASE) keeps, and the pure helpers its runner uses. Kept apart from the existing
 * Shabbos-lighting plan (LightStore / LightSync), which it doesn't touch.
 */

/** One switch spoken to over the legacy local protocol (port 9999). [id] is its MAC address, which stays when its IP changes. */
data class LegacySwitch(val id: String, val ip: String, val name: String, val model: String = "", val firmware: String = "")

data class SmartLightConfig(
    /** The tablet carries out the rules. Off: nothing is sent to the switches (backup rules already on them keep running). */
    val running: Boolean = false,
    val switches: List<LegacySwitch> = emptyList(),
    val rules: List<SmartRule> = emptyList(),
    /** After a light is turned off, set its level back to 100% (while it stays off), so an ON the switch does by itself comes up full. */
    val fallbackFull: Boolean = true,
)

object SmartLightJson {
    data class Parsed(val config: SmartLightConfig, val dropped: Int)

    fun toJson(c: SmartLightConfig): JSONObject {
        val sw = JSONArray()
        c.switches.forEach { s ->
            sw.put(JSONObject().put("id", s.id).put("ip", s.ip).put("name", s.name).put("model", s.model).put("fw", s.firmware))
        }
        val rules = JSONArray()
        c.rules.forEach { rules.put(ruleToJson(it)) }
        return JSONObject().put("v", 1).put("running", c.running).put("full", c.fallbackFull).put("switches", sw).put("rules", rules)
    }

    /** A damaged rule is left out (and counted) instead of losing the whole list. */
    fun parse(o: JSONObject): Parsed {
        val switches = ArrayList<LegacySwitch>()
        o.optJSONArray("switches")?.let { a ->
            for (i in 0 until a.length()) {
                val s = a.optJSONObject(i) ?: continue
                val id = s.optString("id")
                if (id.isBlank()) continue
                switches += LegacySwitch(id, s.optString("ip"), s.optString("name"), s.optString("model"), s.optString("fw"))
            }
        }
        val rules = ArrayList<SmartRule>()
        var dropped = 0
        o.optJSONArray("rules")?.let { a ->
            for (i in 0 until a.length()) {
                val r = a.optJSONObject(i)?.let { ruleFrom(it) }
                if (r == null) dropped++ else rules += r
            }
        }
        return Parsed(SmartLightConfig(o.optBoolean("running", false), switches, rules, o.optBoolean("full", true)), dropped)
    }

    fun ruleToJson(r: SmartRule): JSONObject {
        val scope = when (val s = r.scope) {
            is RuleScope.Weekly -> {
                val d = JSONArray()
                s.days.sortedBy { it.value }.forEach { d.put(it.value) }
                JSONObject().put("t", "weekly").put("days", d).put("exh", s.exceptHoly)
            }
            is RuleScope.Once -> JSONObject().put("t", "once").put("date", s.date.toString())
            is RuleScope.AllShabbos -> JSONObject().put("t", "shabbos").put("part", s.part.name)
            is RuleScope.AllYomTov -> JSONObject().put("t", "yomtov").put("part", s.part.name).put("day", s.day)
            is RuleScope.OneHoly -> JSONObject().put("t", "one").put("date", s.date.toString()).put("part", s.part.name)
        }
        val actions = JSONArray()
        r.actions.forEach { a ->
            val x = JSONObject().put("d", a.deviceId).put("on", a.on).put("skip", a.skip)
            a.brightness?.let { x.put("b", it) }
            actions.put(x)
        }
        return JSONObject().put("id", r.id).put("name", r.name).put("en", r.enabled).put("backup", r.backup)
            .put("scope", scope).put("base", r.time.base.name).put("min", r.time.minutes).put("actions", actions)
    }

    fun ruleFrom(o: JSONObject): SmartRule? = try {
        val s = o.getJSONObject("scope")
        val part = { DayPart.valueOf(s.optString("part", "EVE")) }
        val scope: RuleScope = when (s.getString("t")) {
            "weekly" -> {
                val a = s.getJSONArray("days")
                RuleScope.Weekly((0 until a.length()).map { DayOfWeek.of(a.getInt(it)) }.toSet(), s.optBoolean("exh", false))
            }
            "once" -> RuleScope.Once(LocalDate.parse(s.getString("date")))
            "shabbos" -> RuleScope.AllShabbos(part())
            "yomtov" -> RuleScope.AllYomTov(part(), s.optInt("day", 0))
            "one" -> RuleScope.OneHoly(LocalDate.parse(s.getString("date")), part())
            else -> throw IllegalArgumentException("unknown scope")
        }
        val actions = ArrayList<RuleAction>()
        o.optJSONArray("actions")?.let { a ->
            for (i in 0 until a.length()) {
                val x = a.getJSONObject(i)
                val b = if (x.has("b") && !x.isNull("b")) x.getInt("b") else null
                actions += RuleAction(x.getString("d"), x.optBoolean("on", true), b, x.optBoolean("skip", false))
            }
        }
        val id = o.getString("id")
        if (id.isBlank()) null
        else SmartRule(
            id = id,
            name = o.optString("name"),
            scope = scope,
            time = RuleTime(TimeBase.valueOf(o.getString("base")), o.getInt("min")),
            actions = actions,
            enabled = o.optBoolean("en", true),
            backup = o.optBoolean("backup", false),
        )
    } catch (_: Exception) {
        null
    }
}

/** Reading a legacy switch's get_sysinfo answer. */
object LegacyInfo {
    /** "50:C7:BF:01:02:03" from "mac" (or "mic_mac" / "ethernet_mac" on other models), or null. */
    fun macOf(sys: JSONObject): String? {
        val raw = sys.optString("mac").ifBlank { sys.optString("mic_mac") }.ifBlank { sys.optString("ethernet_mac") }
        val hex = raw.filter { it.isLetterOrDigit() }.uppercase()
        if (hex.length != 12 || hex.any { it !in "0123456789ABCDEF" }) return null
        return hex.chunked(2).joinToString(":")
    }

    fun switchOf(sys: JSONObject, ip: String): LegacySwitch? {
        val id = macOf(sys) ?: return null
        return LegacySwitch(id, ip, sys.optString("alias").ifBlank { ip }, sys.optString("model"), sys.optString("sw_ver"))
    }

    /** The sysinfo inside a whole answer ({"system":{"get_sysinfo":{...}}}), as a discovery reply carries it. */
    fun sysinfoOfReply(reply: JSONObject): JSONObject? = reply.optJSONObject("system")?.optJSONObject("get_sysinfo")

    fun isDimmer(sys: JSONObject): Boolean = sys.has("brightness")
}

/** When the runner does what. Pure, so it is unit-tested. */
object RuleTiming {
    /** An order up to this late (the tablet was busy, asleep or restarting) is still carried out; older ones are dropped. */
    const val GRACE_MIN = 10L

    /** The level of a coming ON is set this long before, while the light is off. */
    const val LEAD_MIN = 3L

    /** The orders whose time came after [lastDone] and by [now], at most [GRACE_MIN] late; per switch only the last one. */
    fun due(events: List<RuleEvent>, lastDone: LocalDateTime, now: LocalDateTime): List<RuleEvent> {
        val graceStart = now.minusMinutes(GRACE_MIN)
        val after = if (lastDone.isAfter(graceStart) && !lastDone.isAfter(now)) lastDone else graceStart
        return events.filter { it.at.isAfter(after) && !it.at.isAfter(now) }
            .groupBy { it.deviceId }
            .map { (_, l) -> l.sortedBy { it.at }.last() }
            .sortedWith(compareBy({ it.at }, { it.deviceId }))
    }

    /** ON orders with a level, coming after [now] within [LEAD_MIN]: the first per switch. */
    fun presets(events: List<RuleEvent>, now: LocalDateTime): List<RuleEvent> =
        events.filter { it.on && it.brightness != null && it.at.isAfter(now) && !it.at.isAfter(now.plusMinutes(LEAD_MIN)) }
            .groupBy { it.deviceId }
            .map { (_, l) -> l.sortedBy { it.at }.first() }
            .sortedWith(compareBy({ it.at }, { it.deviceId }))
}

/** Writing the backup rules: what to add and what to delete on one switch. Pure, so it is unit-tested. */
object BackupDiff {
    /** Backup rules CamDeck writes are named this, then a number. Other CamDeck rules (tests) and the Kasa app's are never touched. */
    const val PREFIX = LegacyRules.OWNER_PREFIX + "B"

    fun isBackup(rule: JSONObject): Boolean = rule.optString("name").startsWith(PREFIX)

    /** The rules one switch should hold, named PREFIX0, PREFIX1, ... */
    fun wanted(rules: List<BackupRule>, today: LocalDate): List<JSONObject> =
        rules.mapIndexed { i, r -> r.toLegacy(PREFIX + i, today) }

    data class Diff(val add: List<JSONObject>, val delete: List<String>, val keep: Int)

    /** Keeps stored backup rules that already match, adds the missing ones, deletes the rest of CamDeck's backup rules. */
    fun diff(wanted: List<JSONObject>, stored: List<JSONObject>): Diff {
        val ours = stored.filter { isBackup(it) }
        val used = HashSet<Int>()
        val add = ArrayList<JSONObject>()
        for (w in wanted) {
            val i = ours.indices.firstOrNull { it !in used && LegacyRules.matches(w, ours[it]) }
            if (i == null) add += w else used += i
        }
        val delete = ours.indices.filter { it !in used }.map { ours[it].optString("id") }.filter { it.isNotBlank() }
        return Diff(add, delete, used.size)
    }

    /** Wanted rules not (yet) found among [stored]. */
    fun missing(wanted: List<JSONObject>, stored: List<JSONObject>): List<JSONObject> =
        wanted.filter { w -> stored.none { LegacyRules.matches(w, it) } }
}
