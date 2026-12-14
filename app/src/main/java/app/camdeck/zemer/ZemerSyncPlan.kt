package app.camdeck.zemer

/**
 * When the library of the approved artists' songs is read from the Zemer app again, and when reading has to wait. Pure (no Android), so it
 * is unit tested.
 *
 * Reading the library is a burst of requests to the Zemer app: every album of its library, every approved artist's folder, a search for each
 * artist and for some albums. Zemer answers them in the same process that has to start the song someone has just tapped, and its searches go
 * out to the internet, so a burst at the wrong moment makes a song take a long time to start, or not start at all. Before, the whole burst ran every
 * time CamDeck connected to Zemer (every app start, update and reboot), again every 15 minutes, and on every Sync button. Then (Dec 13) the saved
 * list was trusted for six hours, but a read could still start in the middle of the day, minutes after an update, which is when somebody is most
 * likely to tap a song. Now:
 *  - **an automatic read only runs in the quiet hours** ([QUIET_FROM_HOUR] to [QUIET_UNTIL_HOUR], 2 to 6 AM), when nobody is playing music. It is
 *    due then when the saved list is older than [FULL_EVERY_MS] (so about once a night), or half an hour after a read that had a problem;
 *  - it runs at any hour, at once, when the approved artists changed (the saved copy remembers which ones it was read for), when a Sync button was
 *    pressed, or when nothing was ever read (there is no list to show yet);
 *  - a list saved by an older version, which doesn't know which artists it was read for, is taken as read for the current ones ([restored]), so
 *    the first update that has this rule doesn't make a read run by itself in the daytime;
 *  - the first automatic read after the app started waits [STARTUP_QUIET_MS];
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

    /** The automatic read runs from this hour of the day (inclusive) ... */
    const val QUIET_FROM_HOUR = 2

    /** ... until this one (exclusive): 2:00 to 5:59 AM, the same hours as the overnight photo preload. */
    const val QUIET_UNTIL_HOUR = 6

    /** True when [hour] (0 to 23, the tablet's local time) is in the quiet hours. */
    fun quietHour(hour: Int): Boolean = hour in QUIET_FROM_HOUR until QUIET_UNTIL_HOUR

    /** The approved artists as one text, whatever the order they were approved in. Empty names are left out. */
    fun approvedKey(names: List<String>): String =
        names.map { ZemerRules.normalize(it) }.filter { it.isNotEmpty() }.distinct().sorted().joinToString("|")

    /**
     * Whether the library is read from Zemer now.
     * [okAt]: when the last read without a problem finished (0 = none); [lastAt]: when the last read of any kind finished (0 = none);
     * [force]: a Sync button was pressed; [approvedChanged]: the approved artists are not the ones the saved list was read for;
     * [quietNow]: it is one of the quiet hours ([quietHour]); [everRead]: a read has finished before (so there is a saved list to show).
     * The last two default to true, which is the plain age rule.
     */
    fun due(
        now: Long, okAt: Long, lastAt: Long, force: Boolean, approvedChanged: Boolean,
        quietNow: Boolean = true, everRead: Boolean = true,
    ): Boolean {
        if (force || approvedChanged) return true
        // Nothing was ever read: there is no list to show, so the first read isn't put off to the night.
        if (!everRead) return true
        // A list that exists is refreshed only in the quiet hours.
        if (!quietNow) return false
        // A clock that was set back must not keep a list "fresh" for ever.
        if (okAt > now) return true
        if (okAt > 0L && now - okAt < FULL_EVERY_MS) return false
        // Stale, or never read without a problem: a recent attempt is not repeated at once.
        if (lastAt in 1..now && now - lastAt < RETRY_AFTER_FAIL_MS) return false
        return true
    }

    /**
     * What a saved list says about itself when it is loaded: when it was last read without a problem, and for which approved artists.
     * A copy saved by this version has both ([hasKey]). A copy saved by an older version has neither: its artists are taken to be the current
     * ones ([currentKey]) and its last good read its own time ([savedAt]). Before, such a copy came back with no artists, which counted as "the
     * approved artists changed" and made a full read start at any hour, about 90 s after the first start of the new version: the moment somebody
     * is most likely to tap a song. Now it is simply an old list: it is refreshed at night like any other, and at once if the artists really
     * differ (an artist approved or removed while the app was away is seen by [due] through the changed key as before, for a copy that has one).
     * Returns (okAt, syncedKey).
     */
    fun restored(hasKey: Boolean, savedKey: String, currentKey: String, savedAt: Long, savedOkAt: Long): Pair<Long, String> =
        if (hasKey) savedOkAt to savedKey else savedAt.coerceAtLeast(0L) to currentKey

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
