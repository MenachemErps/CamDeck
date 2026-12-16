package app.camdeck.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** Album artists filled in before the NAS copy ([ZemerNasTags.fillAlbumArtists]). */
class ZemerNasTagsTest {
    private fun song(id: Long, artist: String, album: String, albumArtist: String = "") =
        ZemerNasPlan.LocalSong(id, "Song $id", artist, albumArtist, album, 0, "Song $id.ogg", 1000, 5)

    private fun albumArtists(songs: List<ZemerNasPlan.LocalSong>) = ZemerNasTags.fillAlbumArtists(songs).map { it.albumArtist }

    @Test
    fun guestSongStaysWithTheAlbum() {
        val songs = listOf(song(1, "A", "Neshama"), song(2, "A", "Neshama"), song(3, "A, B", "Neshama"), song(4, "A", "Neshama"))
        assertEquals(listOf("A", "A", "A", "A"), albumArtists(songs))
        val folders = ZemerNasTags.fillAlbumArtists(songs).map { ZemerNasPlan.folderOf("Zemer", it) }.toSet()
        assertEquals(setOf("Zemer\\A\\Neshama"), folders)
    }

    @Test
    fun guestListedFirstStillGoesToTheAlbumArtist() {
        val songs = listOf(song(1, "A", "Neshama"), song(2, "A", "Neshama"), song(3, "B, A", "Neshama"))
        assertEquals(listOf("A", "A", "A"), albumArtists(songs))
    }

    @Test
    fun sameTitleByDifferentArtistsStaysApart() {
        val songs = listOf(song(1, "X", "Volume 1"), song(2, "Y", "Volume 1"), song(3, "X", "Volume 1"), song(4, "Y", "Volume 1"))
        assertEquals(listOf("X", "Y", "X", "Y"), albumArtists(songs))
    }

    @Test
    fun albumArtistAlreadyThereIsKeptAndCounts() {
        val songs = listOf(song(1, "Q", "Album", albumArtist = "Z"), song(2, "Z, Q", "Album"), song(3, "Q, Z", "Album"))
        // Z: songs 1, 2, 3. Q: songs 1, 2, 3 too, so the tie goes to the name first in the alphabet: Q. Song 1 keeps its own Z.
        assertEquals(listOf("Z", "Q", "Q"), albumArtists(songs))
    }

    @Test
    fun moreVotesWin() {
        val songs = listOf(song(1, "Z", "Album"), song(2, "Z", "Album"), song(3, "Q, Z", "Album"))
        assertEquals(listOf("Z", "Z", "Z"), albumArtists(songs))
    }

    @Test
    fun titleCaseAndSpacingDoNotMatter() {
        val songs = listOf(song(1, "A", "Neshama"), song(2, "A, B", "  neshama "))
        assertEquals(listOf("A", "A"), albumArtists(songs))
    }

    @Test
    fun spellingComesFromTheSongWithTheLowestId() {
        val songs = listOf(song(5, "avraham fried", "Album"), song(2, "Avraham Fried", "Album"))
        assertEquals(listOf("Avraham Fried", "Avraham Fried"), albumArtists(songs))
    }

    @Test
    fun singleBySeveralArtistsGoesUnderTheFirst() {
        assertEquals(listOf("A"), albumArtists(listOf(song(1, "A, B", ""))))
    }

    @Test
    fun singleByOneArtistIsLeftAlone() {
        assertEquals(listOf(""), albumArtists(listOf(song(1, "A", ""))))
    }

    @Test
    fun songWithoutArtistIsLeftAlone() {
        assertEquals(listOf(""), albumArtists(listOf(song(1, "", "Album"))))
    }

    @Test
    fun nothingToFillReturnsTheSameList() {
        val songs = listOf(song(1, "A", "Album", albumArtist = "A"))
        assertSame(songs, ZemerNasTags.fillAlbumArtists(songs))
    }

    @Test
    fun orderAndLengthAreKept() {
        val songs = listOf(song(3, "B", "Two"), song(1, "A", "One"), song(2, "A, C", "One"))
        assertEquals(listOf(3L, 1L, 2L), ZemerNasTags.fillAlbumArtists(songs).map { it.id })
    }
}
