package app.camdeck.music

import org.junit.Assert.assertEquals
import org.junit.Test

class CacheLimitTest {
    private val gb = 1024L * 1024 * 1024

    @Test fun offWhenSetToZero() {
        assertEquals(0L, CacheLimit.bytes(0, 100 * gb, 0))
    }

    @Test fun settingCountsWhenThereIsRoom() {
        assertEquals(1 * gb, CacheLimit.bytes(1 * gb, 100 * gb, 0))
    }

    /** 1 GB free and a 3 GB cache: at most a quarter of 4 GB. Before, the cap came out at 3.25 GB, so nothing was trimmed. */
    @Test fun aFullTabletShrinksTheCache() {
        assertEquals(1 * gb, CacheLimit.bytes(10 * gb, 1 * gb, 3 * gb))
    }

    @Test fun neverNegative() {
        assertEquals(0L, CacheLimit.bytes(1 * gb, -5, -5))
    }
}
