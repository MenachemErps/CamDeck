package app.camdeck.lights

import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Which CamDeck rules each legacy (port 9999) switch should hold, and what to change on a switch to get there. Pure, so it is
 * unit-tested.
 *
 * - Every switch order from [RuleCompiler.compile] becomes a one-time rule (measured: they fire by themselves and stay with enable 0).
 * - Every [BackupRule] becomes a weekly rule.
 * - A rule's name says what it is, so the same order always gives the same rule and is never added twice.
 * - The switch refuses a rule that fires on the same weekday at the same minute as a rule it already holds (error -12, "rule is
 *   conflict", seen on an HS220). So no two wanted rules on one switch may share a time slot ([want] drops the extra one), a
 *   CamDeck rule that is going away is deleted before a new one takes its slot ([Diff.deleteFirst]), and a wanted rule whose slot is
 *   held by another app's rule is not sent at all but reported ([Diff.blocked]).
 */
object LegacyPlan {
    private val STAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmm")
    private val DAYS = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")

    /** An ON that needs its level set beforehand, while the light is off. */
    data class Preset(val deviceId: String, val before: LocalDateTime, val brightness: Int)

    data class Want(val rules: Map<String, List<JSONObject>>, val presets: List<Preset>)

    /** A wanted rule that can't go on the switch because [other], a rule from another app, already fires at that time. */
    data class Blocked(val rule: JSONObject, val other: JSONObject)

    /**
     * [deleteIds]: every CamDeck rule to delete. [deleteFirst]: those of them that hold a slot one of [add] needs, so they must go
     * before the adds.
     */
    data class Diff(
        val add: List<JSONObject>,
        val deleteIds: List<String>,
        val kept: Int,
        val blocked: List<Blocked> = emptyList(),
        val deleteFirst: List<String> = emptyList(),
    )

    fun onceName(e: RuleEvent): String = LegacyRules.OWNER_PREFIX + "o:" + e.at.format(STAMP) + ":" + (if (e.on) 1 else 0)

    fun backupName(b: BackupRule): String =
        LegacyRules.OWNER_PREFIX + "b:" + b.ruleId.take(12) + ":" + b.base.name.take(1) + b.minutes + ":" + (if (b.on) 1 else 0)

    /**
     * The minute-of-week slots a clock-time rule fires in (Sunday 0:00 = 0), or null for a sunrise / sunset rule, whose time the
     * switch works out itself and so can't be compared here.
     */
    internal fun slots(r: JSONObject): Set<Int>? {
        if (r.optInt("stime_opt", 0) != 0) return null
        val m = r.optInt("smin", -1)
        if (m !in 0..1439) return null
        val a = r.optJSONArray("wday") ?: return emptySet()
        return (0 until minOf(7, a.length())).filter { a.optInt(it) == 1 }.map { it * 1440 + m }.toSet()
    }

    /** Do [a] and [b] fire on the same weekday at the same minute? */
    fun clash(a: JSONObject, b: JSONObject): Boolean {
        val x = slots(a) ?: return false
        val y = slots(b) ?: return false
        return x.any { it in y }
    }

    /** "Fri 3:52 PM" / "Sun,Fri 3:52 PM" / "Fri sunset -18 min", for messages. */
    fun whenText(r: JSONObject): String {
        val a = r.optJSONArray("wday")
        val days = DAYS.indices.filter { a != null && a.optInt(it) == 1 }.joinToString(",") { DAYS[it] }
        val time = when (r.optInt("stime_opt", 0)) {
            1 -> "sunrise ${r.optInt("soffset")} min"
            2 -> "sunset ${r.optInt("soffset")} min"
            else -> {
                val m = r.optInt("smin")
                val h = (m / 60) % 12
                "%d:%02d %s".format(if (h == 0) 12 else h, m % 60, if (m < 720) "AM" else "PM")
            }
        }
        return if (days.isBlank()) time else "$days $time"
    }

    fun want(events: List<RuleEvent>, backups: List<BackupRule>, today: LocalDate): Want {
        val once = LinkedHashMap<String, MutableList<JSONObject>>()
        val presets = ArrayList<Preset>()
        for (e in events) {
            once.getOrPut(e.deviceId) { mutableListOf() } += LegacyRules.once(onceName(e), e.on, e.at)
            if (e.on && e.brightness != null) presets += Preset(e.deviceId, e.at, e.brightness)
        }
        val weekly = LinkedHashMap<String, MutableList<JSONObject>>()
        for (b in backups) {
            val list = weekly.getOrPut(b.deviceId) { mutableListOf() }
            val j = b.toLegacy(backupName(b), today)
            if (list.none { it.optString("name") == j.optString("name") || clash(it, j) }) list += j
        }
        val out = LinkedHashMap<String, List<JSONObject>>()
        for (id in once.keys + weekly.keys) {
            var w: List<JSONObject> = weekly[id].orEmpty()
            val list = mutableListOf<JSONObject>()
            for (r in once[id].orEmpty()) {
                val same = w.firstOrNull { clash(it, r) }
                if (same == null) {
                    if (list.none { clash(it, r) }) list += r
                } else if (same.optInt("sact") != r.optInt("sact")) {
                    // This week's order differs from the weekly backup at that time: this week's order wins, and the backup goes
                    // back on at the first sync after it has passed.
                    w = w - same
                    list += r
                }
                // Otherwise the weekly backup does the same thing at that time anyway, so the one-time rule isn't needed.
            }
            list += w
            if (list.isNotEmpty()) out[id] = list
        }
        return Want(out, presets)
    }

    /**
     * What to change on one switch. [have] is its whole rule list; only CamDeck's own rules are deleted (one that is no longer wanted,
     * a duplicate, or a spent one-time rule). A wanted rule already there is kept, not re-added.
     *
     * [keep]: rules that may stay when the switch already holds them but are not added when it doesn't (review pass 9: an order due
     * in the next 90 seconds is carried out by CamDeck itself, and its rule already on the switch used to be deleted, so a failed
     * direct order left the light without it). One that shares a time slot with a wanted rule is not kept.
     */
    fun diff(want: List<JSONObject>, have: List<JSONObject>, keep: List<JSONObject> = emptyList()): Diff {
        val add = ArrayList<JSONObject>()
        val del = ArrayList<String>()
        val blocked = ArrayList<Blocked>()
        val used = HashSet<Int>()
        for (w in want) {
            val i = have.indices.firstOrNull { it !in used && LegacyRules.isOwned(have[it]) && LegacyRules.matches(w, have[it]) }
            if (i != null) {
                used += i
                continue
            }
            val other = have.firstOrNull { !LegacyRules.isOwned(it) && clash(it, w) }
            if (other != null) blocked += Blocked(w, other) else add += w
        }
        for (k in keep) {
            if (want.any { clash(it, k) }) continue
            val i = have.indices.firstOrNull { it !in used && LegacyRules.isOwned(have[it]) && LegacyRules.matches(k, have[it]) } ?: continue
            used += i
        }
        val first = ArrayList<String>()
        for (i in have.indices) {
            val r = have[i]
            if (i in used || !LegacyRules.isOwned(r)) continue
            val id = r.optString("id")
            if (id.isBlank()) continue
            del += id
            if (add.any { clash(it, r) }) first += id
        }
        return Diff(add, del, used.size, blocked, first)
    }
}
