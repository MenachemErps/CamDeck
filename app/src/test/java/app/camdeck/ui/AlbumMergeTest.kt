package app.camdeck.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumMergeTest {
    private data class A(val id: Long, val key: String?, val rank: Int, val songs: List<String> = emptyList())

    private fun merge(list: List<A>) =
        AlbumMerge.merge(list, id = { it.id }, key = { it.key }, rank = { it.rank }, songs = { it.songs })

    private val full = listOf("Shalom", "Yerushalayim", "Ani Maamin", "Kol Hakavod", "Neshama")

    @Test fun theTabletCopyIsKeptAndTheOthersHidden() {
        val net = A(2, "moods", 1)
        val zemer = A(3, "moods", 2)
        val other = A(4, "other", 1)
        val tablet = A(1, "moods", 0)
        val r = merge(listOf(net, zemer, other, tablet))
        assertEquals(listOf(other, tablet), r.albums)
        assertEquals(mapOf(2L to 1L, 3L to 1L), r.aliasOf)
        assertEquals(mapOf(1L to 3), r.copies)
        assertEquals(1L, r.resolve(3))
        assertEquals(4L, r.resolve(4))
        assertTrue(r.isHidden(2))
        assertFalse(r.isHidden(1))
    }

    @Test fun albumsWithoutAKeyAreNeverMerged() {
        val list = listOf(A(1, null, 0), A(2, null, 1))
        val r = merge(list)
        assertEquals(list, r.albums)
        assertTrue(r.aliasOf.isEmpty())
    }

    @Test fun twoAlbumsWithOneNameInTheSamePlaceAreBothKept() {
        val list = listOf(A(5, "k", 1), A(6, "k", 1))
        val r = merge(list)
        assertEquals(list, r.albums)
        assertTrue(r.aliasOf.isEmpty())
    }

    @Test fun aHiddenCopyPointsToTheFirstKeptOne() {
        val r = merge(listOf(A(5, "k", 0), A(6, "k", 0), A(7, "k", 1)))
        assertEquals(listOf(5L, 6L), r.albums.map { it.id })
        assertEquals(mapOf(7L to 5L), r.aliasOf)
        assertEquals(mapOf(5L to 2), r.copies)
    }

    // ---- completeness (Dec 14)

    @Test fun oneSongOnTheTabletDoesNotHideTheWholeAlbumElsewhere() {
        val tablet = A(1, "k", 0, listOf("Neshama"))
        val nas = A(2, "k", 1, full)
        val zemer = A(3, "k", 2, full)
        val r = merge(listOf(tablet, nas, zemer))
        assertEquals(listOf(nas), r.albums)
        assertEquals(mapOf(1L to 2L, 3L to 2L), r.aliasOf)
        assertEquals(listOf(tablet, zemer), r.hiddenOf[2L])
    }

    @Test fun theCompleteTabletCopyStillWins() {
        val tablet = A(1, "k", 0, full)
        val nas = A(2, "k", 1, full)
        val zemer = A(3, "k", 2, full)
        assertEquals(listOf(tablet), merge(listOf(zemer, nas, tablet)).albums)
    }

    @Test fun zemerPlaysWhenOnlyItHasTheWholeAlbum() {
        val tablet = A(1, "k", 0, full.take(2))
        val nas = A(2, "k", 1, full.take(4))
        val zemer = A(3, "k", 2, full)
        assertEquals(listOf(zemer), merge(listOf(tablet, nas, zemer)).albums)
    }

    @Test fun titlesThatDifferOnlyInSpellingStillCount() {
        // Same number of songs is complete even when some titles are written differently.
        val nas = A(2, "k", 1, listOf("Shalom!", "Yerushalayim (Live)", "Ani Maamin", "Kol Hakavod", "Neshama feat. Someone"))
        val zemer = A(3, "k", 2, full)
        assertEquals(listOf(nas), merge(listOf(zemer, nas)).albums)
    }

    @Test fun whenNoCopyIsCompleteTheLargestPlays() {
        val tablet = A(1, "k", 0, listOf("a", "b"))
        val nas = A(2, "k", 1, listOf("c", "d", "e"))
        assertEquals(listOf(nas), merge(listOf(tablet, nas)).albums)
    }

    @Test fun theSameAlbumTwiceInOnePlaceShowsOnce() {
        val a = A(5, "k", 1, full)
        val b = A(6, "k", 1, full.take(3))
        val r = merge(listOf(a, b))
        assertEquals(listOf(a), r.albums)
        assertEquals(mapOf(6L to 5L), r.aliasOf)
    }

    @Test fun twoDiscsInOnePlaceAreBothKept() {
        val d1 = A(5, "k", 1, listOf("a", "b", "c"))
        val d2 = A(6, "k", 1, listOf("d", "e", "f"))
        val r = merge(listOf(d1, d2))
        assertEquals(listOf(d1, d2), r.albums)
        assertTrue(r.aliasOf.isEmpty())
    }

    @Test fun songKeyIgnoresCaseBracketsAndMarks() {
        assertEquals(AlbumMerge.songKey("Ani Maamin"), AlbumMerge.songKey("ANI MAAMIN (Live)"))
        assertEquals("נשמה", AlbumMerge.songKey("נְשָׁמָה"))
        assertEquals("", AlbumMerge.songKey("(Intro)"))
    }
}
