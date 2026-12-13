package app.camdeck.motion

/**
 * What the labels ML Kit gave a movement picture add up to. Pure (no Android), so it is unit tested.
 *
 * ML Kit's image labeling only says what is in a picture (a few hundred general words); it does not box things and it has no label
 * list that is guaranteed to hold the word "Person". So a kind is decided by whether ANY label is in one of the word lists below.
 * The lists are educated guesses at ML Kit's wording, to be tuned from the lines the app writes to Settings \u2192 Diagnostics.
 *
 * Priority: a person wins over an animal, an animal over a vehicle, whatever the confidences are, so a doubtful movement is kept
 * rather than ignored. [Kind.OTHER] means things were recognised and none was a person, animal or vehicle (plants, sky, shadows,
 * objects); [Kind.NONE] means nothing was recognised at all. Only OTHER is ever a reason to ignore a movement.
 */
object DetectionKinds {
    enum class Kind(val word: String) {
        PERSON("Person"),
        ANIMAL("Animal"),
        VEHICLE("Vehicle"),
        OTHER(""),
        NONE(""),
    }

    private val PERSON_WORDS = setOf(
        "person", "people", "human", "selfie", "crowd", "face", "head", "hair", "beard", "smile", "skin", "neck", "shoulder",
        "arm", "leg", "hand", "finger", "clothing", "jacket", "coat", "hat", "shirt", "jeans", "trousers", "footwear",
    )

    private val ANIMAL_WORDS = setOf(
        "animal", "pet", "dog", "puppy", "dog breed", "cat", "kitten", "bird", "horse", "fox", "deer", "rabbit", "squirrel",
        "raccoon", "mammal", "wildlife", "carnivore", "fur", "snout", "whiskers", "paw", "tail", "bear", "cow", "livestock", "rodent",
    )

    private val VEHICLE_WORDS = setOf(
        "car", "vehicle", "motor vehicle", "land vehicle", "truck", "van", "bus", "bicycle", "motorcycle", "wheel", "tire", "license plate",
    )

    /** [labels] are (text, confidence) as ML Kit gave them, already above its own confidence floor. */
    fun classify(labels: List<Pair<String, Float>>): Kind {
        if (labels.isEmpty()) return Kind.NONE
        val names = labels.map { it.first.trim().lowercase() }
        return when {
            names.any { it in PERSON_WORDS } -> Kind.PERSON
            names.any { it in ANIMAL_WORDS } -> Kind.ANIMAL
            names.any { it in VEHICLE_WORDS } -> Kind.VEHICLE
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
