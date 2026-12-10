package app.camdeck.rip

import org.junit.Assert.assertEquals
import org.junit.Test

class NamesTest {
    @Test fun slash_and_colon_become_dashes() {
        assertEquals("AC-DC - Live", Names.clean("AC/DC: Live", "x"))
    }

    @Test fun characters_a_share_refuses_are_dropped() {
        assertEquals("What - Why", Names.clean("What? - *Why*", "x"))
    }

    @Test fun keeps_hebrew_and_drops_direction_marks() {
        assertEquals("\u05E9\u05D9\u05E8 \u05D7\u05D3\u05E9", Names.clean("\u200F\u05E9\u05D9\u05E8 \u05D7\u05D3\u05E9\u200E", "x"))
    }

    @Test fun empty_uses_fallback_and_reserved_names_are_changed() {
        assertEquals("Unknown", Names.clean("  ...  ", "Unknown"))
        assertEquals("_CON", Names.clean("CON", "x"))
    }

    @Test fun long_names_are_cut() {
        assertEquals(100, Names.clean("a".repeat(300), "x").length)
    }

    @Test fun track_and_album_names() {
        assertEquals("03 - Title.flac", Names.trackFile(3, "Title", "flac"))
        assertEquals(listOf("Artist", "Album (1999) (Disc 2)"), Names.albumFolders(AlbumMeta("Artist", "Album", "1999", discNumber = 2, discCount = 2)))
        assertEquals(listOf("Unknown Artist", "Unknown Album"), Names.albumFolders(AlbumMeta()))
    }

    @Test fun missing_titles_become_track_numbers() {
        val m = AlbumMeta(tracks = listOf("One", ""))
        assertEquals("One", m.title(0))
        assertEquals("Track 02", m.title(1))
        assertEquals("Track 03", m.title(2))
    }
}
