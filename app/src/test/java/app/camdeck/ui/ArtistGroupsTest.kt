package app.camdeck.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistGroupsTest {
    private data class S(val id: Int, val album: Long, val albumArtist: String, val artist: String)

    private val byId: Comparator<S> = compareBy<S> { it.id }

    private fun albumArtists(list: List<S>): Map<Long, String> =
        ArtistGroups.albumArtists(list, albumId = { it.album }, albumArtist = { it.albumArtist })

    private fun group(list: List<S>): List<ArtistGroups.Group<S>> =
        ArtistGroups.group(list, albumArtists(list), albumId = { it.album }, artist = { it.artist }, inGroup = byId)

    @Test fun aCompilationIsOneArtist() {
        val list = listOf(S(1, 7, "Various Artists", "Shwekey"), S(2, 7, "Various Artists", "Fried"), S(3, 8, "", "Fried"))
        val g = group(list)
        assertEquals(listOf("Fried", "Various Artists"), g.map { it.name })
        assertEquals(listOf(1, 2), g.first { it.name == "Various Artists" }.tracks.map { it.id })
        assertEquals(listOf(3), g.first { it.name == "Fried" }.tracks.map { it.id })
    }

    @Test fun oneTaggedSongDecidesForTheWholeAlbum() {
        val list = listOf(S(1, 5, "", "Guest"), S(2, 5, "Benny Friedman", "Benny Friedman"), S(3, 5, "", "Benny Friedman"))
        val g = group(list)
        assertEquals(1, g.size)
        assertEquals("Benny Friedman", g[0].name)
        assertEquals(listOf(1, 2, 3), g[0].tracks.map { it.id })
    }

    @Test fun noTagsAtAllIsUnknownArtist() {
        val g = group(listOf(S(1, 3, "", "  ")))
        assertEquals(ArtistGroups.UNKNOWN, g.single().name)
    }

    @Test fun caseAndSpacingAreTheSameArtist() {
        val list = listOf(S(1, 1, "", "Yaakov  Shwekey"), S(2, 2, "", "yaakov shwekey "))
        val g = group(list)
        assertEquals(1, g.size)
        assertEquals("Yaakov  Shwekey", g[0].name)
        assertEquals("yaakov shwekey", g[0].key)
    }

    @Test fun songsWithoutAnAlbumKeepTheirOwnArtist() {
        val list = listOf(S(1, ArtistGroups.NO_ALBUM, "Various Artists", "A"), S(2, ArtistGroups.NO_ALBUM, "", "B"))
        assertTrue(albumArtists(list).isEmpty())
        assertEquals(listOf("A", "B"), group(list).map { it.name })
    }

    @Test fun artistsAreInNaturalOrder() {
        val list = listOf(S(1, 1, "", "Band 10"), S(2, 2, "", "band 2"), S(3, 3, "", "Abe"))
        assertEquals(listOf("Abe", "band 2", "Band 10"), group(list).map { it.name })
    }

    @Test fun goToArtistFindsTheSameGroup() {
        val list = listOf(S(1, 9, "Various Artists", "Shwekey"))
        val map = albumArtists(list)
        assertEquals(group(list).single().key, ArtistGroups.keyOf(map, 9, "Shwekey"))
        assertEquals("shwekey", ArtistGroups.keyOf(map, 4, " Shwekey"))
    }
}
