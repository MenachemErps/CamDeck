package app.camdeck.zemer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZemerNightReadsTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L
    private val minute = 60_000L

    @Test
    fun theQuietHoursAreTwoToSixInTheMorning() {
        for (h in 2..5) assertTrue("hour $h", ZemerSyncPlan.quietHour(h))
        for (h in listOf(0, 1, 6, 7, 12, 18, 21, 23)) assertFalse("hour $h", ZemerSyncPlan.quietHour(h))
        assertEquals(2, ZemerSyncPlan.QUIET_FROM_HOUR)
        assertEquals(6, ZemerSyncPlan.QUIET_UNTIL_HOUR)
    }

    @Test
    fun aListThatExistsIsNotRefreshedInTheDaytimeHoweverOldItIs() {
        assertFalse(ZemerSyncPlan.due(now, now - 30 * hour, now - 30 * hour, false, false, quietNow = false, everRead = true))
        assertFalse(ZemerSyncPlan.due(now, now - 7 * hour, now - 7 * hour, false, false, quietNow = false, everRead = true))
    }

    @Test
    fun aStaleListIsRefreshedInTheQuietHours() {
        assertTrue(ZemerSyncPlan.due(now, now - 20 * hour, now - 20 * hour, false, false, quietNow = true, everRead = true))
        // Exactly the trusted age counts as stale; one minute less is fresh.
        assertTrue(ZemerSyncPlan.due(now, now - ZemerSyncPlan.FULL_EVERY_MS, now - ZemerSyncPlan.FULL_EVERY_MS, false, false, true, true))
        assertFalse(ZemerSyncPlan.due(now, now - ZemerSyncPlan.FULL_EVERY_MS + minute, now - ZemerSyncPlan.FULL_EVERY_MS + minute, false, false, true, true))
    }

    @Test
    fun aListReadAMomentAgoIsNotReadAgainEvenAtNight() {
        assertFalse(ZemerSyncPlan.due(now, now - 10 * minute, now - 10 * minute, false, false, quietNow = true, everRead = true))
    }

    @Test
    fun nothingEverReadIsReadAtOnceAtAnyHour() {
        assertTrue(ZemerSyncPlan.due(now, 0L, 0L, false, false, quietNow = false, everRead = false))
        assertTrue(ZemerSyncPlan.due(now, 0L, 0L, false, false, quietNow = true, everRead = false))
    }

    @Test
    fun theSyncButtonAndAChangedApprovedListReadAtAnyHour() {
        assertTrue(ZemerSyncPlan.due(now, now - minute, now - minute, true, false, quietNow = false, everRead = true))
        assertTrue(ZemerSyncPlan.due(now, now - minute, now - minute, false, true, quietNow = false, everRead = true))
    }

    @Test
    fun aReadWithAProblemIsRetriedAtNightNotInTheDaytime() {
        // okAt is 0 after a read with a problem. Before, it was retried every half hour all day, each time a full burst of requests.
        assertFalse(ZemerSyncPlan.due(now, 0L, now - 2 * hour, false, false, quietNow = false, everRead = true))
        assertFalse(ZemerSyncPlan.due(now, 0L, now - 20 * hour, false, false, quietNow = false, everRead = true))
        assertTrue(ZemerSyncPlan.due(now, 0L, now - 20 * hour, false, false, quietNow = true, everRead = true))
        // At night the half-hour rule still stops two reads in a row.
        assertFalse(ZemerSyncPlan.due(now, 0L, now - 10 * minute, false, false, quietNow = true, everRead = true))
        assertTrue(ZemerSyncPlan.due(now, 0L, now - 40 * minute, false, false, quietNow = true, everRead = true))
    }

    @Test
    fun aClockSetBackIsReadAtNightButNeverInTheDaytime() {
        assertTrue(ZemerSyncPlan.due(now, now + hour, now + hour, false, false, quietNow = true, everRead = true))
        assertFalse(ZemerSyncPlan.due(now, now + hour, now + hour, false, false, quietNow = false, everRead = true))
    }

    @Test
    fun theOldFiveArgumentCallStillMeansThePlainAgeRule() {
        assertTrue(ZemerSyncPlan.due(now, 0L, 0L, false, false))
        assertFalse(ZemerSyncPlan.due(now, now - hour, now - hour, false, false))
        assertTrue(ZemerSyncPlan.due(now, now - 7 * hour, now - 7 * hour, false, false))
    }
}
