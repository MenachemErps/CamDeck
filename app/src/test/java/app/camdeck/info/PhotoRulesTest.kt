package app.camdeck.info

import app.camdeck.info.PhotoRules.Config
import app.camdeck.info.PhotoRules.Label
import app.camdeck.info.PhotoRules.Private
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoRulesTest {
    private fun l(text: String, c: Float, index: Int = -1) = Label(index, text, c)

    /** What ML Kit said about the bath close-up that got through (a face in bubbles). */
    private val bathCloseUp = listOf(
        l("Skin", 0.95f), l("Smile", 0.89f), l("Fun", 0.79f), l("Mouth", 0.78f),
        l("Eyelash", 0.68f), l("Pattern", 0.61f), l("Flesh", 0.48f),
    )

    @Test
    fun theModelsOwnLabelsKeepAPictureOff() {
        val r = PhotoRules.reasons(listOf(l("Swimwear", 0.7f), l("Smile", 0.9f)), 0.6f, Config())
        assertEquals(listOf("Swimwear 70%"), r)
        assertTrue(PhotoRules.reasons(listOf(l("bathing", 0.8f)), 0.6f, Config()).isNotEmpty())
    }

    @Test
    fun belowTheLevelDoesNotCount() {
        assertTrue(PhotoRules.reasons(listOf(l("Bathing", 0.55f)), 0.6f, Config()).isEmpty())
    }

    @Test
    fun aLabelSwitchedOffDoesNotCount() {
        val cfg = Config(off = setOf(Private.BATHROOM))
        assertTrue(PhotoRules.reasons(listOf(l("Bathroom", 0.9f)), 0.6f, cfg).isEmpty())
        assertFalse(PhotoRules.reasons(listOf(l("Wetsuit", 0.9f)), 0.6f, cfg).isEmpty())
    }

    @Test
    fun otherNamesBelongToTheirSwitch() {
        for (n in listOf("Swimming", "Swimming pool", "Pool")) {
            assertEquals(n, listOf("Swimwear 99%"), PhotoRules.reasons(listOf(l(n, 0.99f)), 0.4f, Config()))
            assertTrue(n, PhotoRules.reasons(listOf(l(n, 0.99f)), 0.4f, Config(off = setOf(Private.SWIMWEAR))).isEmpty())
        }
        for (n in listOf("Bathtub", "Shower")) {
            assertEquals(n, listOf("Bathing 99%"), PhotoRules.reasons(listOf(l(n, 0.99f)), 0.4f, Config()))
        }
    }

    @Test
    fun theNumberIsUsedOnlyWithoutAName() {
        assertFalse(PhotoRules.reasons(listOf(l("", 0.9f, 68)), 0.6f, Config()).isEmpty())
        // A named label with a Swimwear number but another name is that other thing.
        assertTrue(PhotoRules.reasons(listOf(l("Something else", 0.9f, 68)), 0.6f, Config()).isEmpty())
    }

    @Test
    fun theBathCloseUpGetsThroughWithoutBareSkinAndIsCaughtWithIt() {
        assertTrue(PhotoRules.reasons(bathCloseUp, 0.4f, Config()).isEmpty())
        val r = PhotoRules.reasons(bathCloseUp, 0.4f, Config(bareSkin = true))
        assertEquals(listOf("Bare skin (Skin 95%, no clothing seen)"), r)
    }

    @Test
    fun clothingSureEnoughMeansDressed() {
        val dressed = bathCloseUp + l("Sleeve", 0.62f)
        assertTrue(PhotoRules.reasons(dressed, 0.6f, Config(bareSkin = true)).isEmpty())
        // Under the clothing level it doesn't count.
        val weak = bathCloseUp + l("Sleeve", 0.35f)
        assertFalse(PhotoRules.reasons(weak, 0.6f, Config(bareSkin = true, clothingPercent = 50)).isEmpty())
        // Shorts is not clothing for this (swimming).
        assertFalse(PhotoRules.reasons(bathCloseUp + l("Shorts", 0.9f), 0.6f, Config(bareSkin = true)).isEmpty())
    }

    @Test
    fun skinUnderItsLevelDoesNotCount() {
        assertTrue(PhotoRules.reasons(listOf(l("Skin", 0.80f)), 0.6f, Config(bareSkin = true, skinPercent = 85)).isEmpty())
        assertFalse(PhotoRules.reasons(listOf(l("Flesh", 0.86f)), 0.6f, Config(bareSkin = true, skinPercent = 85)).isEmpty())
    }

    @Test
    fun savedRulesComeBackAndJunkIsTheDefault() {
        val c = Config(off = setOf(Private.BATHROOM, Private.UNDERWATER), bareSkin = true, skinPercent = 90, clothingPercent = 40)
        assertEquals(c, Config.fromJson(c.toJson()))
        for (j in listOf(null, "", "x", "[1]")) assertEquals(Config(), Config.fromJson(j))
        val held = Config.fromJson("""{"off":["nope","WETSUIT"],"skin":10,"cloth":200}""")
        assertEquals(setOf(Private.WETSUIT), held.off)
        assertEquals(PhotoRules.MIN_SKIN, held.skinPercent)
        assertEquals(PhotoRules.MAX_CLOTHING, held.clothingPercent)
    }

    @Test
    fun theTagChangesWithEveryChoiceAndHasNoBar() {
        val base = Config().tag()
        assertFalse(base.contains("|"))
        assertTrue(base.startsWith("v" + PhotoRules.VERSION))
        assertNotEquals(base, Config(off = setOf(Private.BATHING)).tag())
        assertNotEquals(base, Config(bareSkin = true).tag())
        assertNotEquals(Config(bareSkin = true).tag(), Config(bareSkin = true, skinPercent = 90).tag())
        // Percentages don't matter while Bare skin is off.
        assertEquals(base, Config(skinPercent = 90).tag())
    }
}
