package app.camdeck.zemer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ZemerSyncPlanTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L
    private val minute = 60_000L

    // ---- when the library is read again

    @Test
    fun aLibraryThatWasNeverReadIsReadAtOnce() {
        assertTrue(ZemerSyncPlan.due(now, 0L, 0L, false, false))
    }

    @Test
    fun aFreshListIsNotReadAgain() {
        assertFalse(ZemerSyncPlan.due(now, now - hour, now - hour, false, false))
        assertFalse(ZemerSyncPlan.due(now, now - 5 * hour - 59 * minute, now - 5 * hour - 59 * minute, false, false))
    }

    @Test
    fun aStaleListIsReadAgain() {
        assertTrue(ZemerSyncPlan.due(now, now - 7 * hour, now - 7 * hour, false, false))
        // Exactly the time that is trusted counts as stale.
        assertTrue(ZemerSyncPlan.due(now, now - ZemerSyncPlan.FULL_EVERY_MS, now - ZemerSyncPlan.FULL_EVERY_MS, false, false))
    }

    @Test
    fun theSyncButtonAndAChangedApprovedListAlwaysRead() {
        assertTrue(ZemerSyncPlan.due(now, now - minute, now - minute, true, false))
        assertTrue(ZemerSyncPlan.due(now, now - minute, now - minute, false, true))
        assertTrue(ZemerSyncPlan.due(now, now - minute, now - minute, true, true))
    }

    @Test
    fun aReadThatHadAProblemIsRetriedAfterHalfAnHourNotAtOnce() {
        // okAt is 0 after a read with a problem.
        assertFalse(ZemerSyncPlan.due(now, 0L, now - 5 * minute, false, false))
        assertFalse(ZemerSyncPlan.due(now, 0L, now - 29 * minute, false, false))
        assertTrue(ZemerSyncPlan.due(now, 0L, now - 31 * minute, false, false))
    }

    @Test
    fun aStaleListWithARecentAttemptWaitsForTheRetryTime() {
        assertFalse(ZemerSyncPlan.due(now, now - 7 * hour, now - 10 * minute, false, false))
        assertTrue(ZemerSyncPlan.due(now, now - 7 * hour, now - 40 * minute, false, false))
    }

    @Test
    fun aClockThatWasSetBackDoesNotKeepAListFreshForEver() {
        assertTrue(ZemerSyncPlan.due(now, now + hour, now + hour, false, false))
        // And a last attempt in the future is not trusted either.
        assertTrue(ZemerSyncPlan.due(now, 0L, now + hour, false, false))
    }

    // ---- the approved artists as a key

    @Test
    fun theApprovedKeyDoesNotDependOnTheOrderOrOnRepeats() {
        assertEquals(ZemerSyncPlan.approvedKey(listOf("B", "A")), ZemerSyncPlan.approvedKey(listOf("A", "B")))
        assertEquals(ZemerSyncPlan.approvedKey(listOf("A")), ZemerSyncPlan.approvedKey(listOf("A", "A")))
        assertEquals(ZemerSyncPlan.approvedKey(listOf("A")), ZemerSyncPlan.approvedKey(listOf("", "A")))
    }

    @Test
    fun aDifferentSetOfArtistsIsADifferentKey() {
        assertNotEquals(ZemerSyncPlan.approvedKey(listOf("A")), ZemerSyncPlan.approvedKey(listOf("A", "B")))
        assertNotEquals(ZemerSyncPlan.approvedKey(listOf("A")), ZemerSyncPlan.approvedKey(listOf("B")))
        assertEquals("", ZemerSyncPlan.approvedKey(emptyList()))
    }

    // ---- the first read after the app started

    @Test
    fun theFirstReadWaitsUntilTheAppHasBeenRunningForAMinuteAndAHalf() {
        assertEquals(90_000L, ZemerSyncPlan.startupWaitMs(0L))
        assertEquals(60_000L, ZemerSyncPlan.startupWaitMs(30_000L))
        assertEquals(0L, ZemerSyncPlan.startupWaitMs(90_000L))
        assertEquals(0L, ZemerSyncPlan.startupWaitMs(10 * minute))
        // Never longer than the limit, whatever the clock says.
        assertEquals(90_000L, ZemerSyncPlan.startupWaitMs(-5L))
    }

    // ---- leaving Zemer alone while a song starts

    @Test
    fun aSongAskedForInTheLastMinuteIsStillStarting() {
        assertTrue(ZemerQuiet.recent(0L))
        assertTrue(ZemerQuiet.recent(59_999L))
        assertTrue(ZemerQuiet.recent(60_000L))
        assertFalse(ZemerQuiet.recent(60_001L))
        assertFalse(ZemerQuiet.recent(null))
        assertFalse(ZemerQuiet.recent(-1L))
    }

    @Test
    fun aPlayerWaitingForDataIsStartingWhateverTheClockSays() {
        assertTrue(ZemerQuiet.starting(true, null))
        assertTrue(ZemerQuiet.starting(true, 10 * minute))
        assertFalse(ZemerQuiet.starting(false, null))
        assertFalse(ZemerQuiet.starting(false, 10 * minute))
        assertTrue(ZemerQuiet.starting(false, 5_000L))
    }

    @Test
    fun aStartAlwaysMakesAReadWait() {
        assertTrue(ZemerQuiet.mustWait(false, true, false, null))
        assertTrue(ZemerQuiet.mustWait(true, true, false, null))
        assertTrue(ZemerQuiet.mustWait(true, false, false, 1_000L))
        assertTrue(ZemerQuiet.mustWait(false, false, false, 1_000L))
    }

    @Test
    fun musicThatIsPlayingMakesOnlyAnAutomaticReadWait() {
        assertTrue(ZemerQuiet.mustWait(false, false, true, null))
        assertFalse(ZemerQuiet.mustWait(true, false, true, null))
        assertFalse(ZemerQuiet.mustWait(true, false, true, 10 * minute))
    }

    @Test
    fun withNothingGoingOnNeitherWaits() {
        assertFalse(ZemerQuiet.mustWait(false, false, false, null))
        assertFalse(ZemerQuiet.mustWait(true, false, false, null))
        assertFalse(ZemerQuiet.mustWait(false, false, false, 10 * minute))
    }
}
