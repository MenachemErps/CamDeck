package app.camdeck.ui

/**
 * Shortens the year at the end of the clock's Hebrew date (owner, Dec 12: "year can be two letters"):
 * "כ״א כסלו תשפ״ז" → "כ״א כסלו פ״ז", and "21 Kislev 5787" → "21 Kislev '87".
 *
 * Only the last word is touched, and only when it really is a year: a Hebrew word written with geresh / gershayim that
 * contains a hundreds letter (ק ר ש ת), or four digits starting with 5. The hundreds letters are dropped and the rest is
 * written again with gershayim (פ״ז) or a geresh when one letter is left (צ׳). Anything else comes back unchanged. Pure.
 */
internal object ClockYear {
    private const val GERESH = '\u05F3'
    private const val GERSHAYIM = '\u05F4'
    private val YEAR_DIGITS = Regex("^5\\d{3}$")

    fun short(text: String): String {
        val trimmed = text.trimEnd()
        val cut = trimmed.lastIndexOf(' ')
        if (cut <= 0) return text
        val head = trimmed.substring(0, cut)
        val last = trimmed.substring(cut + 1)
        val short = when {
            YEAR_DIGITS.matches(last) -> "'" + last.takeLast(2)
            isHebrewYear(last) -> hebrewTail(last) ?: return text
            else -> return text
        }
        return "$head $short"
    }

    private fun isHebrewYear(word: String): Boolean =
        word.any { it == GERSHAYIM || it == GERESH || it == '"' || it == '\'' } && word.any { it in '\u05E7'..'\u05EA' }

    /** The letters below 100 (א-צ, finals included), written with geresh / gershayim; null when none are left (e.g. ת״ת). */
    private fun hebrewTail(word: String): String? {
        val small = word.filter { it in '\u05D0'..'\u05E6' }
        return when (small.length) {
            0 -> null
            1 -> small + GERESH
            else -> small.dropLast(1) + GERSHAYIM + small.last()
        }
    }
}
