package app.camdeck.protect

/**
 * What the UniFi connection has received since it started, for the live status line in Settings and for Diagnostics. Pure (no Android),
 * so it is unit tested.
 *
 * It counts each event once (Protect sends an "add" and then updates for the same event), whether it was shown or skipped and why, and
 * remembers up to [MAX_KEYS] different (type, kinds) combinations, so the status can say what the console really sends. An event
 * that was skipped at first and shown later (a motion event that gets a person kind in an update) is moved from one count to the other.
 * The ids it remembers are bounded ([MAX_IDS]); counts are not lost when old ids are forgotten.
 */
class EventTally {
    enum class Outcome(val word: String) {
        SHOWN("shown"),
        SKIPPED_PEOPLE_ONLY("skipped: People only is on"),
        SKIPPED_OTHER("skipped: not a camera detection"),
    }

    private class Entry(var outcome: Outcome)

    private val byId = LinkedHashMap<String, Entry>()
    private val perKey = LinkedHashMap<String, Int>()

    var shown = 0
        private set
    var skippedPeopleOnly = 0
        private set
    var skippedOther = 0
        private set

    /** When the last new event arrived (epoch ms), or 0. */
    var lastAt = 0L
        private set

    val received: Int get() = shown + skippedPeopleOnly + skippedOther

    private fun count(o: Outcome, delta: Int) {
        when (o) {
            Outcome.SHOWN -> shown += delta
            Outcome.SKIPPED_PEOPLE_ONLY -> skippedPeopleOnly += delta
            Outcome.SKIPPED_OTHER -> skippedOther += delta
        }
    }

    /** Records one message about event [id]. Returns true when this (type, kinds) combination has not been seen before (worth a line in Diagnostics). */
    fun add(id: String, type: String, kinds: List<String>, outcome: Outcome, nowMs: Long): Boolean {
        val old = byId[id]
        if (old != null) {
            if (old.outcome != outcome) {
                count(old.outcome, -1)
                count(outcome, 1)
                old.outcome = outcome
            }
            return false
        }
        byId[id] = Entry(outcome)
        if (byId.size > MAX_IDS) byId.remove(byId.keys.first())
        count(outcome, 1)
        lastAt = nowMs
        val key = keyOf(type, kinds)
        val known = key in perKey
        val room = perKey.size < MAX_KEYS
        val slot = if (known || room) key else OTHER
        perKey[slot] = (perKey[slot] ?: 0) + 1
        return !known && room
    }

    /** One line for Settings, for example "3 events: 2 shown, 1 skipped by People only. Types: motion 2, smartDetectZone [person] 1". */
    fun summary(): String {
        if (received == 0) return "No events received yet"
        val sb = StringBuilder()
        sb.append(received).append(if (received == 1) " event: " else " events: ").append(shown).append(" shown")
        if (skippedPeopleOnly > 0) sb.append(", ").append(skippedPeopleOnly).append(" skipped by People only")
        if (skippedOther > 0) sb.append(", ").append(skippedOther).append(" not camera detections")
        val top = perKey.entries.sortedByDescending { it.value }.take(4)
        if (top.isNotEmpty()) sb.append(". Types: ").append(top.joinToString(", ") { it.key + " " + it.value })
        return sb.toString().take(MAX_SUMMARY)
    }

    companion object {
        const val MAX_IDS = 300
        const val MAX_KEYS = 12
        const val MAX_SUMMARY = 240
        const val OTHER = "other types"

        /** "motion", "smartDetectZone [person]", "(no type)". */
        fun keyOf(type: String, kinds: List<String>): String {
            val t = type.trim().ifEmpty { "(no type)" }
            return if (kinds.isEmpty()) t else t + " [" + kinds.joinToString(",") + "]"
        }
    }
}
