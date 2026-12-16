package app.camdeck.zemer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZemerReviewPass7Test {
    @Test fun approvingAnArtistListedTwiceLeavesOneEntryWithTheRealId() {
        // An old list with the same artist once by Zemer id and once by name.
        val old = ZemerConfig(approved = listOf(ZemerArtist("42", "Shloime"), ZemerArtist.byName("Shloime")))
        val next = old.withApproved(ZemerArtist.byName("shloime"))
        assertEquals(1, next.approved.size)
        assertEquals("42", next.approved[0].id)
    }

    @Test fun aRealIdReplacesANameOnlyEntry() {
        val old = ZemerConfig(approved = listOf(ZemerArtist.byName("Avraham")))
        val next = old.withApproved(ZemerArtist("7", "Avraham"))
        assertEquals(listOf("7"), next.approved.map { it.id })
    }

    @Test fun anotherArtistIsKept() {
        val old = ZemerConfig(approved = listOf(ZemerArtist("1", "A")))
        val next = old.withApproved(ZemerArtist("2", "B"))
        assertEquals(setOf("1", "2"), next.approved.map { it.id }.toSet())
    }

    @Test fun seeingSongsAgainInANewOrderIsAMoveNotAChange() {
        val m = AlbumMemory()
        assertTrue(m.learnAllSeen(listOf("a" to "One", "b" to "Two")).changed)
        val r = m.learnAllSeen(listOf("a" to "One"))
        assertFalse(r.changed)
        assertTrue(r.moved)
        assertEquals(listOf("b", "a"), m.ids())
    }

    @Test fun seeingTheNewestSongsAgainInTheSameOrderIsNothing() {
        val m = AlbumMemory()
        m.learnAllSeen(listOf("a" to "One", "b" to "Two"))
        val r = m.learnAllSeen(listOf("a" to "One", "b" to "Two"))
        assertFalse(r.changed)
        assertFalse(r.moved)
    }
}
