package app.camdeck.music

import org.junit.Assert.assertEquals
import org.junit.Test

class ZemerNasSourceTest {
    private fun song(id: Long) =
        ZemerNasPlan.LocalSong(id, "Song $id", "Artist", "Artist", "Album", 0, "Song$id.ogg", 100, 1)

    @Test
    fun excludesUnavailableDownloadsAndCountsThem() {
        val songs = listOf(song(1), song(2), song(3))

        val result = ZemerNasSource.available(songs) { it != 2L }

        assertEquals(listOf(1L, 3L), result.songs.map { it.id })
        assertEquals(1, result.unavailable)
    }

    @Test
    fun keepsEveryDownloadWhenAllFilesCanBeOpened() {
        val songs = listOf(song(1), song(2))

        val result = ZemerNasSource.available(songs) { true }

        assertEquals(songs, result.songs)
        assertEquals(0, result.unavailable)
    }
}
