package app.camdeck.lights

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LightPinTest {
    @Test
    fun onlyFourToEightDigitsAreAPin() {
        assertTrue(LightPinHash.validPin("1234"))
        assertTrue(LightPinHash.validPin("12345678"))
        assertFalse(LightPinHash.validPin("123"))
        assertFalse(LightPinHash.validPin("123456789"))
        assertFalse(LightPinHash.validPin("12a4"))
        assertFalse(LightPinHash.validPin(""))
        assertFalse(LightPinHash.validPin("12 4"))
    }

    @Test
    fun theRightPinVerifiesAndAWrongOneDoesNot() {
        val salt = LightPinHash.newSalt()
        val hash = LightPinHash.hash("4821", salt)
        assertTrue(LightPinHash.verify("4821", salt, hash))
        assertFalse(LightPinHash.verify("4822", salt, hash))
        assertFalse(LightPinHash.verify("", salt, hash))
    }

    @Test
    fun thePinIsNotInTheStoredHashAndEachSaltGivesAnotherHash() {
        val a = LightPinHash.newSalt()
        val b = LightPinHash.newSalt()
        assertNotEquals(a, b)
        val ha = LightPinHash.hash("4821", a)
        assertFalse(ha.contains("4821"))
        assertNotEquals(ha, LightPinHash.hash("4821", b))
    }

    @Test
    fun missingOrDamagedSavedValuesNeverVerify() {
        val salt = LightPinHash.newSalt()
        val hash = LightPinHash.hash("4821", salt)
        assertFalse(LightPinHash.verify("4821", "", hash))
        assertFalse(LightPinHash.verify("4821", salt, ""))
        assertFalse(LightPinHash.verify("4821", "not base64 !!", hash))
    }

    @Test
    fun fiveWrongTriesLockTheKeypadAndTheLockGrows() {
        val l = LightPinLockout()
        var now = 1_000L
        for (i in 1..4) assertEquals(0L, l.fail(now))
        assertEquals(30_000L, l.fail(now))
        assertEquals(30_000L, l.remainingMs(now))
        // Still locked: another wrong try changes nothing.
        assertEquals(29_000L, l.fail(now + 1_000L))
        now += 31_000L
        assertEquals(0L, l.remainingMs(now))
        for (i in 1..4) assertEquals(0L, l.fail(now))
        assertEquals(60_000L, l.fail(now))
    }

    @Test
    fun aRightPinClearsTheCount() {
        val l = LightPinLockout()
        for (i in 1..4) l.fail(0L)
        l.ok()
        for (i in 1..4) assertEquals(0L, l.fail(0L))
        assertEquals(30_000L, l.fail(0L))
    }
}
