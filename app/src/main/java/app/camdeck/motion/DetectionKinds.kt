package app.camdeck.motion

/**
 * What the labels ML Kit gave a movement picture add up to. Pure (no Android), so it is unit tested.
 *
 * ML Kit's image labeling only says what is in a picture (a few hundred general words); it does not box things and it has no label
 * list that is guaranteed to hold the word "Person". So a kind is decided by whether ANY label is in one of the word lists below.
 * The lists are educated guesses at ML Kit's wording, to be tuned from the lines the app writes to Settings \u2192 Diagnostics.
 *
 * Order, so a doubtful movement is kept and named rather than ignored:
 *  1. a **strong** person word (Person, Face, Smile, ...) means [Kind.PERSON];
 *  2. otherwise an animal word means [Kind.ANIMAL]. A body-part or clothing word (Leg, Hand, Clothing ...) is only a **weak** person
 *     word: a dog can be labeled "Leg", so a weak word alone doesn't beat an animal word;
 *  3. otherwise a weak person word means [Kind.PERSON];
 *  4. otherwise a vehicle word means [Kind.VEHICLE].
 *
 * An **animal label has to be sure enough** ([classify]'s animalMin, Settings \u2192 Cameras \u2192 What moved): the detector accepts any label at 45%
 * or more, and a long list of animal words (fur, tail, pet, mammal, carnivore ...) at 45% turned shadows and night pictures into "Animal". A
 * label from the animal list that is under the chosen percentage is left out as if ML Kit had not given it, so it can neither make the movement an
 * animal nor beat a weak person word; what else is in the picture decides, and with nothing else the movement is [Kind.NONE] (kept as plain Motion).
 *
 * [Kind.OTHER] means things were recognised and none was a person, animal or vehicle (plants, sky, objects); [Kind.NONE] means nothing
 * was recognised, or only words that say nothing about what is there (Darkness, Night, Black, Monochrome ...: what an infrared
 * night picture of a person can come back as). Only OTHER is ever a reason to ignore a movement for being plants, shadows or objects; an
 * [Kind.ANIMAL] is ignored only when animals are switched off.
 */
object DetectionKinds {
    enum class Kind(val word: String) {
        PERSON("Person"),
        ANIMAL("Animal"),
        VEHICLE("Vehicle"),
        OTHER(""),
        NONE(""),
    }

    private val STRONG_PERSON_WORDS = setOf("person", "people", "human", "selfie", "crowd", "face", "beard", "smile")

    private val WEAK_PERSON_WORDS = setOf(
        "head", "hair", "skin", "neck", "shoulder", "arm", "leg", "hand", "finger",
        "clothing", "jacket", "coat", "hat", "shirt", "jeans", "trousers", "footwear",
    )

    private val ANIMAL_WORDS = setOf(
        "animal", "pet", "dog", "puppy", "dog breed", "cat", "kitten", "bird", "horse", "fox", "deer", "rabbit", "squirrel",
        "raccoon", "mammal", "wildlife", "carnivore", "fur", "snout", "whiskers", "paw", "tail", "bear", "cow", "livestock", "rodent",
    )

    private val VEHICLE_WORDS = setOf(
        "car", "vehicle", "motor vehicle", "land vehicle", "truck", "van", "bus", "bicycle", "motorcycle", "wheel", "tire", "license plate",
    )

    /** Words that say nothing about what is in the picture (the light, the colour, the texture), so they can't be a reason to ignore it. */
    private val UNINFORMATIVE_WORDS = setOf(
        "darkness", "night", "black", "monochrome", "black and white", "white", "grey", "gray", "blur", "pattern", "texture",
        "light", "lighting", "atmosphere",
    )

    /**
     * [labels] are (text, confidence 0 to 1) as ML Kit gave them, already above its own confidence floor. A label from the animal list whose
     * confidence is under [animalMin] is not counted at all (0 counts every one, which is how it worked before this setting existed).
     */
    fun classify(labels: List<Pair<String, Float>>, animalMin: Float = 0f): Kind {
        if (labels.isEmpty()) return Kind.NONE
        val names = labels
            .filter { (text, confidence) -> !(text.trim().lowercase() in ANIMAL_WORDS && confidence < animalMin) }
            .map { it.first.trim().lowercase() }
        // Only weak animal guesses were given: nothing sure was recognised, so it is kept as plain Motion.
        if (names.isEmpty()) return Kind.NONE
        return when {
            names.any { it in STRONG_PERSON_WORDS } -> Kind.PERSON
            names.any { it in ANIMAL_WORDS } -> Kind.ANIMAL
            names.any { it in WEAK_PERSON_WORDS } -> Kind.PERSON
            names.any { it in VEHICLE_WORDS } -> Kind.VEHICLE
            names.all { it in UNINFORMATIVE_WORDS } -> Kind.NONE
            else -> Kind.OTHER
        }
    }

    /** The line under a detection: the kind's word in place of the plain "Motion", kept short enough for the small thumbnail. */
    fun title(base: String, kind: Kind?): String {
        val word = kind?.word.orEmpty()
        if (word.isEmpty()) return base
        return if (base == "Line crossed") "$word (line)" else word
    }
}
