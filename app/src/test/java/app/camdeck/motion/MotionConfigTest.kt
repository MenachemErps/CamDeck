package app.camdeck.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionConfigTest {
    @Test
    fun settingsSurviveSavingAndLoading() {
        val cam = MotionCamera(
            enabled = true, sensitivity = 4, everyMs = 250, cooldownSec = 45,
            zones = listOf(MotionZone(0.1f, 0.2f, 0.5f, 0.6f), MotionZone(0.55f, 0.1f, 0.9f, 0.4f)),
            line = MotionLine(0.1f, 0.9f, 0.9f, 0.9f, -1)
        )
        val back = MotionJson.decode(MotionJson.encode(mapOf("cam1" to cam, "cam2" to MotionCamera())))
        assertEquals(cam, back["cam1"])
        assertEquals(MotionCamera(), back["cam2"])
    }

    @Test
    fun detectionIsOffByDefault() {
        assertFalse(MotionCamera().enabled)
    }

    @Test
    fun unreadableTextGivesNoSettings() {
        assertTrue(MotionJson.decode("not json").isEmpty())
        assertTrue(MotionJson.decode(null).isEmpty())
        assertTrue(MotionJson.decode("").isEmpty())
    }

    @Test
    fun outOfRangeValuesAreBroughtBackIntoRange() {
        val text = """{"c":{"enabled":true,"sensitivity":99,"everyMs":5,"cooldownSec":99999,"zones":[{"x1":-1,"y1":0,"x2":4,"y2":1}]}}"""
        val c = MotionJson.decode(text)["c"]!!
        assertEquals(5, c.sensitivity)
        assertEquals(250, c.everyMs)
        assertEquals(300, c.cooldownSec)
        assertEquals(MotionZone(0f, 0f, 1f, 1f), c.zones[0])
    }

    @Test
    fun zonesAndLineAreScaledToTheGrid() {
        val cam = MotionCamera(
            zones = listOf(MotionZone(0.25f, 0.5f, 0.75f, 1f)),
            line = MotionLine(0f, 0.5f, 1f, 0.5f, 1)
        )
        val p = cam.toParams(160, 90)
        assertEquals(listOf(40, 45, 120, 90), p.zones[0].toList())
        assertEquals(160f, p.line!!.bx, 0.001f)
        assertEquals(45f, p.line!!.ay, 0.001f)
        assertEquals(1, p.line!!.direction)
        assertTrue(p.watchZones)
    }

    @Test
    fun aLineWithoutZonesWatchesOnlyTheLine() {
        val onlyLine = MotionCamera(line = MotionLine(0f, 0.5f, 1f, 0.5f)).toParams(160, 90)
        assertFalse(onlyLine.watchZones)
        assertTrue(MotionCamera().toParams(160, 90).watchZones)
    }
}
