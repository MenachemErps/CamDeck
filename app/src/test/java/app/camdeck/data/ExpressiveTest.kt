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

    @Test fun disablingRestoresTheOriginalSettingsAcrossRestarts() {
        val original = Extras(theme = DeckTheme.SYSTEM, wallpaperColors = true,
            tintColors = mapOf("time" to -12345), textSizes = mapOf("DASHBOARD" to 110),
            torahM3Buttons = false, homeGrid = true, homeTiles = listOf(HomeTile("clock", 0, 0, 6, 4)))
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
