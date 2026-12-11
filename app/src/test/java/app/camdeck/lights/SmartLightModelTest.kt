package app.camdeck.lights

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

class SmartLightModelTest {

    private val rules = listOf(
        SmartRule("a", "Weekday", RuleScope.Weekly(setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), exceptHoly = true), RuleTime(TimeBase.CLOCK, 420),
            listOf(RuleAction("M1", true, 40))),
        SmartRule("b", "Once", RuleScope.Once(LocalDate.of(2026, 12, 24)), RuleTime(TimeBase.SUNSET, -15), listOf(RuleAction("M1", false)), enabled = false),
        SmartRule("c", "Shabbos", RuleScope.AllShabbos(DayPart.EVE), RuleTime(TimeBase.CANDLES, 0), listOf(RuleAction("M1", true, null)), backup = true),
        SmartRule("d", "YT2", RuleScope.AllYomTov(DayPart.DAY, 2), RuleTime(TimeBase.TZEIS, 30), listOf(RuleAction("M2", false))),
        SmartRule("e", "This week", RuleScope.OneHoly(LocalDate.of(2026, 12, 19), DayPart.EVE), RuleTime(TimeBase.CANDLES, 0),
            listOf(RuleAction("M2", skip = true))),
    )

    @Test
    fun configRoundTrips() {
        val c = SmartLightConfig(true, listOf(LegacySwitch("50:C7:BF:00:00:01", "172.16.0.19", "Landing", "HS220(US)", "1.0.11")), rules, false)
        val back = SmartLightJson.parse(JSONObject(SmartLightJson.toJson(c).toString()))
        assertEquals(0, back.dropped)
        assertEquals(c, back.config)
    }

    @Test
    fun aDamagedRuleIsDroppedNotTheList() {
        val o = SmartLightJson.toJson(SmartLightConfig(rules = rules))
        o.getJSONArray("rules").getJSONObject(0).put("min", 5000) // a clock time that can't exist
        o.getJSONArray("rules").put(JSONObject().put("id", "x"))
        val back = SmartLightJson.parse(o)
        assertEquals(2, back.dropped)
        assertEquals(rules.drop(1), back.config.rules)
    }

    @Test
    fun emptyOrForeignJsonGivesDefaults() {
        val back = SmartLightJson.parse(JSONObject("{}"))
        assertEquals(SmartLightConfig(), back.config)
    }

    @Test
    fun macIsNormalised() {
        assertEquals("50:C7:BF:0A:0B:0C", LegacyInfo.macOf(JSONObject().put("mac", "50:c7:bf:0a:0b:0c")))
        assertEquals("50:C7:BF:0A:0B:0C", LegacyInfo.macOf(JSONObject().put("mic_mac", "50C7BF0A0B0C")))
        assertNull(LegacyInfo.macOf(JSONObject().put("mac", "nope")))
        val sys = JSONObject().put("mac", "50:C7:BF:0A:0B:0C").put("alias", "Dining").put("model", "HS220(US)").put("sw_ver", "1.0.10").put("brightness", 30)
        assertEquals(LegacySwitch("50:C7:BF:0A:0B:0C", "172.16.0.5", "Dining", "HS220(US)", "1.0.10"), LegacyInfo.switchOf(sys, "172.16.0.5"))
        assertTrue(LegacyInfo.isDimmer(sys))
        val reply = JSONObject().put("system", JSONObject().put("get_sysinfo", sys))
        assertEquals("Dining", LegacyInfo.sysinfoOfReply(reply)?.optString("alias"))
    }

    private fun ev(h: Int, m: Int, dev: String, on: Boolean, b: Int? = null) =
        RuleEvent(LocalDateTime.of(2026, 12, 18, h, m), dev, on, b, "r")

    @Test
    fun dueTakesWhatCameSinceLastTimeAndOnlyTheLastPerSwitch() {
        val now = LocalDateTime.of(2026, 12, 18, 16, 20, 30)
        val events = listOf(ev(16, 5, "A", true, 50), ev(16, 15, "A", false), ev(16, 19, "B", true), ev(16, 21, "B", false), ev(16, 20, "C", true))
        val due = RuleTiming.due(events, LocalDateTime.of(2026, 12, 18, 16, 0), now)
        // 16:05 is more than 10 minutes late, so A gets only its 16:15 OFF.
        assertEquals(listOf(ev(16, 15, "A", false), ev(16, 19, "B", true), ev(16, 20, "C", true)), due)
        // Nothing twice.
        assertTrue(RuleTiming.due(events, now, now.plusSeconds(20)).isEmpty())
    }

    @Test
    fun aLastRunInTheFutureDoesNotHideOrders() {
        val now = LocalDateTime.of(2026, 12, 18, 16, 20, 30)
        val due = RuleTiming.due(listOf(ev(16, 20, "A", true)), now.plusHours(2), now)
        assertEquals(1, due.size)
    }

    @Test
    fun presetsAreTheComingOnsWithALevel() {
        val now = LocalDateTime.of(2026, 12, 18, 16, 10)
        val events = listOf(ev(16, 12, "A", true, 30), ev(16, 13, "A", true, 60), ev(16, 12, "B", true), ev(16, 12, "C", false), ev(16, 20, "D", true, 10))
        assertEquals(listOf(ev(16, 12, "A", true, 30)), RuleTiming.presets(events, now))
    }

    private fun stored(w: JSONObject, id: String): JSONObject = JSONObject(w.toString()).put("id", id)

    @Test
    fun backupDiffKeepsMatchesAddsMissingAndDeletesOnlyOldBackups() {
        val today = LocalDate.of(2026, 12, 11)
        val plan = RuleCompiler.backups(listOf(rules[2]), 18).rules
        val wanted = BackupDiff.wanted(plan, today)
        assertEquals(1, wanted.size)
        assertTrue(BackupDiff.isBackup(wanted[0]))
        val kasaApp = JSONObject().put("id", "K1").put("name", "Porch")
        val camdeckTest = JSONObject().put("id", "T1").put("name", LegacyRules.OWNER_PREFIX + "T:on")
        val old = LegacyRules.weekly(BackupDiff.PREFIX + "0", false, setOf(DayOfWeek.MONDAY), 60, today).put("id", "OLD")

        val first = BackupDiff.diff(wanted, listOf(kasaApp, camdeckTest, old))
        assertEquals(1, first.add.size)
        assertEquals(listOf("OLD"), first.delete)
        assertEquals(0, first.keep)

        val again = BackupDiff.diff(wanted, listOf(kasaApp, camdeckTest, stored(wanted[0], "NEW")))
        assertTrue(again.add.isEmpty())
        assertTrue(again.delete.isEmpty())
        assertEquals(1, again.keep)
        assertTrue(BackupDiff.missing(wanted, listOf(stored(wanted[0], "NEW"))).isEmpty())
        assertFalse(BackupDiff.missing(wanted, listOf(kasaApp)).isEmpty())
    }
}
