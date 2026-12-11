package app.camdeck.kiosk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class KioskPolicyTest {
    @Test fun lockTaskAllowsCamDeckAndTapo() =
        assertEquals(listOf("app.camdeck", "com.tplink.iot"), KioskPolicy.lockTaskPackages("app.camdeck"))

    @Test fun lockTaskHasNoDuplicates() =
        assertEquals(listOf("com.tplink.iot"), KioskPolicy.lockTaskPackages("com.tplink.iot"))

    @Test fun warnsWhenNothingLetsCamDeckComeBack() = assertNotNull(KioskPolicy.returnProblem(true, false, false, false))

    @Test fun noWarningWithTheOverlayPermission() = assertNull(KioskPolicy.returnProblem(true, true, false, false))

    @Test fun noWarningForTheDeviceOwner() = assertNull(KioskPolicy.returnProblem(true, false, true, false))

    @Test fun noWarningForTheHomeApp() = assertNull(KioskPolicy.returnProblem(true, false, false, true))

    @Test fun noWarningWhenAutoReturnIsOff() = assertNull(KioskPolicy.returnProblem(false, false, false, false))
}
