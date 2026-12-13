package app.camdeck.protect

import java.io.ByteArrayInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ProtectPictureTest {
    private fun event(extra: String) =
        """{"type":"update","item":{"id":"e1","modelKey":"event","type":"smartDetectZone","device":"c","start":1000$extra,"smartDetectTypes":["person"]}}"""

    @Test
    fun theEndOfAnEventIsRead() {
        val e = ProtectParse.parse(event(",\"end\":2500"))
        assertNotNull(e)
        assertEquals(2500L, e!!.end)
        assertEquals(1000L, e.start)
    }

    @Test
    fun anEventThatHasNotEndedHasNoEnd() {
        assertEquals(0L, ProtectParse.parse(event(""))!!.end)
        assertEquals(0L, ProtectParse.parse(event(",\"end\":null"))!!.end)
    }

    @Test
    fun aPictureWithinTheLimitIsReadWhole() {
        val data = ByteArray(20_000) { (it % 251).toByte() }
        assertArrayEquals(data, ProtectParse.readCapped(ByteArrayInputStream(data), 20_000))
        assertEquals(0, ProtectParse.readCapped(ByteArrayInputStream(ByteArray(0)), 100)!!.size)
    }

    @Test
    fun aPictureOverTheLimitIsRefusedWithoutReadingItAll() {
        assertNull(ProtectParse.readCapped(ByteArrayInputStream(ByteArray(20_001)), 20_000))
        assertNull(ProtectParse.readCapped(ByteArrayInputStream(ByteArray(5_000_000)), 1_000))
    }
}
