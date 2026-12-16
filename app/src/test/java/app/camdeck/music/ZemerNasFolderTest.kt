package app.camdeck.music

import app.camdeck.music.ZemerNasPlan.LocalSong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** Zemer's own folders (`Music/Zemer/<artist>/<album>/`) read from a path ([ZemerNasPlan.zemerFolders]) and used by [ZemerNasTags]. */
class ZemerNasFolderTest {
    private fun song(
        id: Long, artist: String, album: String, albumArtist: String = "", folderArtist: String = "", folderAlbum: String = "",
    ) = LocalSong(id, "Song $id", artist, albumArtist, album, 0, "Song $id.ogg", 1000, 5, folderArtist, folderAlbum)

    // ---- reading the folders from a path

    @Test
    fun artistAndAlbumFolderAreReadFromTheRelativePath() {
        assertEquals(
            "Avraham Fried" to "Avraham Fried's Hebrew Hits",
            ZemerNasPlan.zemerFolders("Music/Zemer/Avraham Fried/Avraham Fried's Hebrew Hits/"),
        )
    }

    @Test
    fun backslashesAndNoSlashAtTheEndWork() {
        assertEquals("A" to "B", ZemerNasPlan.zemerFolders("Music\\Zemer\\A\\B"))
        assertEquals("A" to "B", ZemerNasPlan.zemerFolders("/storage/emulated/0/Music/Zemer/A/B"))
    }

    @Test
    fun onlyAnArtistFolderLeavesTheAlbumEmpty() {
        assertEquals("A" to "", ZemerNasPlan.zemerFolders("Music/Zemer/A/"))
    }

    @Test
    fun deeperFoldersAreIgnored() {
        assertEquals("A" to "B", ZemerNasPlan.zemerFolders("Music/Zemer/A/B/CD 1/"))
    }

    @Test
    fun noZemerFolderGivesNothing() {
        assertEquals("" to "", ZemerNasPlan.zemerFolders("Music/Other/A/B/"))
        assertEquals("" to "", ZemerNasPlan.zemerFolders("Music/Zemer/"))
        assertEquals("" to "", ZemerNasPlan.zemerFolders(""))
    }

    @Test
    fun theWordZemerIsMatchedWhateverItsCase() {
        assertEquals("A" to "B", ZemerNasPlan.zemerFolders("music/zemer/A/B/"))
    }

    // ---- using them

    @Test
    fun aSongWithNoArtistTagIsFiledByItsArtistFolder() {
        val s = song(1, artist = "", album = "A Skulen Shabbos Farbreng 2", folderArtist = "Avraham Fried", folderAlbum = "A Skulen Shabbos Farbreng 2")
        val out = ZemerNasTags.fillAlbumArtists(listOf(s)).single()
        assertEquals("Avraham Fried", out.albumArtist)
        assertEquals("Avraham Fried", out.artist)
        assertEquals("Zemer\\Avraham Fried\\A Skulen Shabbos Farbreng 2", ZemerNasPlan.folderOf("Zemer", out))
    }

    @Test
    fun withoutFolderInformationItStaysUnknownArtist() {
        val out = ZemerNasTags.fillAlbumArtists(listOf(song(1, artist = "", album = "Album"))).single()
        assertEquals("Zemer\\Unknown artist\\Album", ZemerNasPlan.folderOf("Zemer", out))
    }

    @Test
    fun anArtistFolderWithACommaIsOneName() {
        val out = ZemerNasTags.fillAlbumArtists(listOf(song(1, artist = "", album = "X", folderArtist = "Yedidim, Levy"))).single()
        assertEquals("Yedidim, Levy", out.albumArtist)
    }

    @Test
    fun anArtistTagAlwaysBeatsTheFolder() {
        val s = song(1, artist = "A", album = "X", albumArtist = "A", folderArtist = "Somebody else", folderAlbum = "Other")
        val out = ZemerNasTags.fillAlbumArtists(listOf(s)).single()
        assertEquals("A", out.albumArtist)
        assertEquals("A", out.artist)
        assertEquals("X", out.album)
    }

    @Test
    fun anArtistTagWithoutAnAlbumArtistStillGoesThroughTheVotes() {
        // The artist tag is there, so the folder is not used for it: the guest song still goes to A, the album's artist.
        val songs = listOf(
            song(1, "A", "Neshama", folderArtist = "A", folderAlbum = "Neshama"),
            song(2, "A", "Neshama", folderArtist = "A", folderAlbum = "Neshama"),
            song(3, "A, B", "Neshama", folderArtist = "A", folderAlbum = "Neshama"),
        )
        assertEquals(listOf("A", "A", "A"), ZemerNasTags.fillAlbumArtists(songs).map { it.albumArtist })
    }

    @Test
    fun aSongWithNoAlbumTagTakesTheAlbumFolder() {
        val s = song(1, artist = "A", album = "", folderArtist = "A", folderAlbum = "Hits")
        val out = ZemerNasTags.fillAlbumArtists(listOf(s)).single()
        assertEquals("Hits", out.album)
        assertEquals("A", out.albumArtist)
        assertEquals("Zemer\\A\\Hits", ZemerNasPlan.folderOf("Zemer", out))
    }

    @Test
    fun aSongWithNoAlbumAndNoAlbumFolderStillGoesToSingles() {
        val out = ZemerNasTags.fillAlbumArtists(listOf(song(1, artist = "A", album = "", folderArtist = "A"))).single()
        assertEquals("Zemer\\A\\Singles", ZemerNasPlan.folderOf("Zemer", out.copy(albumArtist = "A")))
    }

    @Test
    fun songsOfOneAlbumFolderStayTogetherWhateverTheirTags() {
        val songs = listOf(
            song(1, "", "Album", folderArtist = "A", folderAlbum = "Album"),
            song(2, "A", "Album", folderArtist = "A", folderAlbum = "Album"),
        )
        val folders = ZemerNasTags.fillAlbumArtists(songs).map { ZemerNasPlan.folderOf("Zemer", it) }.toSet()
        assertEquals(setOf("Zemer\\A\\Album"), folders)
    }

    @Test
    fun nothingToFillReturnsTheSameList() {
        val songs = listOf(song(1, "A", "Album", albumArtist = "A", folderArtist = "A", folderAlbum = "Album"))
        assertSame(songs, ZemerNasTags.fillAlbumArtists(songs))
    }

    @Test
    fun theFingerprintIgnoresTheFolders() {
        assertEquals(song(1, "A", "X").fingerprint, song(1, "A", "X", folderArtist = "A", folderAlbum = "X").fingerprint)
    }
}
