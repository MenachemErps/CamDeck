package app.camdeck.music

import java.time.LocalDateTime

/** The Shabbos / Yom Tov lock as one stretch of time. Pure (no Android), so it is unit tested. */
object LockChain {
    /**
     * The lock [now] is in, as one window: the window containing [now] that ends last, carried on through every window that starts
     * before (or exactly when) the stretch so far ends. Overlapping windows are one continuous lock, so the end shown is the end of
     * the whole stretch. Before, a Yom Tov worked out offline right after Shabbos showed Shabbos's end as the time the lock ends,
     * although the lock went straight on. Only the end shown changes: which moments are locked stays exactly the same.
     * Null when no window contains [now].
     */
    fun current(all: List<ShabbosGuard.Window>, now: LocalDateTime): ShabbosGuard.Window? {
        var w = all.filter { !now.isBefore(it.start) && now.isBefore(it.end) }.maxByOrNull { it.end } ?: return null
        while (true) {
            val end = w.end
            val next = all.filter { !it.start.isAfter(end) && it.end.isAfter(end) }.maxByOrNull { it.end } ?: break
            w = ShabbosGuard.Window(w.start, next.end, w.estimated || next.estimated)
        }
        return w
    }
}
