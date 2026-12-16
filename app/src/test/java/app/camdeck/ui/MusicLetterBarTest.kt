package app.camdeck.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MusicLetterBarTest {
    @Test
    fun slotsSplitTheBarEvenly() {
        assertEquals(0, letterAt(0f, 260, 26))
        assertEquals(0, letterAt(9.9f, 260, 26))
        assertEquals(1, letterAt(10.5f, 260, 26))
        assertEquals(25, letterAt(259f, 260, 26))
    }

    @Test
    fun aFingerPastTheEndsStaysOnTheBar() {
        assertEquals(0, letterAt(-40f, 260, 26))
        assertEquals(25, letterAt(900f, 260, 26))
    }

    @Test
    fun emptyOrUnmeasuredBarIsSafe() {
        assertEquals(0, letterAt(50f, 0, 26))
        assertEquals(0, letterAt(50f, 260, 0))
    }
}
