package app.camdeck.music

/**
 * The play-order arithmetic behind Play next / Add to queue / Move with shuffle on, kept apart from the player so it can be tested
 * (QueueOrderTest). [MusicPlayer] reads the player's shuffle order, asks [place] for the new one and gives it back to Media3.
 */
internal object QueueOrder {
    /**
     * [order] (queue indexes in the order they play) with the songs of [block] taken out and put back together, in [block]'s own
     * order: right after [current] when [afterCurrent] (Play next, Move to play next), else at the end (Add to queue, Move to end).
     * The rest keeps its order. Indexes of [block] that aren't in [order] are ignored, and a repeated one counts once. If [current] isn't
     * in [order], "after current" means first.
     */
    fun place(order: List<Int>, block: List<Int>, current: Int, afterCurrent: Boolean): List<Int> {
        val present = order.toHashSet()
        val wanted = block.filter { it in present }.distinct()
        if (wanted.isEmpty()) return order
        val moving = wanted.toHashSet()
        val rest = order.filterTo(ArrayList(order.size)) { it !in moving }
        val at = if (afterCurrent) (rest.indexOf(current) + 1).coerceIn(0, rest.size) else rest.size
        rest.addAll(at, wanted)
        return rest
    }
}
