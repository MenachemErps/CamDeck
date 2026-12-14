package app.camdeck.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsLookTest {
    @Test
    fun aBlockOfOneRowIsRoundAtBothEnds() {
        assertEquals(SettingsLook.OUTER_DP, SettingsLook.topCorner(0, 1))
        assertEquals(SettingsLook.OUTER_DP, SettingsLook.bottomCorner(0, 1))
    }

    @Test
    fun theFirstRowIsRoundAtTheTopAndTheLastAtTheBottomAndTheOnesBetweenAreNot() {
        val n = 4
        assertEquals(SettingsLook.OUTER_DP, SettingsLook.topCorner(0, n))
        assertEquals(SettingsLook.INNER_DP, SettingsLook.bottomCorner(0, n))
        for (i in 1..2) {
            assertEquals(SettingsLook.INNER_DP, SettingsLook.topCorner(i, n))
            assertEquals(SettingsLook.INNER_DP, SettingsLook.bottomCorner(i, n))
        }
        assertEquals(SettingsLook.INNER_DP, SettingsLook.topCorner(3, n))
        assertEquals(SettingsLook.OUTER_DP, SettingsLook.bottomCorner(3, n))
    }

    @Test
    fun twoRowsMeetWithSmallCorners() {
        assertEquals(SettingsLook.INNER_DP, SettingsLook.bottomCorner(0, 2))
        assertEquals(SettingsLook.INNER_DP, SettingsLook.topCorner(1, 2))
    }

    @Test
    fun theCornersAreAPlainRoundEndAndASmallOneNotAPill() {
        assertTrue(SettingsLook.OUTER_DP > SettingsLook.INNER_DP)
        // A row is about 56 to 64 dp tall; an end corner of half that or more would make it a pill.
        assertTrue(SettingsLook.OUTER_DP < 28)
        assertTrue(SettingsLook.INNER_DP in 2..10)
    }

    @Test
    fun everyPageHasAShortDescription() {
        for (p in SettingsPage.entries) {
            val s = SettingsSubtitles.of(p)
            assertTrue(p.key, s.isNotBlank())
            // One line in the list: about 34 characters fit beside the icon.
            assertTrue(p.key + ": " + s, s.length <= 34)
        }
    }

    @Test
    fun noTwoPagesOfAGroupHaveTheSameDescription() {
        for ((group, pages) in SettingsPage.groups()) {
            val texts = pages.map { SettingsSubtitles.of(it) }
            assertEquals(group, texts.size, texts.toSet().size)
        }
    }

    @Test
    fun theMovementPageSaysItHasTheAnimalSetting() {
        assertTrue(SettingsSubtitles.of(SettingsPage.MOTION).contains("animals"))
    }
}
