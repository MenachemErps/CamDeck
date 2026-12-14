package app.camdeck.zemer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ZemerQueueRunsTest {
    private fun runs(size: Int, keep: Int, allowed: Set<Int>) = QueueRuns.toRemove(size, keep) { it in allowed }

    @Test
    fun anEmptyQueueHasNothingToRemove() {
        assertTrue(runs(0, 0, emptySet()).isEmpty())
        assertTrue(runs(0, -1, emptySet()).isEmpty())
    }

    @Test
    fun whenEverySongBelongsNothingIsRemoved() {
        assertTrue(runs(5, 2, setOf(0, 1, 2, 3, 4)).isEmpty())
        assertTrue(runs(1, 0, setOf(0)).isEmpty())
    }

    @Test
    fun theSongPlayingIsNeverRemovedEvenWhenItDoesNotBelong() {
        assertTrue(runs(1, 0, emptySet()).isEmpty())
        assertEquals(listOf(1..2), runs(3, 0, emptySet()))
    }

    @Test
    fun everythingAfterTheSongPlayingIsOneRun() {
        assertEquals(listOf(1..9), runs(10, 0, emptySet()))
    }

    @Test
    fun theSongPlayingSplitsTheRunsAndTheHighestComesFirst() {
        assertEquals(listOf(5..9, 0..3), runs(10, 4, emptySet()))
    }

    @Test
    fun songsThatBelongSplitTheRunsToo() {
        // Remove 0, 2, 4, 5 and 7; 1 and 6 belong; 3 is playing.
        assertEquals(listOf(7..7, 4..5, 2..2, 0..0), runs(8, 3, setOf(1, 6)))
    }

    @Test
    fun aQueueWithNoSongPlayingRemovesEverythingThatDoesNotBelong() {
        assertEquals(listOf(0..2), runs(3, -1, emptySet()))
        // A position past the end keeps nothing either.
        assertEquals(listOf(0..2), runs(3, 9, emptySet()))
        assertEquals(listOf(2..2), runs(3, -1, setOf(0, 1)))
    }

    @Test
    fun theLastSongOfTheQueueIsHandled() {
        assertEquals(listOf(0..3), runs(5, 4, emptySet()))
        assertEquals(listOf(4..4), runs(5, 0, setOf(1, 2, 3)))
    }

    @Test
    fun theRunsAreDisjointInRangeAndCoverExactlyWhatDoesNotStay() {
        val allowed = setOf(2, 3, 9, 20, 21, 22)
        val keep = 11
        val size = 30
        val list = runs(size, keep, allowed)
        val removed = list.flatMap { it.toList() }
        assertEquals(removed.size, removed.toSet().size)
        assertEquals((0 until size).filter { it != keep && it !in allowed }.toSet(), removed.toSet())
        // Highest first.
        assertEquals(list.map { it.first }.sortedDescending(), list.map { it.first })
    }

    @Test
    fun theQueueFromTheEveningLogTakesOneCallNotThreeHundredAndFortySeven() {
        // 352 songs: the album's five at the front, the song playing among them, 347 others behind.
        val list = runs(352, 0, setOf(0, 1, 2, 3, 4))
        assertEquals(1, list.size)
        assertEquals(5..351, list.single())
        assertEquals(347, list.single().last - list.single().first + 1)
    }

    @Test
    fun aSongOfAnotherAlbumInTheMiddleOfTheAlbumIsStillFound() {
        assertEquals(listOf(2..2), runs(5, 0, setOf(0, 1, 3, 4)))
    }
}
