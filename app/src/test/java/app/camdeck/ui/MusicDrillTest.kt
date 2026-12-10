package app.camdeck.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MusicDrillTest {
    private data class T(val album: Long, val name: String, val title: String, val no: Int = 0)

    private fun split(vararg t: T) =
        MusicDrill.split(t.toList(), { it.album }, { it.name }, { it.title }, "Other songs", compareBy<T> { it.no }.thenBy { it.title })

    @Test fun anAlbumWithTwoSongsStaysAnAlbumInAlbumOrder() {
        val s = split(T(1, "X", "b", 2), T(1, "X", "a", 1), T(2, "Y", "solo"))
        assertEquals(1, s.albums.size)
        assertEquals(listOf("a", "b"), s.albums[0].map { it.title })
        assertEquals(listOf("solo"), s.singles.map { it.title })
    }

    @Test fun theOtherSongsPileIsListedSongBySong() {
        val s = split(T(9, "Other songs", "c"), T(9, "Other songs", "a"), T(9, "other songs", "b"))
        assertEquals(0, s.albums.size)
        assertEquals(listOf("a", "b", "c"), s.singles.map { it.title })
    }

    @Test fun aGroupWithNoAlbumNameIsSingles() {
        val s = split(T(5, "", "x"), T(5, "  ", "y"))
        assertEquals(0, s.albums.size)
        assertEquals(2, s.singles.size)
    }

    @Test fun albumsAreSortedByNameIgnoringCase() {
        val s = split(T(1, "beta", "a"), T(1, "beta", "b"), T(2, "Alpha", "a"), T(2, "Alpha", "b"))
        assertEquals(listOf("Alpha", "beta"), s.albums.map { it[0].name })
    }

    @Test fun noSongsGivesNothing() {
        val s = split()
        assertEquals(0, s.albums.size)
        assertEquals(0, s.singles.size)
    }
}
