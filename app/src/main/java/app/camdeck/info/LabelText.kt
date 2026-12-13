package app.camdeck.info

/** What ML Kit's image labeling said about a picture, as short text for the photo viewer's info line. Pure, so it is unit tested. */
object LabelText {
    class Item(val text: String, val confidence: Float)

    /** 0.0..1.0 as a whole percent. */
    fun percent(confidence: Float): Int = Math.round(confidence.coerceIn(0f, 1f) * 100f)

    /** "Smile 92% \u00B7 Dog 88% \u00B7 Grass 71%", most sure first, at most [max] of them. */
    fun line(items: List<Item>, max: Int = 8): String {
        if (items.isEmpty()) return "Nothing recognised with enough certainty."
        return items.sortedByDescending { it.confidence }.take(max.coerceAtLeast(1))
            .joinToString(" \u00B7 ") { it.text + " " + percent(it.confidence) + "%" }
    }
}
