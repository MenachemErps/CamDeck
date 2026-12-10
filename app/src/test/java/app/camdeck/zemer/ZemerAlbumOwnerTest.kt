package app.camdeck.zemer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ZemerAlbumOwnerTest {
    @Test fun theArtistOnMostSongsOwnsTheAlbum() =
        assertEquals("a", ZemerAlbumOwner.best(mapOf("a" to 7, "b" to 3)))

    @Test fun aTieGoesToTheFirstNameWhateverTheOrder() {
        assertEquals("a", ZemerAlbumOwner.best(linkedMapOf("b" to 2, "a" to 2)))
        assertEquals("a", ZemerAlbumOwner.best(linkedMapOf("a" to 2, "b" to 2)))
    }

    @Test fun noCreditsGivesNoOwner() = assertNull(ZemerAlbumOwner.best(emptyMap()))

    @Test fun aSingleArtistOwnsIt() = assertEquals("x", ZemerAlbumOwner.best(mapOf("x" to 1)))
}
