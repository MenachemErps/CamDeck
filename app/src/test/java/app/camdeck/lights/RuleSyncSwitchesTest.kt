package app.camdeck.lights

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class RuleSyncSwitchesTest {
    private fun dev(id: String, ip: String, name: String) = LightDevice(id = id, ip = ip, name = name, model = "HS220", legacy = true)

    @Test fun macInAnyNotationIsOneSwitch() {
        assertEquals("AABBCCDDEEFF", RuleSync.macKey("aa-bb-cc-dd-ee-ff"))
        assertEquals("AABBCCDDEEFF", RuleSync.macKey("AA:BB:CC:DD:EE:FF"))
        assertEquals("", RuleSync.macKey("192.168.1.6"))
        val (kept, notes) = RuleSync.distinctSwitches(
            listOf(dev("AA:BB:CC:DD:EE:FF", "192.168.1.6", "Dining"), dev("aa-bb-cc-dd-ee-ff", "192.168.1.7", "Dining (old)"))
        )
        assertEquals(listOf("Dining"), kept.map { it.name })
        assertEquals(1, notes.size)
    }

    @Test fun sameAddressIsOneSwitch() {
        val (kept, notes) = RuleSync.distinctSwitches(
            listOf(dev("AA:BB:CC:DD:EE:FF", "192.168.1.6", "A"), dev("192.168.1.6", "192.168.1.6", "B"), dev("11:22:33:44:55:66", "192.168.1.8", "C"))
        )
        assertEquals(listOf("A", "C"), kept.map { it.name })
        assertEquals(1, notes.size)
    }

    @Test fun litPresetRetriesUntilJustBeforeTheNextOn() {
        val t = LocalDateTime.of(2026, 12, 18, 23, 1)
        val a = RuleSync.Act(t, "d", 60, false)
        val events = listOf(
            RuleEvent(t.minusMinutes(1), "d", false, null, "r"),
            RuleEvent(t.plusHours(17), "d", true, 60, "r"),
            RuleEvent(t.plusHours(2), "other", true, null, "r"),
        )
        assertEquals(t.plusHours(17).minusMinutes(2), RuleSync.litRetryUntil(a, events))
        assertEquals(t.plusHours(12), RuleSync.litRetryUntil(a, emptyList()))
    }
}
