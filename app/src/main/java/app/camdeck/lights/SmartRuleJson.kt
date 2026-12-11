package app.camdeck.lights

import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * The saved form of the light rules ([SmartRule]), used by [LightStore] to keep them in its preference file.
 *
 * Reading never throws: a rule that can't be read is left out and counted in [Loaded.skipped], so one damaged rule doesn't lose the
 * rest. Unknown keys are ignored, so a newer version's extra fields don't break an older reader.
 */
object SmartRuleJson {
    const val VERSION = 1

    data class Loaded(val rules: List<SmartRule>, val skipped: Int)

    fun encode(rules: List<SmartRule>): JSONObject {
        val a = JSONArray()
        rules.forEach { a.put(rule(it)) }
        return JSONObject().put("v", VERSION).put("rules", a)
    }

    fun decode(o: JSONObject?): Loaded {
        val a = o?.optJSONArray("rules") ?: return Loaded(emptyList(), 0)
        val out = ArrayList<SmartRule>()
        var skipped = 0
        for (i in 0 until a.length()) {
            val r = try {
                a.optJSONObject(i)?.let { parseRule(it) }
            } catch (_: Exception) {
                null
            }
            if (r == null) skipped++ else out += r
        }
        return Loaded(out, skipped)
    }

    /** [text] as saved, or null / blank for none. Text that isn't JSON at all counts as no rules, with [Loaded.skipped] = -1. */
    fun decode(text: String?): Loaded {
        if (text.isNullOrBlank()) return Loaded(emptyList(), 0)
        val o = try {
            JSONObject(text)
        } catch (_: Exception) {
            return Loaded(emptyList(), -1)
        }
        return decode(o)
    }

    // ------------------------------------------------------------------ write

    private fun rule(r: SmartRule): JSONObject {
        val acts = JSONArray()
        r.actions.forEach { a ->
            val j = JSONObject().put("d", a.deviceId).put("on", a.on)
            if (a.brightness != null) j.put("b", a.brightness)
            if (a.skip) j.put("skip", true)
            acts.put(j)
        }
        return JSONObject().put("id", r.id).put("name", r.name).put("scope", scope(r.scope))
            .put("tb", r.time.base.name).put("tm", r.time.minutes)
            .put("actions", acts).put("enabled", r.enabled).put("backup", r.backup)
    }

    private fun scope(s: RuleScope): JSONObject = when (s) {
        is RuleScope.Weekly -> {
            val days = JSONArray()
            DayOfWeek.values().filter { it in s.days }.forEach { days.put(it.value) }
            JSONObject().put("k", "weekly").put("days", days).put("exceptHoly", s.exceptHoly)
        }
        is RuleScope.Once -> JSONObject().put("k", "once").put("date", s.date.toString())
        is RuleScope.AllShabbos -> JSONObject().put("k", "shabbos").put("part", s.part.name)
        is RuleScope.AllYomTov -> JSONObject().put("k", "yomtov").put("part", s.part.name).put("day", s.day)
        is RuleScope.OneHoly -> JSONObject().put("k", "one").put("date", s.date.toString()).put("part", s.part.name)
    }

    // ------------------------------------------------------------------ read

    private fun parseRule(o: JSONObject): SmartRule? {
        val id = o.optString("id").takeIf { it.isNotBlank() } ?: return null
        val scope = parseScope(o.optJSONObject("scope") ?: return null) ?: return null
        val base = runCatching { TimeBase.valueOf(o.optString("tb")) }.getOrNull() ?: return null
        if (!o.has("tm")) return null
        val time = RuleTime(base, o.getInt("tm"))
        val acts = ArrayList<RuleAction>()
        val a = o.optJSONArray("actions") ?: JSONArray()
        for (i in 0 until a.length()) {
            val x = a.optJSONObject(i) ?: return null
            val b = if (x.has("b") && !x.isNull("b")) x.getInt("b") else null
            acts += RuleAction(x.optString("d"), x.optBoolean("on", true), b, x.optBoolean("skip", false))
        }
        return SmartRule(id, o.optString("name"), scope, time, acts, o.optBoolean("enabled", true), o.optBoolean("backup", false))
    }

    private fun part(o: JSONObject): DayPart? = runCatching { DayPart.valueOf(o.optString("part")) }.getOrNull()

    private fun parseScope(o: JSONObject): RuleScope? = when (o.optString("k")) {
        "weekly" -> {
            val a = o.optJSONArray("days") ?: JSONArray()
            val days = (0 until a.length()).map { DayOfWeek.of(a.getInt(it)) }.toSet()
            if (days.isEmpty()) null else RuleScope.Weekly(days, o.optBoolean("exceptHoly", false))
        }
        "once" -> RuleScope.Once(LocalDate.parse(o.getString("date")))
        "shabbos" -> part(o)?.let { RuleScope.AllShabbos(it) }
        "yomtov" -> part(o)?.let { RuleScope.AllYomTov(it, o.optInt("day", 0)) }
        "one" -> part(o)?.let { RuleScope.OneHoly(LocalDate.parse(o.getString("date")), it) }
        else -> null
    }
}
