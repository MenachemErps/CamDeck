package app.camdeck.zemer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZemerAlbumIdsTest {
    private data class Row(val folder: String, val id: Long, val track: Int)

    private fun unify(rows: List<Row>) =
        ZemerAlbumIds.unify(rows, { it.folder }, { it.id }, { it.track > 0 }, { r, id -> r.copy(id = id) })

    @Test fun learnedSongsJoinTheLibraryAlbumOfTheSameFolder() {
        val rows = listOf(Row("Zemer/A/X", 100, 1), Row("Zemer/A/X", 100, 2), Row("Zemer/A/X", 555, 0))
        assertEquals(listOf(100L, 100L, 100L), unify(rows).map { it.id })
    }

    @Test fun folderSpellingCaseDoesNotMatter() {
        val rows = listOf(Row("Zemer/A/Album One", 7, 1), Row("zemer/a/album one", 9, 0))
        assertEquals(listOf(7L, 7L), unify(rows).map { it.id })
    }

    @Test fun twoLibraryAlbumsWithTheSameTitleStayTwoAlbums() {
        val rows = listOf(Row("Zemer/A/Hits", 1, 1), Row("Zemer/A/Hits", 2, 1), Row("Zemer/A/Hits", 9, 0))
        assertEquals(listOf(1L, 2L, 1L), unify(rows).map { it.id })
    }

    @Test fun anAlbumOnlyFoundBySearchKeepsItsId() {
        val rows = listOf(Row("Zemer/A/Y", 55, 0), Row("Zemer/A/Y", 55, 0), Row("Zemer/A/X", 100, 1))
        assertEquals(listOf(55L, 55L, 100L), unify(rows).map { it.id })
    }

    @Test fun otherAlbumsAreNotTouched() {
        val rows = listOf(Row("Zemer/A/X", 100, 1), Row("Zemer/A/Z", 300, 0), Row("Zemer/B", 400, 0))
        assertEquals(rows, unify(rows))
    }

    @Test fun neverReadContainerIsDue() = assertTrue(ZemerProbePlan.due(null, 1_000L, 500L))

    @Test fun recentlyReadContainerWaits() = assertFalse(ZemerProbePlan.due(900L, 1_000L, 500L))

    @Test fun oldReadContainerIsDueAgain() = assertTrue(ZemerProbePlan.due(400L, 1_000L, 500L))

    @Test fun readInTheFutureDoesNotBlockForever() = assertTrue(ZemerProbePlan.due(5_000L, 1_000L, 500L))
}
