package app.camdeck.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLayoutStarterTest {
    private val tiles = HomeLayout.starter()
    private fun tile(key: String) = tiles.first { it.key == key }

    @Test
    fun aNewInstallHasTheSixTilesOfTheOwnersScreen() {
        assertEquals(listOf("clock", "camera", "music", "zmanim", "weather", "month"), tiles.map { it.key })
        assertTrue(tiles.all { it.key in HomeLayout.BUILT_IN })
    }

    @Test
    fun everyTileIsInsideTheGridAndNoTwoOverlap() {
        for (t in tiles) {
            assertTrue(t.key, t.x >= 0 && t.y >= 0 && t.right <= HomeLayout.COLS && t.bottom <= HomeLayout.ROWS)
        }
        for (i in tiles.indices) for (j in i + 1 until tiles.size) assertFalse(tiles[i].key + " / " + tiles[j].key, tiles[i].overlaps(tiles[j]))
    }

    @Test
    fun theTilesFillTheWholeGridWithNoGap() {
        assertEquals(HomeLayout.COLS * HomeLayout.ROWS, tiles.sumOf { it.w * it.h })
    }

    @Test
    fun noTileIsSmallerThanItsMinimumSoNothingIsChangedWhenItIsUsed() {
        for (t in tiles) assertEquals(t.key, t, HomeLayout.clamp(t))
    }

    @Test
    fun theClockIsAboveTheCameraAndTheMusicAndZmanimAreBelowItSideBySide() {
        val cam = tile("camera")
        assertEquals(cam.x, tile("clock").x)
        assertEquals(cam.w, tile("clock").w)
        assertEquals(cam.y, tile("clock").bottom)
        assertEquals(cam.bottom, tile("music").y)
        assertEquals(cam.bottom, tile("zmanim").y)
        assertEquals(tile("music").right, tile("zmanim").x)
        assertEquals(cam.right, tile("zmanim").right)
    }

    @Test
    fun theWeatherIsAboveTheMonthCalendarOnTheRight() {
        val cam = tile("camera")
        assertEquals(cam.right, tile("weather").x)
        assertEquals(tile("weather").x, tile("month").x)
        assertEquals(tile("weather").bottom, tile("month").y)
        assertEquals(HomeLayout.COLS, tile("weather").right)
        assertEquals(HomeLayout.ROWS, tile("month").bottom)
    }

    @Test
    fun theLayoutSurvivesBeingSavedAndReadBack() {
        assertEquals(tiles, HomeLayout.fromJson(HomeLayout.toJson(tiles)))
        // And inside the extras, which is where it is kept.
        val back = Extras.fromJson(Extras(homeTiles = tiles).toJson())
        assertEquals(tiles, back.homeTiles)
    }

    @Test
    fun theCameraHasTheOtherTilesBelowItAndOnItsRight() {
        val regions = HomeLayout.regions(tiles)
        assertNotNull(regions)
        assertFalse(regions!!.fixedOverflows)
        assertEquals(setOf("weather", "month"), regions.right.map { it.key }.toSet())
        assertEquals(setOf("clock", "camera", "music", "zmanim"), regions.fixed.map { it.key }.toSet())
        assertTrue(regions.left.isEmpty())
    }

    // ---- the four times on the Zmanim card

    @Test
    fun theStarterZmanimAreTheFourOnTheOwnersCard() {
        assertEquals(listOf("alos", "shma", "chatzos", "shkiah"), STARTER_ZFIELDS.map { it.key })
        assertTrue(STARTER_ZFIELDS.all { it.spot == ZSpot.CARD })
    }

    @Test
    fun aNewSettingsObjectShowsThoseFourOnTheCardAndNothingNextToTheClock() {
        val s = AppSettings()
        assertEquals(STARTER_ZFIELDS, s.zFields)
        assertTrue(s.zFields.none { it.spot == ZSpot.CLOCK || it.spot == ZSpot.UNDER_FEED })
    }

    @Test
    fun aSettingsFileOrBackupWithoutTheListStillGetsTheOldDefault() {
        val old = AppSettings.fromJson(JSONObject().put("cameras", JSONArray()))
        assertEquals(DEFAULT_ZFIELDS, old.zFields)
        assertEquals(11, old.zFields.size)
    }

    @Test
    fun aSavedListIsUsedAsItIs() {
        val chosen = listOf(ZField("netz", ZSpot.CLOCK), ZField("tzeis", ZSpot.CARD))
        val back = AppSettings.fromJson(AppSettings(zFields = chosen).toJson())
        assertEquals(chosen, back.zFields)
    }
}
