package app.camdeck.protect

import app.camdeck.protect.EventTally.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EventTallyTest {
    private val none = emptyList<String>()

    @Test
    fun theFirstOfEachKindIsNewAndTheRestAreNot() {
        val t = EventTally()
        assertTrue(t.add("a", "motion", none, Outcome.SHOWN, 1L))
        assertFalse(t.add("b", "motion", none, Outcome.SHOWN, 2L))
        assertTrue(t.add("c", "smartDetectZone", listOf("person"), Outcome.SHOWN, 3L))
        // The same type with another kind is another combination.
        assertTrue(t.add("d", "smartDetectZone", listOf("vehicle"), Outcome.SHOWN, 4L))
        assertEquals(4, t.received)
        assertEquals(4, t.shown)
        assertEquals(4L, t.lastAt)
    }

    @Test
    fun skippedEventsAreCountedByReason() {
        val t = EventTally()
        t.add("a", "motion", none, Outcome.SKIPPED_PEOPLE_ONLY, 1L)
        t.add("b", "motion", none, Outcome.SKIPPED_PEOPLE_ONLY, 2L)
        t.add("c", "sensorMotion", none, Outcome.SKIPPED_OTHER, 3L)
        t.add("d", "smartDetectZone", listOf("person"), Outcome.SHOWN, 4L)
        assertEquals(4, t.received)
        assertEquals(1, t.shown)
        assertEquals(2, t.skippedPeopleOnly)
        assertEquals(1, t.skippedOther)
    }

    @Test
    fun aSecondMessageForTheSameEventIsNotCountedAgain() {
        val t = EventTally()
        t.add("a", "motion", none, Outcome.SHOWN, 1L)
        assertFalse(t.add("a", "motion", none, Outcome.SHOWN, 2L))
        assertEquals(1, t.received)
        assertEquals(1L, t.lastAt)
    }

    @Test
    fun anEventSkippedAtFirstAndShownLaterIsCountedOnceAsShown() {
        val t = EventTally()
        t.add("a", "smartDetectZone", none, Outcome.SKIPPED_PEOPLE_ONLY, 1L)
        t.add("a", "smartDetectZone", listOf("person"), Outcome.SHOWN, 2L)
        assertEquals(1, t.received)
        assertEquals(1, t.shown)
        assertEquals(0, t.skippedPeopleOnly)
    }

    @Test
    fun theSummaryNeverClaimsMoreThanItKnows() {
        assertEquals("No events received yet", EventTally().summary())
    }

    @Test
    fun theSummaryTellsWhatWasShownSkippedAndTheTypes() {
        val t = EventTally()
        t.add("a", "motion", none, Outcome.SKIPPED_PEOPLE_ONLY, 1L)
        t.add("b", "smartDetectZone", listOf("person"), Outcome.SHOWN, 2L)
        val s = t.summary()
        assertTrue(s, s.startsWith("2 events: 1 shown"))
        assertTrue(s, s.contains("1 skipped by People only"))
        assertTrue(s, s.contains("motion 1"))
        assertTrue(s, s.contains("smartDetectZone [person] 1"))
        val one = EventTally().also { it.add("x", "ring", none, Outcome.SHOWN, 1L) }.summary()
        assertTrue(one, one.startsWith("1 event: 1 shown"))
    }

    @Test
    fun aMissingTypeIsNamedAsSuch() {
        assertEquals("(no type)", EventTally.keyOf("  ", none))
        assertEquals("motion", EventTally.keyOf("motion", none))
        assertEquals("smartDetectZone [person,vehicle]", EventTally.keyOf("smartDetectZone", listOf("person", "vehicle")))
    }

    @Test
    fun manyDifferentTypesAreFoldedTogetherAndTheSummaryStaysShort() {
        val t = EventTally()
        var fresh = 0
        for (i in 1..40) if (t.add("id$i", "type$i", none, Outcome.SHOWN, i.toLong())) fresh++
        assertEquals(EventTally.MAX_KEYS, fresh)
        assertEquals(40, t.received)
        assertTrue(t.summary().length <= EventTally.MAX_SUMMARY)
    }

    @Test
    fun theMemoryOfEventIdsIsBoundedButTheCountsAreNot() {
        val t = EventTally()
        for (i in 1..1000) t.add("id$i", "motion", none, Outcome.SHOWN, i.toLong())
        assertEquals(1000, t.received)
        // An id forgotten long ago counts as a new event again; nothing breaks.
        t.add("id1", "motion", none, Outcome.SHOWN, 2000L)
        assertEquals(1001, t.received)
    }
}
