package app.camdeck.kiosk

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashGuardTest {
    private val day = CrashGuard.AUTO_EXIT_MS
    private val now = 1_800_000_000_000L

    @Test fun staysInSafeModeWithinADay() =
        assertFalse(CrashGuard.shouldAutoExit(true, now - day + 60_000, now))

    @Test fun leavesSafeModeAfterAQuietDay() =
        assertTrue(CrashGuard.shouldAutoExit(true, now - day, now))

    @Test fun clockSetBackDoesNotKeepSafeModeForever() =
        assertTrue(CrashGuard.shouldAutoExit(true, now + day, now))

    @Test fun nothingToDoOutsideSafeMode() =
        assertFalse(CrashGuard.shouldAutoExit(false, 0L, now))
}
