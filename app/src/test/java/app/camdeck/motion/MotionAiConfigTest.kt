package app.camdeck.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionAiConfigTest {
    @Test
    fun everythingIsOffByDefault() {
        val c = MotionAiConfig()
        assertFalse(c.tag)
        assertFalse(c.crop)
        assertFalse(c.onlyKeep)
        assertFalse(c.keepOnlyAlive)
    }

    @Test
    fun aSavedChoiceComesBackTheSame() {
        val c = MotionAiConfig(tag = true, crop = true, onlyKeep = true)
        assertEquals(c, MotionAiConfig.fromJson(c.toJson()))
        val d = MotionAiConfig(tag = false, crop = true, onlyKeep = false)
        assertEquals(d, MotionAiConfig.fromJson(d.toJson()))
    }

    @Test
    fun anythingUnreadableIsTheDefault() {
        for (junk in listOf(null, "", "not json", "[1]")) assertEquals(MotionAiConfig(), MotionAiConfig.fromJson(junk))
        assertEquals(MotionAiConfig(), MotionAiConfig.fromJson("{}"))
    }

    @Test
    fun ignoringMovementOnlyCountsWhileTellingWhatMovedIsOn() {
        assertFalse(MotionAiConfig(tag = false, onlyKeep = true).keepOnlyAlive)
        assertTrue(MotionAiConfig(tag = true, onlyKeep = true).keepOnlyAlive)
        assertFalse(MotionAiConfig(tag = true, onlyKeep = false).keepOnlyAlive)
    }
}
