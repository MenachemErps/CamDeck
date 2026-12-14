package app.camdeck.zemer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZemerRestoredTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L

    @Test
    fun aCopySavedByThisVersionComesBackAsItWas() {
        assertEquals(500L to "a|b", ZemerSyncPlan.restored(true, "a|b", "a|b|c", 900L, 500L))
        // A copy whose last read had a problem has no good read (0) and keeps its artists.
        assertEquals(0L to "a|b", ZemerSyncPlan.restored(true, "a|b", "a|b", 900L, 0L))
        // A copy saved with no approved artists has an empty key, and that is a key.
        assertEquals(700L to "", ZemerSyncPlan.restored(true, "", "x", 700L, 700L))
    }

    @Test
    fun aCopySavedByAnOlderVersionIsTakenAsReadForTheCurrentArtistsAtItsOwnTime() {
        assertEquals(900L to "a|b", ZemerSyncPlan.restored(false, "", "a|b", 900L, 0L))
        assertEquals(0L to "", ZemerSyncPlan.restored(false, "", "", 0L, 0L))
        // A negative time (a damaged value) is none.
        assertEquals(0L to "a", ZemerSyncPlan.restored(false, "", "a", -5L, 0L))
    }

    @Test
    fun anOlderCopyDoesNotMakeAReadRunInTheDaytimeButIsRefreshedAtNight() {
        val (okAt, key) = ZemerSyncPlan.restored(false, "", "a|b", now - 30 * hour, 0L)
        val changed = key != "a|b"
        // Right after the update, in the middle of the day: left alone.
        assertFalse(ZemerSyncPlan.due(now, okAt, now - 30 * hour, false, changed, quietNow = false, everRead = true))
        // At night it is stale and is read, once.
        assertTrue(ZemerSyncPlan.due(now, okAt, now - 30 * hour, false, changed, quietNow = true, everRead = true))
    }

    @Test
    fun anOlderCopyThatWasReadRecentlyIsLeftAloneAtNightToo() {
        val (okAt, key) = ZemerSyncPlan.restored(false, "", "a", now - hour, 0L)
        assertFalse(ZemerSyncPlan.due(now, okAt, now - hour, false, key != "a", quietNow = true, everRead = true))
    }

    @Test
    fun beforeTheFixAnOlderCopyMadeADaytimeReadStartByItself() {
        // What the old load gave: no good read and an empty key, so "the approved artists changed".
        val oldKey = ""
        assertTrue(ZemerSyncPlan.due(now, 0L, now - 30 * hour, false, oldKey != "a|b", quietNow = false, everRead = true))
    }

    @Test
    fun aRealChangeOfArtistsStillReadsAtOnceAtAnyHour() {
        // A copy saved by this version for a|b, and the artists are now a|b|c.
        val (okAt, key) = ZemerSyncPlan.restored(true, "a|b", "a|b|c", now - hour, now - hour)
        assertTrue(ZemerSyncPlan.due(now, okAt, now - hour, false, key != "a|b|c", quietNow = false, everRead = true))
    }
}
