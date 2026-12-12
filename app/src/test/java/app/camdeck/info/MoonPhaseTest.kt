package app.camdeck.info

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MoonPhaseTest {
    private val day = 86_400_000.0
    private fun after(days: Double) = MoonPhase.REFERENCE_NEW_MOON_MS + (days * day).toLong()

    @Test fun referenceIsNewMoon() {
        val m = MoonPhase.at(MoonPhase.REFERENCE_NEW_MOON_MS)
        assertEquals("New moon", m.name)
        assertEquals(0, m.illumination)
    }

    @Test fun halfWayIsFullMoon() {
        val m = MoonPhase.at(after(MoonPhase.SYNODIC_DAYS / 2))
        assertEquals("Full moon", m.name)
        assertTrue(m.illumination >= 99)
    }

    @Test fun quartersAndDirection() {
        val first = MoonPhase.at(after(MoonPhase.SYNODIC_DAYS / 4))
        assertEquals("First quarter", first.name)
        assertTrue(first.waxing)
        assertTrue(first.illumination in 45..55)
        val last = MoonPhase.at(after(MoonPhase.SYNODIC_DAYS * 3 / 4))
        assertEquals("Last quarter", last.name)
        assertFalse(last.waxing)
    }

    @Test fun repeatsEveryLunarMonthAndWorksBeforeReference() {
        val a = MoonPhase.at(after(3.0))
        val b = MoonPhase.at(after(3.0 + MoonPhase.SYNODIC_DAYS * 100))
        assertEquals(a.name, b.name)
        val before = MoonPhase.at(after(-3.0))
        assertEquals("Waning crescent", before.name)
        assertTrue(before.age in 0.0..MoonPhase.SYNODIC_DAYS)
    }
}
