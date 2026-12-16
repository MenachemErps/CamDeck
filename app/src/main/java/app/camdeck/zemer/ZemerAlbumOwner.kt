package app.camdeck.zemer

/** Which approved artist an album is filed under. No Android in here, so every rule can be tested. */
object ZemerAlbumOwner {
    /**
     * [counts] is, for each approved artist (normalised name), how many songs of the album credit that artist. The owner is the one
     * credited on the most songs; a tie goes to the name that sorts first, so the same album always lands under the same artist
     * whatever order Zemer listed the songs in. Null when no approved artist is credited: an entry with a count of 0 (or less)
     * doesn't count as credited, so it can't own the album.
     */
    fun best(counts: Map<String, Int>): String? =
        counts.entries.filter { it.value > 0 }
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).firstOrNull()?.key
}
