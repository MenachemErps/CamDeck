package app.camdeck.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverNamesTest {
    @Test
    fun caseSpacingAndPunctuationAreIgnored() {
        assertEquals("vol 2", CoverNames.norm("Vol. 2"))
        assertEquals(CoverNames.norm("Vol. 2"), CoverNames.norm("  vol   2 "))
    }

    @Test
    fun hebrewVowelMarksAreIgnored() {
        // shalom with and without vowel marks
        assertEquals(CoverNames.norm("\u05E9\u05DC\u05D5\u05DD"), CoverNames.norm("\u05E9\u05B8\u05DC\u05D5\u05B9\u05DD"))
    }

    @Test
    fun artistMatchesByWholeCreditOrFirstName() {
        assertTrue(CoverNames.sameArtist("Avraham Fried", "avraham fried"))
        assertTrue(CoverNames.sameArtist("Avraham Fried, Guest", "Avraham Fried"))
        assertFalse(CoverNames.sameArtist("Avraham Fried", "Mordechai Ben David"))
        assertFalse(CoverNames.sameArtist("", "Avraham Fried"))
    }

    @Test
    fun albumNeedsTheSameNameAndAMatchingArtistWhenBothAreKnown() {
        assertTrue(CoverNames.sameAlbum("Vol. 2", "A", "vol 2", "a"))
        assertTrue(CoverNames.sameAlbum("Vol. 2", "", "vol 2", "a"))
        assertFalse(CoverNames.sameAlbum("Vol. 2", "A", "vol 2", "B"))
        assertFalse(CoverNames.sameAlbum("", "A", "", "A"))
        assertFalse(CoverNames.sameAlbum("Vol. 2", "A", "Vol. 3", "A"))
    }

    @Test
    fun songKeyUsesTheTitleAndTheFirstArtist() {
        assertEquals(CoverNames.songKey("Neshama", "A, B"), CoverNames.songKey("neshama", "A"))
        assertFalse(CoverNames.songKey("Neshama", "A") == CoverNames.songKey("Neshama", "B"))
    }

    @Test
    fun noAlbumAndZemersOtherSongsAreNotOneAlbum() {
        assertTrue(CoverNames.isSingles(""))
        assertTrue(CoverNames.isSingles("   "))
        assertTrue(CoverNames.isSingles(app.camdeck.zemer.ZemerNames.OTHER))
        assertTrue(CoverNames.isSingles(app.camdeck.zemer.ZemerNames.OTHER.uppercase()))
        assertFalse(CoverNames.isSingles("Vol. 2"))
    }
}
