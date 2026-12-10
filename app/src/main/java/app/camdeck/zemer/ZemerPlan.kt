package app.camdeck.zemer

import java.util.Random

/**
 * Decisions about what to ask the Zemer app to play. No Android in here, so every rule can be tested.
 *
 * Zemer plays one "container" at a time: an album ("album/<id>"), an artist's songs ("artist/<id>"), a playlist, a search. A song is
 * addressed as "<container>/<songId>" and asking Zemer to play it queues the whole container and starts at that song.
 */
object ZemerPlan {
    /** One song of the library. [folder] orders containers; [trackNo] is its place on its album (0 = unknown). */
    data class Item(val zemer: String, val folder: String, val trackNo: Int)

    /** "album/A1/s9" -> "album/A1". A bare song id has no container. */
    fun container(id: String): String = id.substringBeforeLast('/', "")

    /** "album/A1/s9" -> "s9". */
    fun songId(id: String): String = id.substringAfterLast('/')

    private fun order(i: Item): Int = if (i.trackNo > 0) i.trackNo else Int.MAX_VALUE

    /**
     * The ids to hand to Zemer, one per container, in the order they should play: Zemer plays the first, and the rest follow when it ends.
     *  - [tapped] (a song picked in a list) starts its own container at that song, and that container goes first;
     *  - [whole] (Play all, Play folder, an album or artist row) starts every container at its first song (lowest track number);
     *  - containers are ordered by folder (artist, then album); with [shuffle] their order is mixed up.
     */
    fun starts(items: List<Item>, tapped: Item?, whole: Boolean, shuffle: Boolean, random: Random = Random()): List<String> {
        if (items.isEmpty()) return emptyList()
        val groups = LinkedHashMap<String, MutableList<Item>>()
        for (i in items) groups.getOrPut(container(i.zemer)) { mutableListOf() }.add(i)
        var keys = groups.keys.sortedWith(compareBy({ groups.getValue(it).first().folder.lowercase() }, { it }))
        val tappedKey = if (!whole && tapped != null && container(tapped.zemer) in groups) container(tapped.zemer) else null
        if (tappedKey != null) {
            val rest = keys.filter { it != tappedKey }
            keys = listOf(tappedKey) + (if (shuffle) rest.shuffled(random) else rest)
        } else if (shuffle) {
            keys = keys.shuffled(random)
        }
        return keys.map { k ->
            val g = groups.getValue(k)
            if (k == tappedKey && tapped != null) tapped.zemer
            else (g.minWithOrNull(compareBy({ order(it) }, { it.zemer })) ?: g.first()).zemer
        }
    }
}
