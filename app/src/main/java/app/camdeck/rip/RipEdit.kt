package app.camdeck.rip

/** What the "check the names" screen does with what the user typed. No Android, so it can be tested. */
object RipEdit {
    fun cleanYear(s: String): String {
        val t = s.trim()
        return if (t.length == 4 && t.all { it.isDigit() }) t else ""
    }

    fun canConfirm(artist: String, album: String): Boolean = artist.isNotBlank() && album.isNotBlank()

    private fun normalized(m: AlbumMeta, trackCount: Int): AlbumMeta = m.copy(
        artist = m.artist.trim(), album = m.album.trim(), year = cleanYear(m.year),
        tracks = List(trackCount) { m.tracks.getOrNull(it)?.trim().orEmpty() },
    )

    /**
     * The names after the user's edits, with exactly [trackCount] titles. When nothing was really changed the original is
     * returned untouched, so it keeps its source ("Exact match on MusicBrainz") instead of being marked as typed by hand.
     */
    fun apply(base: AlbumMeta, artist: String, album: String, year: String, titles: List<String>, trackCount: Int): AlbumMeta {
        val edited = base.copy(
            artist = artist.trim(), album = album.trim(), year = cleanYear(year),
            tracks = List(trackCount) { titles.getOrNull(it)?.trim().orEmpty() },
        )
        return if (normalized(base, trackCount) == edited) base else edited
    }
}
