package app.camdeck.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class RecentAlbumsRemoveTest {
    @Test fun removeKeepsTheOthersInOrder() = assertEquals(listOf(3L, 1L), RecentAlbums.remove(listOf(3L, 2L, 1L), 2L))

    @Test fun removingAnAlbumThatIsNotThereChangesNothing() = assertEquals(listOf(3L), RecentAlbums.remove(listOf(3L), 9L))

    @Test fun clearedListSavesAsEmpty() = assertEquals(emptyList<Long>(), RecentAlbums.fromCsv(RecentAlbums.toCsv(emptyList())))
}
