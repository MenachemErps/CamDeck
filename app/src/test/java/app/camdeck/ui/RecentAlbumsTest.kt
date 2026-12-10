package app.camdeck.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class RecentAlbumsTest {
    @Test fun theNewestIsFirst() = assertEquals(listOf(3L, 2L, 1L), RecentAlbums.touch(listOf(2L, 1L), 3L))

    @Test fun anAlbumOpenedAgainMovesToTheFrontOnce() = assertEquals(listOf(1L, 2L, 3L), RecentAlbums.touch(listOf(2L, 1L, 3L), 1L))

    @Test fun onlyTheNewestAreKept() = assertEquals(listOf(5L, 4L), RecentAlbums.touch(listOf(4L, 3L, 2L), 5L, max = 2))

    @Test fun savingAndReadingGivesTheSameList() = assertEquals(listOf(7L, -3L, 9L), RecentAlbums.fromCsv(RecentAlbums.toCsv(listOf(7L, -3L, 9L))))

    @Test fun aDamagedValueIsSkippedNotFatal() = assertEquals(listOf(1L, 2L), RecentAlbums.fromCsv("1,,x, 2 ,1"))

    @Test fun anEmptyValueGivesAnEmptyList() = assertEquals(emptyList<Long>(), RecentAlbums.fromCsv(""))
}
