package app.camdeck.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class HomeLayoutTest {
    @Test fun resizePushesNeighborsAndRoundTripsBeyondOldLimit() {
        val camera = HomeTile("camera", 0, 0, 24, 75)
        val clock = HomeTile("clock", 0, 75, 24, 2)
        val weather = HomeTile("weather", 0, 77, 24, 4)
        val result = HomeLayout.place(listOf(camera, clock, weather), camera.copy(h = 80))
        assertEquals(80, result.first { it.key == "clock" }.y)
        assertEquals(82, result.first { it.key == "weather" }.y)
        assertValid(result)
        assertEquals(result, HomeLayout.fromJson(JSONArray(HomeLayout.toJson(result).toString())))
    }

    @Test fun dropIsRejectedWhenItWouldPushAnotherTileOutOfBounds() {
        val limit = HomeLayout.MAX_ROWS
        val clock = HomeTile("clock", 0, limit - 2, 24, 2)
        val weather = HomeTile("weather", 0, 0, 24, 2)
        val before = listOf(clock, weather)
        assertEquals(before, HomeLayout.place(before, weather.copy(y = limit - 2)))
    }

    @Test fun firstFreeIncludesTheLastLegalRowAndRejectsFullGrid() {
        val limit = HomeLayout.MAX_ROWS
        val filled = (0 until limit - 2 step 2).map { HomeTile("w$it", 0, it, 24, 2) }
        val last = HomeTile("clock", 0, limit - 2, 24, 2)
        assertEquals(last, HomeLayout.firstFree(filled, "clock", 24, 2))
        assertNull(HomeLayout.firstFree(filled + last, "weather", 24, 2))
    }

    @Test fun loadRepairsExistingOverlapAndMigratesOldGrid() {
        val old = JSONObject().put("k", "clock").put("x", 2).put("y", 1).put("w", 6).put("h", 1)
        val weather = HomeTile("weather", 4, 2, 12, 4)
        val loaded = HomeLayout.fromJson(JSONArray().put(old).put(weather.toJson()))
        assertEquals(listOf(HomeTile("clock", 4, 2, 12, 2), weather.copy(y = 4)), loaded)
        assertValid(loaded)
        assertEquals(loaded, HomeLayout.fromJson(HomeLayout.toJson(loaded)))
    }

    @Test fun allPresetsAreValidAndStableAcrossReload() {
        val cards = HomeLayout.BUILT_IN.filterNot { it == "camera" || it == "clock" } + listOf("w1", "w2")
        for (preset in HomeLayout.Preset.entries) {
            val tiles = HomeLayout.preset(preset, AppSettings(), cards)
            assertValid(tiles)
            assertEquals(tiles, HomeLayout.fromJson(HomeLayout.toJson(tiles)))
        }
    }

    private fun assertValid(tiles: List<HomeTile>) {
        assertEquals(tiles.size, tiles.map { it.key }.distinct().size)
        tiles.forEachIndexed { index, tile ->
            assertEquals(tile, HomeLayout.clamp(tile))
            assertTrue(tiles.drop(index + 1).none { it.overlaps(tile) })
        }
    }
}
