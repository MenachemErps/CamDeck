package app.camdeck.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TintSlotTest {
    @Test
    fun everySlotHasItsOwnKeyAndAName() {
        val slots = TintSlot.entries
        assertEquals(slots.size, slots.map { it.key }.toSet().size)
        assertTrue(slots.all { it.key.isNotBlank() && it.title.isNotBlank() && it.group.isNotBlank() && it.hint.isNotBlank() })
    }

    @Test
    fun theKeysSavedByEarlierVersionsStillMeanTheSameThing() {
        // A saved color and strength are stored under these keys. If one were renamed or reused, a choice would land on another part.
        val saved = mapOf(
            "time" to TintSlot.TIME, "hebrew" to TintSlot.HEBREW, "event" to TintSlot.EVENT,
            "calTile" to TintSlot.CAL_TILE, "calDays" to TintSlot.CAL_DAYS,
            "zmanTile" to TintSlot.ZMAN_TILE, "zmanChips" to TintSlot.ZMAN_CHIPS, "zmanNext" to TintSlot.ZMAN_NEXT,
        )
        for ((key, slot) in saved) assertEquals(key, slot, TintSlot.entries.first { it.key == key })
    }

    @Test
    fun theMonthCalendarTileHasItsTileAndItsThreeKindsOfDayTile() {
        val keys = TintSlot.entries.filter { it.group == "Month calendar tile" }.map { it.key }
        assertEquals(listOf("calTile", "calDays", "calShabbos", "calToday"), keys)
    }

    @Test
    fun theNewSlotsAreNewKeys() {
        assertEquals("calShabbos", TintSlot.CAL_SHABBOS.key)
        assertEquals("calToday", TintSlot.CAL_TODAY.key)
        assertEquals(TintSlot.entries.size, TintSlot.entries.map { it.key }.distinct().size)
    }
}
