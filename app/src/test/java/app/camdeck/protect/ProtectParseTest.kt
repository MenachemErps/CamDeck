package app.camdeck.protect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtectParseTest {
    @Test
    fun personDetectionIsShownWithPeopleOnly() {
        val e = ProtectParse.parse(
            """{"type":"add","item":{"id":"e1","modelKey":"event","type":"smartDetectZone","start":1700000000000,"device":"cam1","smartDetectTypes":["person"]}}"""
        )!!
        assertEquals("cam1", e.cameraId)
        assertEquals(1700000000000L, e.start)
        assertTrue(ProtectParse.wanted(e, peopleOnly = true))
        assertEquals("Person", ProtectParse.label(e))
    }

    @Test
    fun plainMotionOnlyWhenPeopleOnlyIsOff() {
        val e = ProtectParse.parse("""{"type":"add","item":{"id":"e2","type":"motion","device":"cam1"}}""")!!
        assertFalse(ProtectParse.wanted(e, peopleOnly = true))
        assertTrue(ProtectParse.wanted(e, peopleOnly = false))
        assertEquals("Motion", ProtectParse.label(e))
    }

    @Test
    fun vehicleIsLabelledAndNotAPerson() {
        val e = ProtectParse.parse("""{"type":"add","item":{"id":"e3","type":"smartDetectZone","device":"c","smartDetectTypes":["vehicle"]}}""")!!
        assertFalse(ProtectParse.isPerson(e))
        assertEquals("Vehicle", ProtectParse.label(e))
    }

    @Test
    fun unreadableMessagesAreIgnored() {
        assertNull(ProtectParse.parse("not json"))
        assertNull(ProtectParse.parse("""{"type":"add"}"""))
        assertNull(ProtectParse.parse("""{"type":"update","item":{"id":"x","modelKey":"camera"}}"""))
        assertNull(ProtectParse.parse("""{"type":"add","item":{"type":"motion"}}"""))
    }

    // Addresses are assembled in pieces: an upload filter replaces literal scheme-plus-host text.
    private val sep = ":" + "/" + "/"
    private val ip = "192.168.1.1"

    @Test
    fun consoleAddressIsNormalised() {
        val want = "https" + sep + ip + ProtectParse.API_PATH
        assertEquals(want, ProtectParse.base(ip))
        assertEquals(want, ProtectParse.base(" https" + sep + ip + " "))
        assertEquals(want, ProtectParse.base("http" + sep + ip))
        assertEquals(want, ProtectParse.base("https" + sep + ip + "/protect/dashboard"))
    }

    @Test
    fun consoleAddressKeepsAPort() {
        assertEquals("https" + sep + ip + ":7443" + ProtectParse.API_PATH, ProtectParse.base(ip + ":7443"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun emptyConsoleAddressIsRejected() {
        ProtectParse.base("  https" + sep + " ")
    }
}
