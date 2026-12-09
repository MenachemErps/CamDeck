package app.camdeck.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ClockTextPrefsTest {
    @Test fun clockLineOverridesRoundTripAlongsideExistingSizes() {
        val sizes = mapOf("DASHBOARD" to 110, "tile:clock" to 90, "clock:TIME" to 120,
            "clock:DATE" to 90, "clock:HEBREW" to 110, "clock:PARSHA" to 90,
            "clock:EVENTS" to 120, "clock:ZMANIM" to 110)
        val saved = Extras(textSizes = sizes).toJson().toString()
        assertEquals(sizes, Extras.fromJson(JSONObject(saved)).textSizes)
    }

    @Test fun missingOrUnsupportedOverridesFallBackToDefault() {
        val sizes = JSONObject().put("clock:TIME", 100).put("clock:EVENTS", -5).put("clock:DATE", 110)
        val restored = Extras.fromJson(JSONObject().put("textSizes", sizes))
        assertEquals(mapOf("clock:DATE" to 110), restored.textSizes)
        assertEquals(emptyMap<String, Int>(), Extras.fromJson(JSONObject()).textSizes)
    }
}
