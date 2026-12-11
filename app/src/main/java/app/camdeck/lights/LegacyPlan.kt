package app.camdeck.lights

import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Which CamDeck rules each legacy (port 9999) switch should hold, and what to change on a switch to get there. TESTING PHASE: nothing
 * calls this yet. Pure, so it is unit-tested.
 *
 * - Every switch order from [RuleCompiler.compile] becomes a one-time rule (measured: they fire by themselves and stay with enable 0).
 * - Every [BackupRule] becomes a weekly rule.
 * - A rule's name says what it is, so the same order always gives the same rule and is never added twice.
 */
object LegacyPlan {
    private val STAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmm")

    /** An ON that needs its level set beforehand, while the light is off. */
    data class Preset(val deviceId: String, val before: LocalDateTime, val brightness: Int)

    data class Want(val rules: Map<String, List<JSONObject>>, val presets: List<Preset>)

    data class Diff(val add: List<JSONObject>, val deleteIds: List<String>, val kept: Int)

    fun onceName(e: RuleEvent): String = LegacyRules.OWNER_PREFIX + "o:" + e.at.format(STAMP) + ":" + (if (e.on) 1 else 0)

    fun backupName(b: BackupRule): String =
        LegacyRules.OWNER_PREFIX + "b:" + b.ruleId.take(12) + ":" + b.base.name.take(1) + b.minutes + ":" + (if (b.on) 1 else 0)

    fun want(events: List<RuleEvent>, backups: List<BackupRule>, today: LocalDate): Want {
        val out = LinkedHashMap<String, MutableList<JSONObject>>()
        val presets = ArrayList<Preset>()
        for (e in events) {
            out.getOrPut(e.deviceId) { mutableListOf() } += LegacyRules.once(onceName(e), e.on, e.at)
            if (e.on && e.brightness != null) presets += Preset(e.deviceId, e.at, e.brightness)
        }
        for (b in backups) {
            val list = out.getOrPut(b.deviceId) { mutableListOf() }
            val j = b.toLegacy(backupName(b), today)
            if (list.none { it.optString("name") == j.optString("name") }) list += j
        }
        return Want(out, presets)
    }

    /**
     * What to change on one switch. [have] is its whole rule list; only CamDeck's own rules are deleted (one that is no longer wanted,
     * a duplicate, or a spent one-time rule). A wanted rule already there is kept, not re-added.
     */
    fun diff(want: List<JSONObject>, have: List<JSONObject>): Diff {
        val add = ArrayList<JSONObject>()
        val del = ArrayList<String>()
        val used = HashSet<Int>()
        for (w in want) {
            val i = have.indices.firstOrNull { it !in used && LegacyRules.isOwned(have[it]) && LegacyRules.matches(w, have[it]) }
            if (i == null) add += w else used += i
        }
        for (i in have.indices) {
            val r = have[i]
            if (i in used || !LegacyRules.isOwned(r)) continue
            val id = r.optString("id")
            if (id.isNotBlank()) del += id
        }
        return Diff(add, del, used.size)
    }
}
