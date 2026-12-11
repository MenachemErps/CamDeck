package app.camdeck.ui

/**
 * One entry per album when the same album is in more than one place (on the tablet, on a network share, in Zemer), like the
 * duplicate-album merging of Symfonium and Plex. Without it Home and Albums showed the album once per source, and an artist's
 * songs twice.
 *
 *  - Albums with the same [key] are copies of one album. A null key is never merged (no album name, Zemer's "Other songs",
 *    no artist: too likely to be different albums that only share a name).
 *  - Only copies in a different place are merged: the copy with the lowest [rank] is kept (the caller ranks tablet before
 *    network before Zemer, so the copy that needs no connection plays) and the copies with a higher rank are hidden. Albums of
 *    the same rank are all kept: two albums with one name on the same share are more likely two discs or two editions than
 *    copies. When several are kept, the hidden copies point to the first of them.
 *  - The list keeps its order; hidden copies are just left out.
 *  - [Result.aliasOf] maps every hidden copy's id to the kept one, so a pin, a Continue listening entry or a Go to album made on
 *    any copy still finds the album. [Result.copies] is how many places a kept album is in (only when more than one).
 *
 * Generic and free of Android (AlbumMergeTest).
 */
internal object AlbumMerge {
    data class Result<A>(val albums: List<A>, val aliasOf: Map<Long, Long>, val copies: Map<Long, Int>) {
        /** The id of the album shown for [id] (itself when it isn't a hidden copy). */
        fun resolve(id: Long): Long = aliasOf[id] ?: id

        /** Whether [id] is a hidden copy. */
        fun isHidden(id: Long): Boolean = aliasOf.containsKey(id)
    }

    fun <A> merge(albums: List<A>, id: (A) -> Long, key: (A) -> String?, rank: (A) -> Int): Result<A> {
        val byKey = LinkedHashMap<String, MutableList<A>>()
        for (a in albums) key(a)?.let { k -> byKey.getOrPut(k) { ArrayList() }.add(a) }
        val alias = HashMap<Long, Long>()
        val copies = HashMap<Long, Int>()
        for (members in byKey.values) {
            if (members.size < 2) continue
            val bestRank = members.minOf { rank(it) }
            val hidden = members.filter { rank(it) > bestRank }
            if (hidden.isEmpty()) continue
            val keptId = id(members.first { rank(it) == bestRank })
            copies[keptId] = 1 + hidden.size
            for (m in hidden) alias[id(m)] = keptId
        }
        if (alias.isEmpty()) return Result(albums, emptyMap(), emptyMap())
        return Result(albums.filter { !alias.containsKey(id(it)) }, alias, copies)
    }
}
