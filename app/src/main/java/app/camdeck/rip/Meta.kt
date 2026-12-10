package app.camdeck.rip

import java.util.Locale

/** Where the names of an album came from. Shown to the user so they know how much to trust them. */
enum class MetaSource(val label: String) {
    DISC_ID("Exact match on MusicBrainz"),
    SEARCH("Found on MusicBrainz by name"),
    PHOTO("Read from your photo"),
    TAGS("Read from the files' own tags"),
    MANUAL("Typed by hand"),
    NONE("Not identified yet"),
}

data class AlbumMeta(
    val artist: String = "",
    val album: String = "",
    val year: String = "",
    /** One title per track, in order. Blank or missing entries become "Track 03". */
    val tracks: List<String> = emptyList(),
    /** MusicBrainz release ID (blank when not from MusicBrainz). */
    val mbid: String = "",
    val releaseGroup: String = "",
    val discNumber: Int = 1,
    val discCount: Int = 1,
    val source: MetaSource = MetaSource.NONE,
    val note: String = "",
) {
    val identified: Boolean get() = artist.isNotBlank() && album.isNotBlank()

    fun title(i: Int): String = tracks.getOrNull(i)?.trim().orEmpty().ifBlank { String.format(Locale.US, "Track %02d", i + 1) }
}

/** Turns names into something every file server accepts. Hebrew and other scripts are kept. */
object Names {
    private val ILLEGAL = Regex("[\\\\/:*?\"<>|\\u0000-\\u001F\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]")
    private val SPACES = Regex("\\s+")
    private val RESERVED = setOf("CON", "PRN", "AUX", "NUL") + (1..9).map { "COM$it" } + (1..9).map { "LPT$it" }

    /**
     * "AC/DC: Live" becomes "AC-DC - Live": a colon followed by a space reads as " - ", a slash as "-". Characters a
     * share refuses (? * < > | and control or direction marks) are dropped. Leading and trailing dots and spaces are
     * removed, long names are cut, and Windows' reserved names (CON, NUL, COM1 ...) get a leading underscore.
     */
    fun clean(raw: String, fallback: String, max: Int = 100): String {
        var s = raw.replace(": ", " - ").replace(':', '-').replace('/', '-').replace('\\', '-').replace('"', '\'')
            .replace(ILLEGAL, "").replace(SPACES, " ").trim().trim('.', ' ')
        if (s.length > max) s = s.take(max).trim().trim('.', ' ')
        if (s.isEmpty()) s = fallback
        if (s.uppercase(Locale.ROOT) in RESERVED) s = "_$s"
        return s
    }

    /** "03 - Title.flac" */
    fun trackFile(number: Int, title: String, ext: String): String =
        String.format(Locale.US, "%02d - ", number) + clean(title, String.format(Locale.US, "Track %02d", number)) + "." + ext.trimStart('.')

    /** Folder names for an album: Artist, then "Album (Year)" with "(Disc 2)" on later discs of a set. */
    fun albumFolders(m: AlbumMeta): List<String> {
        val artist = clean(m.artist, "Unknown Artist")
        var album = clean(m.album, "Unknown Album")
        if (m.year.length == 4 && m.year.all { it.isDigit() }) album = "$album (${m.year})"
        if (m.discCount > 1) album = "$album (Disc ${m.discNumber})"
        return listOf(artist, album)
    }
}
