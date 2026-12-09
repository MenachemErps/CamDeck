package app.camdeck.rip

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiVisionTest {
    @Test fun numbered_titles_lose_their_numbers_but_keep_real_digits() {
        assertEquals("Foo", AiVision.cleanTitle("1. Foo"))
        assertEquals("Bar", AiVision.cleanTitle(" 2) Bar "))
        assertEquals("Baz", AiVision.cleanTitle("03 - Baz"))
        assertEquals("1984", AiVision.cleanTitle("1984"))
        assertEquals("99 Problems", AiVision.cleanTitle("99 Problems"))
    }

    @Test fun a_guess_is_read_even_when_fields_are_null_or_messy() {
        val g = AiVision.parseGuess(JSONObject("""
            {"artist":null,"album":" Some Album ","year":"released in 1987","tracks":["1. Foo","2) Bar",null],"confidence":"HIGH","notes":"n"}""".trimIndent()))
        assertEquals("", g.artist)
        assertEquals("Some Album", g.album)
        assertEquals("1987", g.year)
        assertEquals(listOf("Foo", "Bar", ""), g.tracks)
        assertEquals("high", g.confidence)
        assertFalse(g.usable)
    }

    @Test fun a_guess_with_artist_and_album_is_usable_and_hebrew_survives() {
        val g = AiVision.parseGuess(JSONObject("""{"artist":"\u05D0\u05D1\u05D9","album":"\u05E9\u05D9\u05E8","tracks":[]}"""))
        assertTrue(g.usable)
        assertEquals("\u05D0\u05D1\u05D9", g.artist)
        assertEquals("", g.year)
    }
}
