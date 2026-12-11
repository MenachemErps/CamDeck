package app.camdeck.lights

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LightSubnetTest {
    @Test
    fun acceptsTheUsualWaysOfWritingANetwork() {
        listOf(
            "192.168.20", "192.168.20.", "192.168.20.x", "192.168.20.X", "192.168.20.*",
            "192.168.20.0", "192.168.20.0/24", "192.168.20.15", "  192.168.20.x  ", "192.168.020.x",
        ).forEach { assertEquals(it, "192.168.20", LightSubnet.parse(it)) }
    }

    @Test
    fun acceptsAllPrivateRanges() {
        assertEquals("10.0.5", LightSubnet.parse("10.0.5.x"))
        assertEquals("172.16.1", LightSubnet.parse("172.16.1.x"))
        assertEquals("172.31.255", LightSubnet.parse("172.31.255.0/24"))
    }

    @Test
    fun rejectsEverythingElse() {
        listOf(
            "", "   ", "x", "192.168", "192.168.20.1.5", "192.168.256.x", "192.168.20.300",
            "192.168.20.0/16", "192.168.20.0/", "8.8.8.x", "172.32.1.x", "172.15.1.x", "100.64.1.x",
            "192.168.a.x", "192.168..x", "-1.168.20.x", "1921.168.20.x", "192.168.20.xx",
        ).forEach { assertNull(it, LightSubnet.parse(it)) }
    }
}
