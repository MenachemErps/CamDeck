package app.camdeck.music

/**
 * When the Zemer-to-NAS copy ([ZemerNasCopy]) looks again. No Android in here, so it is unit tested (ZemerNasScheduleTest).
 *
 * Gentle on purpose: once everything is on the NAS, a check is every 6 hours and costs one look at the tablet's music list (no NAS
 * connection at all). Only while songs are still waiting does it look sooner:
 *  - waiting for Shabbos / Yom Tov to end: every hour (no network; only the clock is checked), so the copy goes on soon after;
 *  - a run that copied something but left songs (stopped part way): again in an hour;
 *  - a run that copied nothing (the NAS was off, every song failed): 2, then 4, then 6 hours, so a NAS that is switched off for a
 *    week is not knocked on every hour.
 */
object ZemerNasSchedule {
    const val IDLE_MS = 6 * 3_600_000L
    const val RETRY_MS = 3_600_000L

    /** What a run ended with. [left] = songs still not on the NAS; [copied] = copied this run; [waiting] = held back by Shabbos / Yom Tov. */
    data class Outcome(val left: Int, val copied: Int = 0, val waiting: Boolean = false)

    /** Runs in a row that copied nothing although songs were left; 0 again after any progress or when nothing is left. */
    fun nextStreak(o: Outcome, streak: Int): Int = when {
        o.left <= 0 || o.copied > 0 -> 0
        o.waiting -> streak
        else -> (streak + 1).coerceAtMost(10)
    }

    /** How long to wait before the next look, given the run's [o] and the [streak] after it ([nextStreak]). */
    fun nextDelay(o: Outcome, streak: Int): Long = when {
        o.left <= 0 -> IDLE_MS
        o.waiting -> RETRY_MS
        streak <= 0 -> RETRY_MS
        else -> (RETRY_MS shl streak.coerceAtMost(3)).coerceAtMost(IDLE_MS)
    }
}
