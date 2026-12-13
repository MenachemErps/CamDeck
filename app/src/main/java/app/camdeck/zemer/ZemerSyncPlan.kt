package app.camdeck.zemer

/**
 * When the library of the approved artists' songs is read from the Zemer app again, and when reading has to wait. Pure (no Android), so it
 * is unit tested.
 *
 * Reading the library is a burst of requests to the Zemer app: every album of its library, every approved artist's folder, a search for each
 * artist and for some albums. Zemer answers them in the same process that has to start the song someone has just tapped, and its searches go
 * out to the internet, so a burst at the wrong moment makes a song take a long time to start. Before, the whole burst ran every time CamDeck
 * connected to Zemer (every app start, update and reboot), again every 15 minutes, and on every Sync button. Now:
 *  - the saved list is trusted for [FULL_EVERY_MS]. A read is due only when that has passed, the approved artists changed, a Sync button was
 *    pressed, or the last read had a problem and [RETRY_AFTER_FAIL_MS] has passed;
 *  - the first automatic read after the app started waits [STARTUP_QUIET_MS], so it never lands on the first song of the day;
 *  - before each request the read waits while a song is being started ([ZemerQuiet]), and an automatic read also while music plays, for at
 *    most [WAIT_MAX_MS]; then it is put off and nothing is changed.
 */
object ZemerSyncPlan {
    /** How long the saved list is trusted. */
    const val FULL_EVERY_MS = 6 * 60 * 60_000L

    /** After a read that had a problem (Zemer didn't answer for part of it), the next automatic read waits this long. */
    const val RETRY_AFTER_FAIL_MS = 30 * 60_000L

    /** The first automatic read after the app started waits until the app has been running this long. */
    const val STARTUP_QUIET_MS = 90_000L

    /** A read that has to wait for music gives up after this long and tries again at the next 15-minute check. */
    const val WAIT_MAX_MS = 3 * 60_000L

    /** The approved artists as one text, whatever the order they were approved in. Empty names are left out. */
    fun approvedKey(names: List<String>): String =
        names.map { ZemerRules.normalize(it) }.filter { it.isNotEmpty() }.distinct().sorted().joinToString("|")

    /**
     * Whether the library is read from Zemer now.
     * [okAt]: when the last read without a problem finished (0 = none); [lastAt]: when the last read of any kind finished (0 = none);
     * [force]: a Sync button was pressed; [approvedChanged]: the approved artists are not the ones the saved list was read for.
     */
    fun due(now: Long, okAt: Long, lastAt: Long, force: Boolean, approvedChanged: Boolean): Boolean {
        if (force || approvedChanged) return true
        // A clock that was set back must not keep a list "fresh" for ever.
        if (okAt > now) return true
        if (okAt > 0L && now - okAt < FULL_EVERY_MS) return false
        // Stale, or never read without a problem: a recent attempt is not repeated at once.
        if (lastAt in 1..now && now - lastAt < RETRY_AFTER_FAIL_MS) return false
        return true
    }

    /** How much longer the first automatic read has to wait, given how long the app has been running. */
    fun startupWaitMs(sinceStartMs: Long): Long = (STARTUP_QUIET_MS - sinceStartMs).coerceIn(0L, STARTUP_QUIET_MS)
}

/**
 * When Zemer must be left alone because a song is being started. Pure, so it is unit tested. All times are milliseconds from a clock that
 * only goes forward; [sinceRequestMs] is the time since a song was last asked for (null = never).
 */
object ZemerQuiet {
    /** A song that was asked for this recently is still starting: Zemer may take a while to find it. */
    const val RECENT_MS = 60_000L

    fun recent(sinceRequestMs: Long?): Boolean = sinceRequestMs != null && sinceRequestMs in 0..RECENT_MS

    /** [buffering]: Zemer's player is waiting for the song's data (and is meant to play). */
    fun starting(buffering: Boolean, sinceRequestMs: Long?): Boolean = buffering || recent(sinceRequestMs)

    /**
     * Whether reading Zemer must wait. A song being started always makes it wait. Music that is already playing makes an automatic read
     * wait ([force] false) but not one that was asked for with the Sync button.
     */
    fun mustWait(force: Boolean, buffering: Boolean, playing: Boolean, sinceRequestMs: Long?): Boolean =
        starting(buffering, sinceRequestMs) || (!force && playing)
}
