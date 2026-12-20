package app.camdeck.data

import app.camdeck.ui.detectionKind
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ExpressiveTest {
    @Test fun oldAndUnknownSettingsAreSafe() {
        assertFalse(Extras.fromJson(JSONObject()).expressive)
        val bad = JSONObject().put("expressive", true).put("expressivePreset", "unknown")
        assertEquals(DeckPreset.CURRENT, Extras.fromJson(bad).activePreset)
    }

    @Test fun retiredIconPreferenceIsIgnoredInOldBackups() {
        for (enabled in listOf(false, true)) {
            val old = JSONObject().put("expressive", enabled).put("torahM3Buttons", true)
            val restored = Extras.fromJson(old)
            assertEquals(enabled, restored.expressive)
            assertFalse(restored.toJson().has("torahM3Buttons"))
        }
    }

    @Test fun automaticUsesAvailableSpaceAndTextScale() {
        val auto = ExpressiveLayout.AUTO
        assertEquals(auto, Extras.fromJson(JSONObject()).expressiveLayout)
        assertEquals(auto, Extras.fromJson(JSONObject().put("expressiveLayout", "invalid")).expressiveLayout)
        assertTrue(auto.compact(1024, 600, 1f))
        assertTrue(auto.compact(1340, 800, 1f))
        assertTrue(auto.compact(800, 1340, 1f))
        assertTrue(auto.compact(1199, 900, 1f))
        assertTrue(auto.compact(1200, 839, 1f))
        assertFalse(auto.compact(1200, 840, 1.1f))
        assertTrue(auto.compact(1400, 900, 1.2f))
        assertFalse(ExpressiveLayout.STANDARD.compact(800, 480, 1.2f))
        assertTrue(ExpressiveLayout.COMPACT.compact(1600, 1200, 1f))
        for (choice in ExpressiveLayout.entries) {
            val saved = Extras(expressive = false, expressiveLayout = choice)
            assertEquals(choice, Extras.fromJson(saved.toJson()).expressiveLayout)
        }
    }

    @Test fun disablingRestoresTheOriginalSettingsAcrossRestarts() {
        val original = Extras(theme = DeckTheme.SYSTEM, wallpaperColors = true,
            tintColors = mapOf("time" to -12345), textSizes = mapOf("DASHBOARD" to 110),
            homeGrid = true, homeTiles = listOf(HomeTile("clock", 0, 0, 6, 4)))
        for (preset in DeckPreset.entries) {
            val on = original.copy(expressive = true, expressivePreset = preset)
            val loaded = Extras.fromJson(JSONObject(on.toJson().toString()))
            assertEquals(preset, loaded.activePreset)
            val off = Extras.fromJson(loaded.copy(expressive = false).toJson())
            assertEquals(DeckPreset.CURRENT, off.activePreset)
            assertEquals(original.copy(expressivePreset = preset), off)
            assertEquals(preset, off.copy(expressive = true).activePreset)
        }
    }

    @Test fun detectionIconsLeaveUnknownLabelsAlone() {
        assertEquals("Animal", detectionKind("Animal (line)", false))
        assertEquals("Vehicle", detectionKind("vehicle", false))
        assertEquals("Person", detectionKind("Motion", true))
        assertNull(detectionKind("Doorbell", false))
    }
}
