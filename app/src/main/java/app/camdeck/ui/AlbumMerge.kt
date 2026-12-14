package app.camdeck.ui

/**
 * One entry per album when the same album is in more than one place (on the tablet, on a network share, in Zemer), like the
 * duplicate-album merging of Symfonium and Plex. Without it Home and Albums showed the album once per source, and an artist's
 * songs twice.
 *
 *  - Albums with the same [key] are copies of one album. A null key is never merged (no album name, Zemer's "Other songs",
 *    no artist: too likely to be different albums that only share a name).
 *  - The copy kept (shown, and the one that plays) is the best COMPLETE copy: among the copies that have the whole album, the one
 *    with the lowest [rank] (the caller ranks tablet before network before Zemer, so the copy that needs no connection plays).
 *    A copy is complete when it has as many songs as the largest copy, or every song any copy has ([songs], compared by title
 *    with [songKey]). Before (Dec 14) the lowest rank always won, so one song Zemer had downloaded to the tablet hid the
 *    whole album on the share or in Zemer, and the album showed with one track.
 *  - When no copy is complete (each place has some of the songs), the copy with the most songs is kept; equal counts go by rank.
 *  - Copies in the same place: two albums with one name on the same share are more likely two discs or two editions than
 *    copies, so they are both kept, unless one has no song the other hasn't (then it is the same album twice, and only the
 *    larger shows). A copy hidden this way counts as a copy of the kept one like any other.
 *  - The list keeps its order; hidden copies are just left out.
 *  - [Result.aliasOf] maps every hidden copy's id to the kept one, so a pin, a Continue listening entry or a Go to album made on
 *    any copy still finds the album. [Result.copies] is how many places a kept album is in (only when more than one).
 *    [Result.hiddenOf] lists the hidden copies of each kept album, so e.g. its cover can come from another copy.
 *
 * Generic and free of Android (AlbumMergeTest).
 */
internal object AlbumMerge {
    data class Result<A>(
        val albums: List<A>,
        val aliasOf: Map<Long, Long>,
        val copies: Map<Long, Int>,
        val hiddenOf: Map<Long, List<A>> = emptyMap(),
    ) {
        /** The id of the album shown for [id] (itself when it isn't a hidden copy). */
        fun resolve(id: Long): Long = aliasOf[id] ?: id

        /** Whether [id] is a hidden copy. */
        fun isHidden(id: Long): Boolean = aliasOf.containsKey(id)
    }

    private val BRACKETS = Regex("[(\\[{][^)\\]}]*[)\\]}]")
    private val FEAT = Regex("\\s(feat\\.?|ft\\.?|featuring)\\s.*$")

    /**
     * What makes two song titles the same song: case, accents and Hebrew vowel marks, punctuation and spacing ignored, and
     * anything in brackets ("(Live)", "[Remastered]") and a "feat." part left out. Empty for a title with nothing left.
     */
    fun songKey(title: String): String {
        var t = title.lowercase()
        t = t.replace(BRACKETS, " ")
        t = t.replace(FEAT, " ")
        t = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD)
        val sb = StringBuilder(t.length)
        for (c in t) {
            val type = Character.getType(c)
            if (type == Character.NON_SPACING_MARK.toInt()) continue
            if (Character.isLetterOrDigit(c)) sb.append(c) else if (sb.isNotEmpty() && sb.last() != ' ') sb.append(' ')
        }
        return sb.toString().trim()
    }

    fun <A> merge(
        albums: List<A>,
        id: (A) -> Long,
        key: (A) -> String?,
        rank: (A) -> Int,
        songs: (A) -> List<String> = { emptyList() },
    ): Result<A> {
        val byKey = LinkedHashMap<String, MutableList<A>>()
        for (a in albums) key(a)?.let { k -> byKey.getOrPut(k) { ArrayList() }.add(a) }
        val alias = HashMap<Long, Long>()
        val copies = HashMap<Long, Int>()
        val hiddenOf = HashMap<Long, MutableList<A>>()
        for (members in byKey.values) {
            if (members.size < 2) continue
            val n = members.size
            val sets = Array(n) { i -> songs(members[i]).map(::songKey).filter { it.isNotEmpty() }.toHashSet() }
            val counts = IntArray(n) { i -> maxOf(sets[i].size, songs(members[i]).size) }
            val ranks = IntArray(n) { i -> rank(members[i]) }

            // Same place, same album twice: the smaller one has no song the larger hasn't. Different songs: discs or editions, both kept.
            val dupOf = IntArray(n) { -1 }
            for (r in ranks.distinct()) {
                val same = (0 until n).filter { ranks[it] == r }.sortedByDescending { counts[it] }
                for (i in same.indices) {
                    val small = same[i]
                    if (sets[small].isEmpty()) continue
                    val big = same.subList(0, i).firstOrNull { b -> dupOf[b] < 0 && sets[b].containsAll(sets[small]) } ?: continue
                    dupOf[small] = big
                }
            }
            val distinct = (0 until n).filter { dupOf[it] < 0 }

            // Across places: the best complete copy.
            val all = HashSet<String>()
            distinct.forEach { all.addAll(sets[it]) }
            val most = distinct.maxOf { counts[it] }
            val complete = distinct.filter { i -> counts[i] >= most || (all.isNotEmpty() && sets[i].containsAll(all)) }
            val keepRank = complete.minOf { ranks[it] }
            // Every complete album of the winning place stays (discs, editions); copies elsewhere are hidden.
            val kept = complete.filter { ranks[it] == keepRank }.toHashSet()
            val keptId = id(members[(0 until n).first { it in kept }])
            val hidden = (0 until n).filter { it !in kept }
            if (hidden.isEmpty()) continue
            for (h in hidden) {
                val d = dupOf[h]
                val target = if (d >= 0 && d in kept) id(members[d]) else keptId
                alias[id(members[h])] = target
                hiddenOf.getOrPut(target) { ArrayList() }.add(members[h])
            }
            for (k in kept) {
                val c = hiddenOf[id(members[k])]?.size ?: 0
                if (c > 0) copies[id(members[k])] = 1 + c
            }
        }
        if (alias.isEmpty()) return Result(albums, emptyMap(), emptyMap())
        return Result(albums.filter { !alias.containsKey(id(it)) }, alias, copies, hiddenOf)
    }
}
