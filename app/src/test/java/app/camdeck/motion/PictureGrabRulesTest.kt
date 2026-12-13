package app.camdeck.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureGrabRulesTest {
    @Test
    fun anAllBlackPictureOrNoPictureIsBlack() {
        assertTrue(PictureGrabRules.isBlack(IntArray(1000) { 0 }))
        assertTrue(PictureGrabRules.isBlack(IntArray(1000) { 1 }))
        assertTrue(PictureGrabRules.isBlack(IntArray(0)))
    }

    @Test
    fun aDimButRealPictureIsNotBlack() {
        assertFalse(PictureGrabRules.isBlack(IntArray(1000) { 10 }))
        // Exactly at the limit is not below it.
        assertFalse(PictureGrabRules.isBlack(IntArray(100) { 2 }))
        assertFalse(PictureGrabRules.isBlack(IntArray(1000) { 200 }))
    }

    @Test
    fun aPictureWithBrightPartsIsNotBlackWhateverTheRest() {
        // Every fifth pixel (the ones that are looked at) is bright, the rest are black.
        val p = IntArray(1000) { if (it % 5 == 0) 100 else 0 }
        assertFalse(PictureGrabRules.isBlack(p))
    }

    @Test
    fun theTimeoutTextSaysHowLongAndWhatTheCameraWasDoing() {
        assertEquals("The camera didn't give a picture in 25 seconds (connecting).", PictureGrabRules.timeoutText(25, "connecting"))
        assertEquals("The camera didn't give a picture in 25 seconds.", PictureGrabRules.timeoutText(25, ""))
        assertEquals("The camera didn't give a picture in 25 seconds.", PictureGrabRules.timeoutText(25, "   "))
    }

    @Test
    fun theLimitsAreSensible() {
        assertTrue(PictureGrabRules.TOTAL_MS > PictureGrabRules.SETTLE_MS * 10)
        assertTrue(PictureGrabRules.POLL_MS < PictureGrabRules.SETTLE_MS)
        assertEquals(25L, PictureGrabRules.TOTAL_MS / 1000)
    }
}
