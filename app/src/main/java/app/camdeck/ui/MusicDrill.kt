package app.camdeck.ui

/** How an artist's songs are split for the drill-down in the music library. No Android in here, so every rule can be tested. */
object MusicDrill {
    /** [albums] are the real albums (two or more songs, in album order); [singles] are everything else, by title. */
    class Split<T>(val albums: List<List<T>>, val singles: List<T>)

    /**
     * Groups [tracks] by album. A group of one song, a group with no album name and the "Other songs" pile (songs whose album isn't
     * known yet) are not albums: their songs are listed one by one as singles, so a single is always reachable and an "Other songs"
     * pile doesn't hide behind an album row.
     */
    fun <T> split(
        tracks: List<T>, albumId: (T) -> Long, albumName: (T) -> String, title: (T) -> String,
        otherName: String, inAlbum: Comparator<T>,
    ): Split<T> {
        val albums = ArrayList<List<T>>()
        val singles = ArrayList<T>()
        for (group in tracks.groupBy(albumId).values) {
            val name = albumName(group.first()).trim()
            if (group.size < 2 || name.isEmpty() || name.equals(otherName, ignoreCase = true)) singles.addAll(group)
            else albums.add(group.sortedWith(inAlbum))
        }
        albums.sortBy { albumName(it.first()).lowercase() }
        singles.sortBy { title(it).lowercase() }
        return Split(albums, singles)
    }
}
