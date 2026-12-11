package app.camdeck.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MusicHomeTest {
    @Test fun blankAlbumIsUnknown() {
        assertEquals("Unknown album", albumTileName(""))
        assertEquals("Unknown album", albumTileName("   "))
    }

    @Test fun theOtherSongsPileIsCalledSingles() {
        assertEquals("Singles", albumTileName("Other songs"))
        assertEquals("Singles", albumTileName(" other SONGS "))
    }

    @Test fun aRealAlbumKeepsItsName() = assertEquals("Moods", albumTileName(" Moods "))
}
