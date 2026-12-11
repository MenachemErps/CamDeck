package app.camdeck.zemer

/** Knows when the queue Zemer is building has stopped growing. No Android in here, so every rule can be tested. */
object QueueSettle {
    /**
     * [sizes] are the queue sizes seen at successive checks. Settled when the last [stableChecks] checks all saw the same, non-zero
     * size. Zemer answers a start with the one song and then adds the rest of the album (or artist) a little at a time, so reading
     * the albums right after the first song appears only sees part of the queue.
     */
    fun settled(sizes: List<Int>, stableChecks: Int): Boolean =
        stableChecks > 0 && sizes.size >= stableChecks && sizes.takeLast(stableChecks).let { last -> last.first() > 0 && last.all { it == last.first() } }
}
