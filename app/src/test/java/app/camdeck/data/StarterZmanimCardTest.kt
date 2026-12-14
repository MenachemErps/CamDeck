package app.camdeck.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A new install shows its four starter zmanim on the Zmanim card, so the card itself must be on by default; otherwise removing the Zmanim
 * tile (or using the classic layout) would leave the times with nowhere to show.
 */
class StarterZmanimCardTest {
    @Test
    fun aNewInstallHasTheZmanimCardOn() {
        val s = AppSettings()
        assertEquals(Placement.SIDE, s.zPlacement)
        assertTrue(s.zFields.isNotEmpty() && s.zFields.all { it.spot == ZSpot.CARD })
    }

    @Test
    fun theOldDefaultsStillPutTheTimesNextToTheClock() {
        assertTrue(DEFAULT_ZFIELDS.all { it.spot == ZSpot.CLOCK })
    }
}
