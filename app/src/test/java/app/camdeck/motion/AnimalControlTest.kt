package app.camdeck.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimalControlTest {
    private fun labels(vararg l: Pair<String, Float>) = l.toList()

    // ---- how sure an animal label must be

    @Test
    fun withNoMinimumAnAnimalLabelCountsAsBefore() {
        val l = labels("Fur" to 0.46f, "Darkness" to 0.9f)
        assertEquals(DetectionKinds.Kind.ANIMAL, DetectionKinds.classify(l))
        assertEquals(DetectionKinds.classify(l), DetectionKinds.classify(l, 0f))
    }

    @Test
    fun anAnimalLabelUnderTheMinimumIsNotCounted() {
        val l = labels("Fur" to 0.6f, "Darkness" to 0.9f)
        assertEquals(DetectionKinds.Kind.ANIMAL, DetectionKinds.classify(l, 0.5f))
        // Under 80% the weak guess goes, and a night picture with nothing else is just "nothing recognised".
        assertEquals(DetectionKinds.Kind.NONE, DetectionKinds.classify(l, 0.8f))
    }

    @Test
    fun aSureAnimalStillCountsAndTheMinimumIsInclusive() {
        assertEquals(DetectionKinds.Kind.ANIMAL, DetectionKinds.classify(labels("Dog" to 0.95f), 0.8f))
        assertEquals(DetectionKinds.Kind.ANIMAL, DetectionKinds.classify(labels("Dog" to 0.8f), 0.8f))
        assertEquals(DetectionKinds.Kind.NONE, DetectionKinds.classify(labels("Dog" to 0.96f), 0.97f))
    }

    @Test
    fun aWeakAnimalGuessNoLongerHidesAPersonShownByAWeakWord() {
        val l = labels("Clothing" to 0.6f, "Fur" to 0.5f)
        // Before: the animal word beat the weak person word.
        assertEquals(DetectionKinds.Kind.ANIMAL, DetectionKinds.classify(l, 0f))
        assertEquals(DetectionKinds.Kind.PERSON, DetectionKinds.classify(l, 0.8f))
    }

    @Test
    fun aStrongPersonWordStillWinsWhateverTheMinimumIs() {
        val l = labels("Person" to 0.7f, "Fur" to 0.5f)
        assertEquals(DetectionKinds.Kind.PERSON, DetectionKinds.classify(l, 0f))
        assertEquals(DetectionKinds.Kind.PERSON, DetectionKinds.classify(l, 0.9f))
    }

    @Test
    fun theMinimumOnlyAffectsAnimalWords() {
        assertEquals(DetectionKinds.Kind.VEHICLE, DetectionKinds.classify(labels("Car" to 0.5f), 0.9f))
        assertEquals(DetectionKinds.Kind.PERSON, DetectionKinds.classify(labels("Face" to 0.5f), 0.9f))
        assertEquals(DetectionKinds.Kind.OTHER, DetectionKinds.classify(labels("Plant" to 0.5f), 0.9f))
        assertEquals(DetectionKinds.Kind.NONE, DetectionKinds.classify(emptyList(), 0.9f))
    }

    @Test
    fun capitalsAndSpacesInTheLabelDoNotMatter() {
        assertEquals(DetectionKinds.Kind.ANIMAL, DetectionKinds.classify(labels(" DOG " to 0.9f), 0.8f))
        assertEquals(DetectionKinds.Kind.NONE, DetectionKinds.classify(labels(" DOG " to 0.6f), 0.8f))
    }

    // ---- the switches

    @Test
    fun animalsAreOffAndTheyNeedAtLeastEightyPercentByDefault() {
        val c = MotionAiConfig()
        assertFalse(c.animals)
        assertEquals(80, c.animalPercent)
        assertEquals(0.8f, c.animalMin, 0.0001f)
    }

    @Test
    fun theDetectionWaitsForTheLookWhenTheLookCanDropIt() {
        // Naming off: nothing waits.
        assertFalse(MotionAiConfig().waitsForLook)
        assertFalse(MotionAiConfig(tag = false, onlyKeep = true).waitsForLook)
        // Naming on with animals off (the default): an animal is dropped, so it waits.
        assertTrue(MotionAiConfig(tag = true).waitsForLook)
        // Naming on with animals shown and nothing else to drop: added at once, named afterwards.
        assertFalse(MotionAiConfig(tag = true, animals = true).waitsForLook)
        // Plants and shadows dropped: waits, whatever animals do.
        assertTrue(MotionAiConfig(tag = true, animals = true, onlyKeep = true).waitsForLook)
        assertTrue(MotionAiConfig(tag = true, animals = false, onlyKeep = true).waitsForLook)
    }

    @Test
    fun whatIsSavedComesBackTheSame() {
        val c = MotionAiConfig(tag = true, crop = true, onlyKeep = false, animals = true, animalPercent = 65)
        assertEquals(c, MotionAiConfig.fromJson(c.toJson()))
    }

    @Test
    fun aChoiceSavedBeforeAnimalsExistedKeepsItsSwitchesAndHidesAnimals() {
        val old = """{"tag":true,"crop":true,"only":false}"""
        val c = MotionAiConfig.fromJson(old)
        assertTrue(c.tag)
        assertTrue(c.crop)
        assertFalse(c.animals)
        assertEquals(80, c.animalPercent)
    }

    @Test
    fun aSavedPercentIsHeldToFiftyThroughNinetyFive() {
        assertEquals(50, MotionAiConfig.fromJson("""{"ap":5}""").animalPercent)
        assertEquals(95, MotionAiConfig.fromJson("""{"ap":500}""").animalPercent)
        assertEquals(70, MotionAiConfig.fromJson("""{"ap":70}""").animalPercent)
        // A value built in code that is out of range is held when it is used.
        assertEquals(0.5f, MotionAiConfig(animalPercent = 1).animalMin, 0.0001f)
        assertEquals(0.95f, MotionAiConfig(animalPercent = 200).animalMin, 0.0001f)
    }

    @Test
    fun unreadableTextIsTheDefaultAndNeverThrows() {
        for (junk in listOf(null, "", "  ", "not json", "[1]")) assertEquals(junk.toString(), MotionAiConfig(), MotionAiConfig.fromJson(junk))
    }
}
