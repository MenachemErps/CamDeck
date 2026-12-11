package app.camdeck.music

import org.junit.Assert.assertEquals
import org.junit.Test

class QueueOrderTest {
    @Test fun aBlockPlaysNextInItsOwnOrder() =
        assertEquals(listOf(3, 0, 5, 6, 7, 1, 2, 4), QueueOrder.place(listOf(3, 0, 1, 2, 4, 5, 6, 7), listOf(5, 6, 7), current = 0, afterCurrent = true))

    @Test fun aBlockGoesToTheEnd() =
        assertEquals(listOf(2, 0, 3, 1, 4), QueueOrder.place(listOf(4, 2, 0, 1, 3), listOf(1, 4), current = 2, afterCurrent = false))

    @Test fun oneSongMovesNext() =
        assertEquals(listOf(1, 4, 0, 2, 3), QueueOrder.place(listOf(1, 0, 2, 3, 4), listOf(4), current = 1, afterCurrent = true))

    @Test fun unknownAndRepeatedIndexesAreIgnored() =
        assertEquals(listOf(0, 2, 1), QueueOrder.place(listOf(0, 1, 2), listOf(9, 2, 2), current = 0, afterCurrent = true))

    @Test fun nothingToPlaceKeepsTheOrder() =
        assertEquals(listOf(2, 1, 0), QueueOrder.place(listOf(2, 1, 0), emptyList(), current = 1, afterCurrent = true))

    @Test fun withoutTheCurrentSongNextMeansFirst() =
        assertEquals(listOf(2, 0, 1), QueueOrder.place(listOf(0, 1, 2), listOf(2), current = 9, afterCurrent = true))
}
