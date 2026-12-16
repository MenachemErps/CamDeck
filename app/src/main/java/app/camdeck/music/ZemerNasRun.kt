package app.camdeck.music

/**
 * The decisions one Zemer-to-NAS copy run ([ZemerNasCopy]) makes song by song, with no Android and no network, so they are unit
 * tested (ZemerNasRunTest). They used to be written straight into the copy loop, which is how two of them went wrong unnoticed
 * (Dec 16): a song that couldn't be made into an MP3 counted towards giving up, and a reconnect was tried for a song that was only
 * being stopped.
 *
 *  - [Streak]: when a run gives up. Only failures to copy count. A song passed over because no MP3 could be made of it ([Result.SKIPPED],
 *    its Ogg copy on the NAS stays) says nothing about the NAS: it neither counts nor ends a run of failures.
 *  - [mayReconnect]: when a song that failed is tried again on a new connection.
 *  - [etaMs] and [etaText]: the time left shown on the card.
 */
object ZemerNasRun {
    /** A run that copied nothing stops after this many failures in a row. */
    const val GIVE_UP_AFTER = 3

    /** A run that did copy some songs stops after this many failures in a row. */
    const val GIVE_UP_AFTER_PROGRESS = 5

    enum class Result { COPIED, SKIPPED, FAILED }

    /** Failures in a row allowed before giving up, when [done] songs were copied so far in this run. */
    fun limit(done: Int): Int = if (done == 0) GIVE_UP_AFTER else GIVE_UP_AFTER_PROGRESS

    /** Failures in a row. [record] says when the run should stop. */
    class Streak {
        var inRow = 0
            private set

        /** Records one song; [done] is how many songs this run has copied so far (counting this one if it was copied). True: give up. */
        fun record(r: Result, done: Int): Boolean {
            when (r) {
                Result.COPIED -> inRow = 0
                Result.SKIPPED -> Unit
                Result.FAILED -> inRow++
            }
            return r == Result.FAILED && inRow >= limit(done)
        }
    }

    /**
     * True when a song that failed may be sent again on a new connection: not for a song that was passed over ([skipped]), not while
     * the copy is being stopped ([stopping]), and only [max] times a run. The caller also checks that the connection itself was lost.
     */
    fun mayReconnect(skipped: Boolean, stopping: Boolean, used: Int, max: Int): Boolean = !skipped && !stopping && used < max

    /**
     * Time left in ms: the average time of the [handled] songs so far times the songs left of [total]. Null until [minHandled] songs
     * were handled (a guess from one or two songs is mostly noise) or when nothing is left.
     */
    fun etaMs(elapsedMs: Long, handled: Int, total: Int, minHandled: Int = 3): Long? {
        val left = total - handled
        if (handled < minHandled || handled <= 0 || left <= 0 || elapsedMs <= 0) return null
        return elapsedMs / handled * left
    }

    /** "about 12 min left", "about 2 h left", "about 2 h 5 min left". Rounded up to the minute, never less than 1 min. */
    fun etaText(ms: Long): String {
        val min = ((ms.coerceAtLeast(0L) + 59_999L) / 60_000L).coerceAtLeast(1L)
        if (min < 60) return "about $min min left"
        val h = min / 60
        val m = min % 60
        return if (m == 0L) "about $h h left" else "about $h h $m min left"
    }
}
