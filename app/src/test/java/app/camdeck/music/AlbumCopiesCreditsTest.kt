package app.camdeck.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AlbumCopiesCreditsTest {
    @Test fun aCreditSplitsIntoWholeNames() {
        assertEquals(setOf("a", "b", "c", "d"), AlbumCopies.credits("a, b & c feat. d"))
    }

    @Test fun aNameInsideAnotherNameIsNotAMatch() {
        assertFalse("ari" in AlbumCopies.credits("mari"))
        assertFalse("ari" in AlbumCopies.credits("ari goldwag"))
    }

    @Test fun oneNameIsItself() {
        assertEquals(setOf("shloime taussig"), AlbumCopies.credits("shloime taussig"))
    }
}
