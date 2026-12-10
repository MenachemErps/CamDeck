package app.camdeck.rip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RipEditTest {
    private val base = AlbumMeta("A", "B", "1999", listOf("x", "y"), source = MetaSource.SEARCH)

    @Test fun unchanged_names_keep_the_original_and_its_source() {
        assertEquals(base, RipEdit.apply(base, " A ", "B", "1999", listOf("x ", " y"), 2))
    }

    @Test fun an_edit_returns_new_names_with_the_right_number_of_titles() {
        val e = RipEdit.apply(base, "A", "B2", "19", listOf("x"), 3)
        assertEquals("B2", e.album)
        assertEquals("", e.year)
        assertEquals(listOf("x", "", ""), e.tracks)
    }

    @Test fun a_disc_nobody_recognised_with_nothing_typed_is_not_an_edit() {
        val blank = AlbumMeta()
        assertEquals(blank, RipEdit.apply(blank, "", "", "", emptyList(), 3))
    }

    @Test fun typing_the_names_is_an_edit() {
        val e = RipEdit.apply(AlbumMeta(), "\u05D0\u05D1\u05D9", "Album", "2001", listOf("One", "Two"), 2)
        assertEquals("\u05D0\u05D1\u05D9", e.artist)
        assertEquals("2001", e.year)
        assertEquals(listOf("One", "Two"), e.tracks)
    }

    @Test fun a_year_must_be_four_digits() {
        assertEquals("1987", RipEdit.cleanYear(" 1987 "))
        assertEquals("", RipEdit.cleanYear("87"))
        assertEquals("", RipEdit.cleanYear("19a7"))
    }

    @Test fun saving_needs_an_artist_and_an_album() {
        assertTrue(RipEdit.canConfirm("A", "B"))
        assertFalse(RipEdit.canConfirm("A", " "))
        assertFalse(RipEdit.canConfirm("", "B"))
    }
}
