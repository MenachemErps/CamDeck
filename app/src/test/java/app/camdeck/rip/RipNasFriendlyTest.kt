package app.camdeck.rip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class RipNasFriendlyTest {
    @Test
    fun aFolderThatIsGoneIsSaidPlainly() {
        val e = IOException("STATUS_OBJECT_PATH_NOT_FOUND (0xc000003a): Create failed for \\\\10.0.25.25\\Music\\Zemer\\Unknown artist\\A\\cover.jpg.part")
        val text = RipNas.friendly(e)
        assertTrue(text, "isn't on the NAS" in text)
        assertFalse(text, "0xc000003a" in text)
    }

    @Test
    fun theCauseChainIsRead() {
        val e = IOException("Couldn't write", IOException("STATUS_OBJECT_PATH_NOT_FOUND"))
        assertTrue("isn't on the NAS" in RipNas.friendly(e))
    }

    @Test
    fun otherMessagesKeepTheirMeaning() {
        assertEquals("This account isn't allowed to write to that share.", RipNas.friendly(IOException("STATUS_ACCESS_DENIED")))
        assertEquals("The share is full.", RipNas.friendly(IOException("STATUS_DISK_FULL")))
        assertEquals("Wrong username or password.", RipNas.friendly(IOException("STATUS_LOGON_FAILURE")))
        assertEquals("The connection to the NAS was closed.", RipNas.friendly(IOException("DiskShare has already been closed")))
    }

    @Test
    fun aMessageWithNothingKnownIsLeftAlone() {
        assertEquals("The copy on the NAS didn't match.", RipNas.friendly(IOException("The copy on the NAS didn't match.")))
    }
}
