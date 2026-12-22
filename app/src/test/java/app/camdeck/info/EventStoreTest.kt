package app.camdeck.info

import app.camdeck.data.CustomEvent
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class EventStoreTest {
    private val day = LocalDate.of(2026, 12, 21)
    private fun ev(id: String, phoneId: Long) = CustomEvent(id = id, title = "Wedding", date = day, phoneEventId = phoneId)

    @Test fun otherLinkedIdsExcludesSelfAndUnlinked() {
        val events = listOf(ev("a", 10L), ev("b", 20L), ev("c", -1L), ev("d", 0L))
        assertEquals(setOf(20L), EventStore.otherLinkedIds(events, "a"))
        assertEquals(setOf(10L), EventStore.otherLinkedIds(events, "b"))
        assertEquals(setOf(10L, 20L), EventStore.otherLinkedIds(events, "c"))
    }

    @Test fun shouldDeleteCopyOnlyWhenNoOtherEventUsesId() {
        val remaining = listOf(ev("b", 10L), ev("c", 20L))
        assertFalse(EventStore.shouldDeleteCopy(remaining, 10L))
        assertTrue(EventStore.shouldDeleteCopy(remaining, 30L))
        assertFalse(EventStore.shouldDeleteCopy(remaining, -1L))
        assertFalse(EventStore.shouldDeleteCopy(remaining, 0L))
    }

    @Test fun clearSharedCopyIdsKeepsFirstAndClearsDuplicates() {
        val events = listOf(ev("a", 10L), ev("b", 10L), ev("c", 20L), ev("d", 10L), ev("e", -1L))
        val (repaired, cleared) = EventStore.clearSharedCopyIds(events)
        assertEquals(2, cleared)
        assertEquals(listOf(10L, -1L, 20L, -1L, -1L), repaired.map { it.phoneEventId })

        val (cleanAgain, clearedAgain) = EventStore.clearSharedCopyIds(repaired)
        assertEquals(0, clearedAgain)
        assertEquals(repaired, cleanAgain)
    }
}
