package app.camdeck.music

import app.camdeck.music.CacheStamp.Stamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CacheStampTest {
    @Test fun roundTrip() {
        val s = Stamp(123456, 1_700_000_000_000)
        assertEquals(s, CacheStamp.parse(CacheStamp.format(s)))
        assertNull(CacheStamp.parse("junk"))
        assertNull(CacheStamp.parse(null))
    }

    @Test fun sameFileIsNotStale() = assertFalse(CacheStamp.stale(Stamp(100, 5), 100, Stamp(100, 5)))

    /** MC-1: a song replaced on the share (new size or new time) is fetched again. */
    @Test fun replacedFileIsStale() {
        assertTrue(CacheStamp.stale(Stamp(100, 5), 100, Stamp(120, 5)))
        assertTrue(CacheStamp.stale(Stamp(100, 5), 100, Stamp(100, 9)))
    }

    @Test fun unknownTimeOnlyComparesSize() {
        assertFalse(CacheStamp.stale(Stamp(100, -1), 100, Stamp(100, 9)))
        assertFalse(CacheStamp.stale(Stamp(100, 5), 100, Stamp(100, -1)))
    }

    @Test fun oldCopyWithoutStampUsesItsLength() {
        assertFalse(CacheStamp.stale(null, 100, Stamp(100, 9)))
        assertTrue(CacheStamp.stale(null, 100, Stamp(101, 9)))
    }

    @Test fun checkedAtMostEverySixHours() {
        val h = 3_600_000L
        assertTrue(CacheStamp.due(null, 10 * h))
        assertFalse(CacheStamp.due(10 * h, 15 * h))
        assertTrue(CacheStamp.due(10 * h, 16 * h))
        assertTrue("clock went back", CacheStamp.due(10 * h, 9 * h))
    }
}
