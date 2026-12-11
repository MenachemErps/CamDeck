package app.camdeck.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumMergeTest {
    private data class A(val id: Long, val key: String?, val rank: Int)

    private fun merge(list: List<A>) = AlbumMerge.merge(list, id = { it.id }, key = { it.key }, rank = { it.rank })

    @Test fun theTabletCopyIsKeptWhereTheFirstCopyWas() {
        val net = A(2, "moods", 1)
        val zemer = A(3, "moods", 2)
        val other = A(4, "other", 1)
        val tablet = A(1, "moods", 0)
        val r = merge(listOf(net, zemer, other, tablet))
        assertEquals(listOf(tablet, other), r.albums)
        assertEquals(mapOf(2L to 1L, 3L to 1L), r.aliasOf)
        assertEquals(mapOf(1L to 3), r.copies)
        assertEquals(1L, r.resolve(3))
        assertEquals(4L, r.resolve(4))
    }

    @Test fun albumsWithoutAKeyAreNeverMerged() {
        val list = listOf(A(1, null, 0), A(2, null, 1))
        val r = merge(list)
        assertEquals(list, r.albums)
        assertTrue(r.aliasOf.isEmpty())
    }

    @Test fun onATieTheFirstIsKept() {
        val r = merge(listOf(A(5, "k", 1), A(6, "k", 1)))
        assertEquals(listOf(5L), r.albums.map { it.id })
        assertEquals(mapOf(6L to 5L), r.aliasOf)
    }

    @Test fun nothingToMergeKeepsTheList() {
        val list = listOf(A(1, "a", 0), A(2, "b", 0))
        assertEquals(list, merge(list).albums)
    }
}
