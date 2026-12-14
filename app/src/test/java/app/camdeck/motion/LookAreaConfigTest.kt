package app.camdeck.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The look area is saved with the camera, comes back the same, and falls back to the zones. Also the Show vehicles switch. */
class LookAreaConfigTest {
    @Test
    fun theLookAreaIsSavedAndComesBack() {
        val cam = MotionCamera(
            enabled = true,
            zones = listOf(MotionZone(0.1f, 0.2f, 0.5f, 0.6f)),
            lookZones = listOf(MotionZone(0.55f, 0.1f, 0.9f, 0.9f), MotionZone(0f, 0.7f, 0.3f, 1f)),
        )
        val back = MotionJson.decode(MotionJson.encode(mapOf("c" to cam)))["c"]
        assertEquals(cam, back)
    }

    @Test
    fun settingsSavedBeforeTheLookAreaExistedHaveNone() {
        val old = """{"c":{"enabled":true,"sensitivity":3,"everyMs":500,"cooldownSec":20,"zones":[{"x1":0.1,"y1":0.1,"x2":0.5,"y2":0.5}]}}"""
        val c = MotionJson.decode(old)["c"]!!
        assertTrue(c.lookZones.isEmpty())
        assertEquals(1, c.zones.size)
    }

    @Test
    fun noLookAreaIsWrittenWhenThereIsNone() {
        assertFalse(MotionJson.encode(mapOf("c" to MotionCamera())).contains("\"look\""))
    }

    @Test
    fun atMostFourLookBoxesAndEachHeldToThePicture() {
        val boxes = (0 until 6).joinToString(",") { """{"x1":-1,"y1":0,"x2":2,"y2":0.5}""" }
        val c = MotionJson.decode("""{"c":{"look":[$boxes]}}""")["c"]!!
        assertEquals(MOTION_MAX_ZONES, c.lookZones.size)
        assertEquals(MotionZone(0f, 0f, 1f, 0.5f), c.lookZones[0])
    }

    @Test
    fun whatMlKitSeesIsTheLookAreaElseTheZonesElseEverything() {
        val zone = MotionZone(0.1f, 0.1f, 0.4f, 0.4f)
        val look = MotionZone(0.5f, 0.5f, 1f, 1f)
        assertEquals(listOf(look), MotionCamera(zones = listOf(zone), lookZones = listOf(look)).lookArea())
        assertEquals(listOf(zone), MotionCamera(zones = listOf(zone)).lookArea())
        assertTrue(MotionCamera().lookArea().isEmpty())
    }

    @Test
    fun theLookAreaDoesNotChangeWhatCountsAsMovement() {
        val withLook = MotionCamera(lookZones = listOf(MotionZone(0.5f, 0.5f, 1f, 1f))).toParams(160, 90)
        assertTrue(withLook.zones.isEmpty())
        assertTrue(withLook.watchZones)
    }

    // ---- Show vehicles

    @Test
    fun vehiclesAreShownByDefaultAndByOlderSavedChoices() {
        assertTrue(MotionAiConfig().vehicles)
        assertTrue(MotionAiConfig.fromJson("""{"tag":true,"animals":true}""").vehicles)
        assertTrue(MotionAiConfig.fromJson("not json").vehicles)
    }

    @Test
    fun theVehicleSwitchIsSavedAndComesBack() {
        val c = MotionAiConfig(tag = true, animals = true, vehicles = false)
        assertEquals(c, MotionAiConfig.fromJson(c.toJson()))
        assertFalse(MotionAiConfig.fromJson(c.toJson()).vehicles)
    }

    @Test
    fun hidingVehiclesMakesTheDetectionWaitForItsLook() {
        // Animals shown, vehicles shown: added at once, as before.
        assertFalse(MotionAiConfig(tag = true, animals = true).waitsForLook)
        // Vehicles hidden: the look can drop it, so it waits.
        assertTrue(MotionAiConfig(tag = true, animals = true, vehicles = false).waitsForLook)
        // Naming off: the switch does nothing.
        assertFalse(MotionAiConfig(tag = false, animals = true, vehicles = false).waitsForLook)
    }
}
