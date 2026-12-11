package app.camdeck.zemer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumMemoryRecencyTest {
    @Test fun aSongSeenAgainIsForgottenLast() {
        val m = AlbumMemory(max = 3)
        m.learn("a", "One")
        m.learn("b", "Two")
        m.learn("c", "Three")
        // "a" is in the queue again: it is now the most recently seen.
        assertFalse("nothing changed, so nothing needs saving", m.learn("a", "One"))
        m.learn("d", "Four")
        assertEquals("One", m.get("a"))
        assertNull("the least recently seen song was forgotten", m.get("b"))
        assertEquals(listOf("c", "a", "d"), m.ids())
    }

    @Test fun aChangedAlbumCountsAsChanged() {
        val m = AlbumMemory()
        assertTrue(m.learn("a", "One"))
        assertFalse(m.learn("a", "One"))
        assertTrue(m.learn("a", "Uno"))
        assertEquals("Uno", m.get("a"))
    }

    @Test fun learnAllReportsChangeOnlyWhenSomethingWas() {
        val m = AlbumMemory()
        assertTrue(m.learnAll(listOf("a" to "One", "b" to "Two")))
        assertFalse(m.learnAll(listOf("b" to "Two", "a" to "One")))
        assertEquals(listOf("b", "a"), m.ids())
    }

    @Test fun blankValuesAreIgnored() {
        val m = AlbumMemory()
        assertFalse(m.learn("", "One"))
        assertFalse(m.learn("a", "  "))
        assertEquals(0, m.size())
    }
}
