package app.camdeck.ui

/** The albums opened or played most recently, newest first. No Android in here, so every rule can be tested. */
object RecentAlbums {
    const val MAX = 12

    /** [id] moves to the front (or is added there); each album is in the list once; at most [max] are kept. */
    fun touch(ids: List<Long>, id: Long, max: Int = MAX): List<Long> = (listOf(id) + ids.filter { it != id }).take(max)

    /**
     * [id] taken out of the list (Remove from Continue listening); the others keep their order. [resolve] maps a stored id to the
     * album it is shown as (see AlbumMerge), so removing an album also removes entries saved for its other copies.
     */
    fun remove(ids: List<Long>, id: Long, resolve: (Long) -> Long = { it }): List<Long> = ids.filter { resolve(it) != id }

    fun toCsv(ids: List<Long>): String = ids.joinToString(",")

    /** Reads what [toCsv] wrote. Anything that isn't a number is skipped, so a damaged value can't break the music page. */
    fun fromCsv(s: String, max: Int = MAX): List<Long> = s.split(',').mapNotNull { it.trim().toLongOrNull() }.distinct().take(max)
}
