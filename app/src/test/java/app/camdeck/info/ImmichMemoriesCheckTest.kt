package app.camdeck.info

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class ImmichMemoriesCheckTest {
    private val day = LocalDate.of(2026, 12, 21)
    private fun photo(id: String) = ImmichMemories.Photo(id, 2024, day, "2024", false, "")

    @Test fun zeroUnknownSavesNewListWithoutRetry() {
        val p1 = photo("1")
        val old = listOf(photo("old"))
        val out = ImmichMemories.resolveCheckOutcome(listOf(p1), unknown = 0, oldWasCheckedAtSameLevel = true, oldPhotos = old)
        assertEquals(listOf(p1), out.photos)
        assertFalse(out.keepOld)
        assertFalse(out.retrySoon)
        assertEquals("", out.statusSuffix)
    }

    @Test fun partialUnknownKeepsCheckedSubsetAndSchedulesRetry() {
        val p1 = photo("1")
        val old = listOf(photo("old"))
        val out = ImmichMemories.resolveCheckOutcome(listOf(p1), unknown = 2, oldWasCheckedAtSameLevel = true, oldPhotos = old)
        assertEquals(listOf(p1), out.photos)
        assertFalse(out.keepOld)
        assertTrue(out.retrySoon)
        assertTrue(out.statusSuffix.contains("2 pictures"))
    }

    @Test fun allUnknownKeepsOldListOnlyWhenCheckedAtSameLevel() {
        val old = listOf(photo("old"))
        val kept = ImmichMemories.resolveCheckOutcome(emptyList(), unknown = 1, oldWasCheckedAtSameLevel = true, oldPhotos = old)
        assertEquals(old, kept.photos)
        assertTrue(kept.keepOld)
        assertTrue(kept.retrySoon)
        assertTrue(kept.statusSuffix.contains("1 picture"))

        val diffLevel = ImmichMemories.resolveCheckOutcome(emptyList(), unknown = 3, oldWasCheckedAtSameLevel = false, oldPhotos = old)
        assertTrue(diffLevel.photos.isEmpty())
        assertFalse(diffLevel.keepOld)
        assertTrue(diffLevel.retrySoon)
        assertTrue(diffLevel.statusSuffix.contains("3 pictures"))
    }
}
