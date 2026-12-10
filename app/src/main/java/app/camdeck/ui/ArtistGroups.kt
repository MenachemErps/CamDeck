package app.camdeck.ui

import java.util.Locale

/**
 * How the Artists view groups songs, the way Poweramp, Musicolet and Symfonium do with "group by album artist":
 *
 *  - A song is listed under its album's album artist when the album has one, else under its own artist. A compilation tagged
 *    "Various Artists" is then one entry instead of being spread over every singer on it, and an artist's album with a guest
 *    singer on one song stays whole under that artist.
 *  - The album artist is decided per album, not per song: the first non-blank album-artist tag among the album's songs counts
 *    for all of them. Albums are often tagged unevenly (one song has the tag, the others don't), and per-song grouping would
 *    split such an album over two artists.
 *  - Names that differ only in case or spacing ("Shwekey", "shwekey ", "Yaakov  Shwekey") are one artist. The spelling of
 *    the first song seen is shown.
 *  - Songs without an album ([NO_ALBUM], e.g. Zemer queue songs) always use their own artist.
 *
 * Generic and free of Android, so it is unit-tested on its own (ArtistGroupsTest); the Library passes MusicPlayer.Track in.
 */
internal object ArtistGroups {
    const val UNKNOWN = "Unknown artist"

    /** The album id of a song that isn't in any album. */
    const val NO_ALBUM = 0L

    private val SPACES = Regex("\\s+")

    /** One entry of the Artists view: [key] identifies it (and is what is kept while it is open), [name] is shown. */
    data class Group<T>(val key: String, val name: String, val tracks: List<T>)

    /** The identity of an artist name: trimmed, inner spaces collapsed, lower case. */
    fun key(name: String): String = name.trim().replace(SPACES, " ").lowercase(Locale.ROOT)

    /** Each album's album artist: the first non-blank album-artist tag among its songs. Albums without one are not in the map. */
    fun <T> albumArtists(items: List<T>, albumId: (T) -> Long, albumArtist: (T) -> String): Map<Long, String> {
        val out = HashMap<Long, String>()
        for (x in items) {
            val id = albumId(x)
            if (id == NO_ALBUM || out.containsKey(id)) continue
            val a = albumArtist(x).trim()
            if (a.isNotEmpty()) out[id] = a
        }
        return out
    }

    /** The artist a song is listed under, given the album artists from [albumArtists]. */
    fun nameOf(albumArtists: Map<Long, String>, albumId: Long, artist: String): String =
        (if (albumId == NO_ALBUM) null else albumArtists[albumId]) ?: artist.trim().ifEmpty { UNKNOWN }

    /** The key of the artist a song is listed under (for "Go to artist"). */
    fun keyOf(albumArtists: Map<Long, String>, albumId: Long, artist: String): String = key(nameOf(albumArtists, albumId, artist))

    /**
     * [items] grouped by artist, the artists in natural name order ("Artist 2" before "Artist 10") and each artist's songs in
     * [inGroup] order. [albumArtists] should come from the whole library, so a search doesn't move a song to another artist.
     */
    fun <T> group(
        items: List<T>,
        albumArtists: Map<Long, String>,
        albumId: (T) -> Long,
        artist: (T) -> String,
        inGroup: Comparator<in T>,
    ): List<Group<T>> {
        val names = HashMap<String, String>()
        val byKey = LinkedHashMap<String, MutableList<T>>()
        for (x in items) {
            val name = nameOf(albumArtists, albumId(x), artist(x))
            val k = key(name)
            if (!names.containsKey(k)) names[k] = name
            byKey.getOrPut(k) { ArrayList() }.add(x)
        }
        return byKey.map { (k, list) -> Group(k, names[k] ?: k, list.sortedWith(inGroup)) }
            .sortedWith { a, b -> NaturalOrder.compare(a.name, b.name) }
    }
}
