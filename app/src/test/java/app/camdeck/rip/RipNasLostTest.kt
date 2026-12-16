package app.camdeck.rip

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.TimeoutException

/** Review pass 9: a request that times out counts as a lost connection, so the copy connects again. */
class RipNasLostTest {
    @Test
    fun timeoutsCountAsALostConnection() {
        assertTrue(RipNas.lostText(IOException("Read timed out")))
        assertTrue(RipNas.lostText(IOException("wrapped", TimeoutException())))
        assertTrue(RipNas.lostText(IOException("DiskShare has already been closed")))
    }

    @Test
    fun aProblemWithOneFileIsNot() {
        assertFalse(RipNas.lostText(IOException("The copy on the NAS didn't match.")))
        assertFalse(RipNas.lostText(IOException("STATUS_ACCESS_DENIED")))
    }
}
