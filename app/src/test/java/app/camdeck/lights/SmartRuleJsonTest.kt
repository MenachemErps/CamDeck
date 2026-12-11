package app.camdeck.lights

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

class SmartRuleJsonTest {

    private val rules = listOf(
        SmartRule(
            "a", "Friday night", RuleScope.AllShabbos(DayPart.EVE), RuleTime(TimeBase.CANDLES, -5),
            listOf(RuleAction("dining", true, 60), RuleAction("landing", false)), backup = true,
        ),
        SmartRule("b", "Weekdays", RuleScope.Weekly(setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), exceptHoly = true), RuleTime(TimeBase.CLOCK, 420), listOf(RuleAction("landing", true))),
        SmartRule("c", "Yom Tov 2", RuleScope.AllYomTov(DayPart.DAY, 2), RuleTime(TimeBase.TZEIS, 10), listOf(RuleAction("dining", false)), enabled = false),
        SmartRule("d", "This week", RuleScope.OneHoly(LocalDate.of(2026, 12, 19), DayPart.EVE), RuleTime(TimeBase.SUNSET, 0), listOf(RuleAction("landing", skip = true))),
        SmartRule("e", "Once", RuleScope.Once(LocalDate.of(2027, 1, 3)), RuleTime(TimeBase.SUNRISE, -30), listOf(RuleAction("dining", true, 100))),
    )

    @Test
    fun roundTripKeepsEveryRule() {
        val text = SmartRuleJson.encode(rules).toString()
        val back = SmartRuleJson.decode(text)
        assertEquals(0, back.skipped)
        assertEquals(rules, back.rules)
    }

    @Test
    fun aDamagedRuleIsSkippedAndTheRestKept() {
        val o = SmartRuleJson.encode(rules)
        val a = o.getJSONArray("rules")
        a.getJSONObject(1).put("tm", 5000)                       // a clock time past midnight
        a.getJSONObject(2).getJSONObject("scope").put("k", "moon") // a scope this version doesn't know
        a.getJSONObject(0).getJSONArray("actions").getJSONObject(0).put("b", 0) // level out of range
        val back = SmartRuleJson.decode(o)
        assertEquals(3, back.skipped)
        assertEquals(listOf("d", "e"), back.rules.map { it.id })
    }

    @Test
    fun emptyOrBrokenTextGivesNoRules() {
        assertEquals(SmartRuleJson.Loaded(emptyList(), 0), SmartRuleJson.decode(null as String?))
        assertEquals(SmartRuleJson.Loaded(emptyList(), 0), SmartRuleJson.decode(""))
        assertEquals(SmartRuleJson.Loaded(emptyList(), -1), SmartRuleJson.decode("not json"))
        assertEquals(SmartRuleJson.Loaded(emptyList(), 0), SmartRuleJson.decode(JSONObject()))
    }

    @Test
    fun unknownExtraFieldsAreIgnored() {
        val o = SmartRuleJson.encode(rules.take(1))
        o.put("future", 1)
        o.getJSONArray("rules").getJSONObject(0).put("color", "blue")
        assertEquals(rules.take(1), SmartRuleJson.decode(o).rules)
    }
}
