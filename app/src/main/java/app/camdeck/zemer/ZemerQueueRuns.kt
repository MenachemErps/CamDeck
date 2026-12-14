package app.camdeck.zemer

/**
 * Which parts of Zemer's queue CamDeck removes when an album is played as that album. Pure (no Android), so it is unit tested.
 *
 * Zemer queues the whole container behind a tapped song (an artist's search is hundreds of songs), and keeps adding to it, so CamDeck removes
 * the songs that are not the album's. Before, that was one call to Zemer's player for every song: the Dec 13 evening log shows 211, 352 and
 * 347 songs removed in one go, each a message to Zemer's player service while it was still working out the song that was tapped. The
 * songs to remove are almost always one long run, so they are now removed as a few ranges ([toRemove]): the same result in a handful of calls.
 */
object QueueRuns {
    /**
     * The runs of positions in a queue of [size] songs that have to go, highest first, each as a range (both ends included). Position [keep]
     * (the song that is playing) always stays, whatever [stays] says, and splits a run in two; a [keep] outside the queue keeps nothing.
     * [stays] says whether the song at a position belongs to the album. Highest first, so removing the runs in this order never moves the
     * positions of the ones still to come.
     */
    fun toRemove(size: Int, keep: Int, stays: (Int) -> Boolean): List<IntRange> {
        val out = ArrayList<IntRange>()
        var i = size - 1
        while (i >= 0) {
            if (i == keep || stays(i)) {
                i--
                continue
            }
            var from = i
            while (from > 0 && (from - 1) != keep && !stays(from - 1)) from--
            out += from..i
            i = from - 1
        }
        return out
    }
}
