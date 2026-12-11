package app.camdeck.ui

/**
 * One entry per album when the same album is in more than one place (on the tablet, on a network share, in Zemer), like the
 * duplicate-album merging of Symfonium and Plex. Without it Home and Albums showed the album once per source.
 *
 *  - Albums with the same [key] are copies of one album. A null key is never merged (no album name, Zemer's "Other songs",
 *    no artist: too likely to be different albums that only share a folder-like name).
 *  - The copy with the lowest [rank] is kept and played (the caller ranks tablet before network before Zemer, so the copy that
 *    needs no connection plays). On a tie the first one in the list is kept.
 *  - It takes the place of the first copy in the list, so the list keeps its order.
 *  - [Result.aliasOf] maps every hidden copy's id to the kept one, so a pin, a Continue listening entry or a Go to album made on
 *    any copy still finds the album. [Result.copies] is how many copies a kept album stands for (only when more than one).
 *
 * Generic and free of Android (AlbumMergeTest).
 */
internal object AlbumMerge {
    data class Result<A>(val albums: List<A>, val aliasOf: Map<Long, Long>, val copies: Map<Long, Int>) {
        /** The id of the album shown for [id] (itself when it isn't a hidden copy). */
        fun resolve(id: Long): Long = aliasOf[id] ?: id
    }

    fun <A> merge(albums: List<A>, id: (A) -> Long, key: (A) -> String?, rank: (A) -> Int): Result<A> {
        val keys = albums.map(key)
        val byKey = LinkedHashMap<String, MutableList<A>>()
        albums.forEachIndexed { i, a -> keys[i]?.let { k -> byKey.getOrPut(k) { ArrayList() }.add(a) } }
        val kept = HashMap<String, A>()
        val alias = HashMap<Long, Long>()
        val copies = HashMap<Long, Int>()
        for ((k, members) in byKey) {
            if (members.size < 2) continue
            var best = members[0]
            for (m in members) if (rank(m) < rank(best)) best = m
            val bestId = id(best)
            kept[k] = best
            copies[bestId] = members.size
            for (m in members) if (m !== best) alias[id(m)] = bestId
        }
        if (kept.isEmpty()) return Result(albums, emptyMap(), emptyMap())
        val out = ArrayList<A>(albums.size)
        val placed = HashSet<String>()
        albums.forEachIndexed { i, a ->
            val k = keys[i]
            val best = if (k == null) null else kept[k]
            if (k == null || best == null) out += a
            else if (placed.add(k)) out += best
        }
        return Result(out, alias, copies)
    }
}
