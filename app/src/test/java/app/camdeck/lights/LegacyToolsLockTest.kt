package app.camdeck.lights

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyToolsLockTest {
    @Test
    fun aChangeIsAllowedOutsideTheWindow() {
        assertNull(LegacyTools.lockRefusal(false))
    }

    @Test
    fun aChangeIsRefusedInsideTheWindowWithAPlainSentence() {
        val text = LegacyTools.lockRefusal(true)
        assertNotNull(text)
        assertTrue(text!!.contains("Shabbos"))
        assertTrue(text.contains("after it ends"))
    }
}
