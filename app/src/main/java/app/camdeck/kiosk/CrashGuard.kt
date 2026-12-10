package app.camdeck.kiosk

import android.content.Context
import android.content.SharedPreferences
import app.camdeck.util.EventLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Stops a crash that happens every time from turning into an endless relaunch loop.
 *
 * Before: every crash reopened the display 3 s later, and the keep-alive service and the watchdog
 * alarm reopened it too. A crash that repeats (bad stored value, broken widget) restarted the
 * tablet's app every few seconds forever, heating it up and never letting you reach Settings.
 *
 * Now every crash is recorded (time and where it happened):
 *  - fewer than 3 crashes in 10 minutes: back after 3 s, as before;
 *  - the 3rd crash in 10 minutes: back after 30 s, then 2 min, then 10 min, and in safe mode.
 * Safe mode skips Android widgets (the most likely outside cause); the cameras, clock, zmanim and
 * cards still work, and a red banner says what happened. It lasts until you tap "Try normal mode",
 * or until [AUTO_EXIT_MS] (24 h) pass with no new crash: on a wall tablet nobody may ever tap the
 * banner, and the widgets would otherwise stay off forever.
 * While the wait is running, the keep-alive service and the watchdog alarm don't reopen the
 * display either ([holdingRelaunch]); the crash handler's own alarm brings it back on time.
 *
 * Saved with commit() rather than apply(): when a crash is recorded the process is about to die.
 */
object CrashGuard {
    private const val PREFS = "crash_guard"
    private const val WINDOW_MS = 10 * 60_000L
    /** The longest wait [onCrash] ever asks for. */
    private const val MAX_HOLD_MS = 10 * 60_000L
    /** Safe mode ends by itself after this long without a crash. */
    const val AUTO_EXIT_MS = 24 * 60 * 60_000L
    private lateinit var sp: SharedPreferences

    data class Info(
        val safeMode: Boolean = false,
        /** Crashes in the last 10 minutes when the app started. */
        val recent: Int = 0,
        /** Exception and the first CamDeck line of the stack, e.g. "IllegalStateException: … (at Panels.kt:120)". */
        val last: String = "",
        val lastAt: Long = 0L,
    )

    private val _info = MutableStateFlow(Info())
    val info: StateFlow<Info> = _info
    val safeMode: Boolean get() = _info.value.safeMode

    fun init(context: Context) {
        sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _info.value = read()
        if (!maybeAutoExit()) {
            val i = _info.value
            if (i.safeMode) EventLog.log("Crash", "Starting in safe mode (Android widgets off). Last crash: ${i.last}")
        }
    }

    /**
     * True when safe mode should end on its own: [AUTO_EXIT_MS] since the last crash. A last-crash
     * time in the future (clock set back) is treated as "long ago" so it can't hold safe mode forever.
     */
    fun shouldAutoExit(safe: Boolean, lastAt: Long, now: Long): Boolean =
        safe && (now - lastAt >= AUTO_EXIT_MS || lastAt > now + MAX_HOLD_MS)

    /** Ends safe mode after a quiet day. Called at start-up and by the 15-minute watchdog alarm. */
    fun maybeAutoExit(): Boolean {
        if (!::sp.isInitialized) return false
        val i = read()
        if (!shouldAutoExit(i.safeMode, i.lastAt, System.currentTimeMillis())) return false
        sp.edit().putBoolean("safe", false).putString("times", "").putLong("holdUntil", 0L).apply()
        _info.value = read()
        EventLog.log("Crash", "Safe mode turned off by itself (no crash for 24 hours). Android widgets are back on.")
        return true
    }

    private fun times(): List<Long> =
        sp.getString("times", "").orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }

    private fun read(): Info {
        val now = System.currentTimeMillis()
        return Info(
            safeMode = sp.getBoolean("safe", false),
            recent = times().count { now - it in 0L until WINDOW_MS },
            last = sp.getString("last", "").orEmpty(),
            lastAt = sp.getLong("lastAt", 0L),
        )
    }

    /** Records a crash and returns how long to wait before reopening the display. */
    fun onCrash(error: Throwable): Long {
        if (!::sp.isInitialized) return 3_000L
        val now = System.currentTimeMillis()
        val all = (times() + now).filter { now - it in 0L until 60 * 60_000L }.takeLast(30)
        val recent = all.count { now - it < WINDOW_MS }
        val delay = when {
            recent < 3 -> 3_000L
            recent == 3 -> 30_000L
            recent == 4 -> 2 * 60_000L
            else -> MAX_HOLD_MS
        }
        val first = "${error.javaClass.simpleName}: ${error.message.orEmpty()}".take(160)
        val where = error.stackTrace.firstOrNull { it.className.startsWith("app.camdeck") }
            ?: error.stackTrace.firstOrNull()
        val summary = if (where != null) "$first (at ${where.fileName}:${where.lineNumber})" else first
        sp.edit()
            .putString("times", all.joinToString(","))
            .putBoolean("safe", sp.getBoolean("safe", false) || recent >= 3)
            .putString("last", summary)
            .putLong("lastAt", now)
            .putLong("holdUntil", now + delay)
            .commit()
        return delay
    }

    /**
     * True while the display should stay closed after repeated crashes.
     *
     * The stored end time is wall-clock time. If the tablet's clock is set back after a crash (an
     * internet time correction right after boot, for example), "now" could sit far before the end
     * time and the keep-alive service and watchdog would hold off for much longer than intended.
     * A wait can never be longer than [MAX_HOLD_MS], so anything further away is treated as over.
     */
    fun holdingRelaunch(): Boolean {
        if (!::sp.isInitialized) return false
        val remaining = sp.getLong("holdUntil", 0L) - System.currentTimeMillis()
        return remaining in 1L..MAX_HOLD_MS
    }

    /** "Try normal mode" on the banner: widgets back on and the crash count starts again. */
    fun leaveSafeMode() {
        if (!::sp.isInitialized) return
        sp.edit().putBoolean("safe", false).putString("times", "").putLong("holdUntil", 0L).apply()
        _info.value = read()
        EventLog.log("Crash", "Safe mode turned off from the banner")
    }
}
