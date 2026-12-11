package app.camdeck.lights

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

class LegacyPlanTest {
    private val fri = LocalDate.of(2026, 12, 18)
    private val on = RuleEvent(fri.atTime(16, 12), "dining", true, 60, "r1")
    private val off = RuleEvent(fri.atTime(23, 0), "dining", false, null, "r1")
    private val landing = RuleEvent(fri.atTime(16, 12), "landing", true, null, "r1")
    private val backup = BackupRule("dining", true, setOf(DayOfWeek.FRIDAY), TimeBase.SUNSET, -18, "r1")

    /** What the switch keeps of a sent rule: an id, and the fields it drops gone. */
    private fun stored(sent: JSONObject, id: String): JSONObject {
        val s = JSONObject(sent.toString()).put("id", id)
        s.remove("etime_opt"); s.remove("emin"); s.remove("eact")
        return s
    }

    @Test
    fun wantGivesOneTimeRulesBackupsAndPresets() {
        val w = LegacyPlan.want(listOf(on, off, landing), listOf(backup, backup), fri)
        val dining = w.rules.getValue("dining")
        assertEquals(3, dining.size) // two one-time + one backup (the duplicate backup is dropped)
        assertEquals(0, dining[0].getInt("repeat"))
        assertEquals(16 * 60 + 12, dining[0].getInt("smin"))
        assertEquals(1, dining[2].getInt("repeat"))
        assertEquals(1, w.rules.getValue("landing").size)
        assertEquals(listOf(LegacyPlan.Preset("dining", fri.atTime(16, 12), 60)), w.presets)
        assertTrue(dining.all { LegacyRules.isOwned(it) })
    }

    @Test
    fun diffAddsMissingKeepsPresentDeletesStaleAndLeavesOthersAlone() {
        val want = LegacyPlan.want(listOf(on, off), emptyList(), fri).rules.getValue("dining")
        val stale = stored(LegacyRules.once("camdeck:o:202612111600:1", true, LocalDateTime.of(2026, 12, 11, 16, 0)), "S1")
        val spent = stored(LegacyRules.once(LegacyPlan.onceName(on), true, on.at), "S2").put("enable", 0)
        val foreign = stored(LegacyRules.once("Porch", true, on.at.plusMinutes(1)), "F1")
        val present = stored(want[1], "P1")
        val d = LegacyPlan.diff(want, listOf(stale, spent, foreign, present))
        assertEquals(listOf(LegacyPlan.onceName(on)), d.add.map { it.getString("name") })
        assertEquals(listOf("S1", "S2"), d.deleteIds)
        assertEquals(listOf("S2"), d.deleteFirst) // the spent copy holds the slot the new rule needs
        assertTrue(d.blocked.isEmpty())
        assertEquals(1, d.kept)
    }

    @Test
    fun duplicatesOnTheSwitchAreCleanedUp() {
        val want = LegacyPlan.want(listOf(off), emptyList(), fri).rules.getValue("dining")
        val d = LegacyPlan.diff(want, listOf(stored(want[0], "A"), stored(want[0], "B")))
        assertTrue(d.add.isEmpty())
        assertEquals(listOf("B"), d.deleteIds)
    }

    @Test
    fun namesAreStable() {
        assertEquals("camdeck:o:202612181612:1", LegacyPlan.onceName(on))
        assertEquals("camdeck:b:r1:S-18:1", LegacyPlan.backupName(backup))
    }
}
