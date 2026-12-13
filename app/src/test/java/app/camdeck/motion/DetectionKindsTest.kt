package app.camdeck.motion

import app.camdeck.motion.DetectionKinds.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

class DetectionKindsTest {
    private fun labels(vararg names: String) = names.mapIndexed { i, n -> n to (0.9f - i * 0.05f) }

    @Test
    fun aPersonIsRecognisedFromAnyOfItsWords() {
        assertEquals(Kind.PERSON, DetectionKinds.classify(labels("Person")))
        assertEquals(Kind.PERSON, DetectionKinds.classify(labels("Smile", "Tree")))
        assertEquals(Kind.PERSON, DetectionKinds.classify(labels("Grass", "Jacket")))
    }

    @Test
    fun anAnimalIsRecognised() {
        assertEquals(Kind.ANIMAL, DetectionKinds.classify(labels("Dog")))
        assertEquals(Kind.ANIMAL, DetectionKinds.classify(labels("Grass", "Carnivore")))
        assertEquals(Kind.ANIMAL, DetectionKinds.classify(labels("Bird")))
    }

    @Test
    fun aVehicleIsRecognised() {
        assertEquals(Kind.VEHICLE, DetectionKinds.classify(labels("Car")))
        assertEquals(Kind.VEHICLE, DetectionKinds.classify(labels("Motor vehicle", "Road")))
    }

    @Test
    fun plantsAndObjectsAloneAreOther() {
        assertEquals(Kind.OTHER, DetectionKinds.classify(labels("Tree", "Grass", "Sky")))
        assertEquals(Kind.OTHER, DetectionKinds.classify(labels("Leaf")))
    }

    @Test
    fun nothingRecognisedIsNoneNotOther() {
        assertEquals(Kind.NONE, DetectionKinds.classify(emptyList()))
    }

    @Test
    fun aStrongPersonWordBeatsAnAnimalWhateverTheConfidences() {
        assertEquals(Kind.PERSON, DetectionKinds.classify(listOf("Dog" to 0.95f, "Face" to 0.46f)))
        assertEquals(Kind.PERSON, DetectionKinds.classify(labels("Dog", "Smile")))
    }

    @Test
    fun anAnimalBeatsAVehicle() {
        assertEquals(Kind.ANIMAL, DetectionKinds.classify(listOf("Car" to 0.95f, "Cat" to 0.46f)))
    }

    @Test
    fun aBodyPartWordAloneDoesNotMakeADogAPerson() {
        assertEquals(Kind.ANIMAL, DetectionKinds.classify(labels("Dog", "Leg", "Fur")))
        assertEquals(Kind.ANIMAL, DetectionKinds.classify(labels("Hand", "Carnivore")))
    }

    @Test
    fun aBodyPartOrClothingWordWithNoAnimalStillMeansAPerson() {
        assertEquals(Kind.PERSON, DetectionKinds.classify(labels("Hand")))
        assertEquals(Kind.PERSON, DetectionKinds.classify(labels("Clothing", "Wheel")))
        assertEquals(Kind.PERSON, DetectionKinds.classify(labels("Leg", "Car")))
    }

    @Test
    fun darknessAndColourAloneSayNothingSoTheDetectionIsKept() {
        assertEquals(Kind.NONE, DetectionKinds.classify(labels("Darkness", "Night")))
        assertEquals(Kind.NONE, DetectionKinds.classify(labels("Black")))
        assertEquals(Kind.NONE, DetectionKinds.classify(labels("Monochrome", "Black and white", "Pattern")))
    }

    @Test
    fun darknessWithARealThingIsStillOther() {
        assertEquals(Kind.OTHER, DetectionKinds.classify(labels("Darkness", "Tree")))
    }

    @Test
    fun caseAndSpacesDoNotMatter() {
        assertEquals(Kind.PERSON, DetectionKinds.classify(listOf("  PERSON " to 0.8f)))
        assertEquals(Kind.ANIMAL, DetectionKinds.classify(listOf("dog BREED" to 0.8f)))
        assertEquals(Kind.NONE, DetectionKinds.classify(listOf(" DARKNESS " to 0.8f)))
    }

    @Test
    fun theTitleReplacesMotionWithTheKindOnlyWhenThereIsOne() {
        assertEquals("Person", DetectionKinds.title("Motion", Kind.PERSON))
        assertEquals("Animal", DetectionKinds.title("Motion", Kind.ANIMAL))
        assertEquals("Vehicle", DetectionKinds.title("Motion", Kind.VEHICLE))
        assertEquals("Motion", DetectionKinds.title("Motion", Kind.OTHER))
        assertEquals("Motion", DetectionKinds.title("Motion", Kind.NONE))
        assertEquals("Motion", DetectionKinds.title("Motion", null))
        assertEquals("Person (line)", DetectionKinds.title("Line crossed", Kind.PERSON))
        assertEquals("Line crossed", DetectionKinds.title("Line crossed", Kind.OTHER))
    }
}
