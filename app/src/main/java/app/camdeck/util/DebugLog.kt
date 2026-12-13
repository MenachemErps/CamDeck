package app.camdeck.util

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLongArray

/**
 * More detailed logging, area by area, for looking into a problem (Settings -> Diagnostics -> More logging). Off for every area until
 * switched on, and each area turns itself off again after a chosen time (1, 6 or 24 hours). The normal log ([EventLog]) is not touched:
 * these lines go to a log of their own, so they can never push its boots, crashes and reconnects out.
 *
 * How to write a line (anywhere, any thread):
 *
 *     DebugLog.d(DebugArea.STRIP) { "Event ${e.id} type=${e.type}" }
 *
 * The call is inline: while the area is off, the cost is one volatile read and the text is never built, so a call can sit in a busy loop.
 * Keep the lambda plain (build a string, no suspending calls, no side effects).
 *
 * Built so that it cannot hurt anything else:
 *  - it never throws to its caller: every step is caught, including building the text and running out of memory;
 *  - every line goes through [LogRedactor] first (camera logins, keys and tokens never reach it), is cut to [DebugLogRules.MAX_MESSAGE]
 *    characters and is kept off flooding by [LineGate] (repeats are counted, at most 120 lines a minute per area);
 *  - memory is bounded ([MAX_LINES] lines); the file (in the cache folder: never backed up, and the system may clear it) is written on its
 *    own low-priority thread with a bounded queue, so a slow disk drops lines instead of slowing anything, and is cut back to the newest
 *    lines when it passes [MAX_FILE_BYTES];
 *  - the choice is saved so it survives a restart, but a time that has run out is gone, and a saved time is capped at 24 hours from now.
 *
 * The viewer asks for a snapshot (it polls only while it is open), so nothing here updates a screen by itself.
 */
object DebugLog {
    private const val MAX_LINES = 1_500
    private const val MAX_FILE_BYTES = 400_000L
    private const val PREFS = "camdeck_debug"
    private const val KEY = "config"
    private const val TAG = "CamDeckDebug"

    /** For each area (by ordinal): when it turns off (epoch ms), 0 = off. Read without a lock on every call. */
    private val untilMs = AtomicLongArray(DebugArea.entries.size)
    @Volatile private var anyOn = false
    private var started = false
    private var config = DebugConfig()
    private val lines = ArrayDeque<String>()
    private val gates = Array(DebugArea.entries.size) { LineGate() }
    @Volatile private var file: File? = null
    @Volatile private var prefs: SharedPreferences? = null
    @Volatile private var fileBytes = 0L

    private val _state = MutableStateFlow(DebugConfig())

    /** What is on and for how long, for the settings card. The card compares the times with the clock itself. */
    val state: StateFlow<DebugConfig> = _state

    /** One thread, a short queue, and a full queue drops the line: logging can't build up a backlog. */
    private val io = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue<Runnable>(2_000),
        ThreadFactory { r -> Thread(r, "debug-log").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } },
        ThreadPoolExecutor.DiscardPolicy()
    )

    /** Reads the saved choice and the lines of the last run. Called once from [EventLog.init]; safe to call again. Never throws. */
    fun init(context: Context) {
        try {
            val app = context.applicationContext
            synchronized(this) {
                if (started) return
                val p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                prefs = p
                val f = File(app.cacheDir, "debug.log")
                file = f
                val now = System.currentTimeMillis()
                apply(DebugConfig.fromJson(p.getString(KEY, null), now), now)
                try {
                    if (f.isFile && f.length() <= MAX_FILE_BYTES * 2) {
                        f.readLines().takeLast(MAX_LINES).forEach { lines.addLast(it) }
                        fileBytes = f.length()
                    }
                } catch (_: Throwable) {
                }
                started = true
            }
        } catch (_: Throwable) {
        }
    }

    /** Makes [cfg] the choice in force. Call with the lock held. */
    private fun apply(cfg: DebugConfig, now: Long) {
        config = cfg
        for (a in DebugArea.entries) {
            val u = cfg.untilOf(a)
            untilMs.set(a.ordinal, if (u > now) u else 0L)
        }
        anyOn = DebugArea.entries.any { untilMs.get(it.ordinal) > 0L }
        _state.value = cfg
    }

    private fun persist(cfg: DebugConfig) {
        try {
            prefs?.edit()?.putString(KEY, cfg.toJson())?.apply()
        } catch (_: Throwable) {
        }
    }

    // ------------------------------------------------------------ writing a line

    /** True while [area] is on. A time that has run out switches the area off here, once. */
    @PublishedApi
    internal fun on(area: DebugArea): Boolean {
        if (!anyOn) return false
        val u = untilMs.get(area.ordinal)
        if (u == 0L) return false
        if (System.currentTimeMillis() < u) return true
        expire(area)
        return false
    }

    /** For code that needs to decide something before building a line (rare: [d] already builds nothing while off). */
    fun enabled(area: DebugArea): Boolean = on(area)

    /** Writes the line built by [msg] when [area] is on. Never throws; builds nothing while the area is off. */
    inline fun d(area: DebugArea, msg: () -> String) {
        if (!on(area)) return
        val text = try {
            msg()
        } catch (t: Throwable) {
            "(this line could not be built: " + t.javaClass.simpleName + ")"
        }
        write(area, text)
    }

    @PublishedApi
    internal fun write(area: DebugArea, text: String) {
        try {
            val now = System.currentTimeMillis()
            val safe = LogRedactor.redact(DebugLogRules.clip(text))
            val out = ArrayList<String>(3)
            synchronized(this) {
                for (m in gates[area.ordinal].offer(safe, now)) {
                    val line = DebugLogRules.format(now, area, m)
                    lines.addLast(line)
                    out += line
                }
                while (lines.size > MAX_LINES) lines.removeFirst()
            }
            for (line in out) {
                Log.d(TAG, line)
                try {
                    io.execute { append(line) }
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
        }
    }

    /** On the logging thread only. */
    private fun append(line: String) {
        try {
            val f = file ?: return
            f.appendText(line + "\n")
            fileBytes += line.length + 1
            if (fileBytes > MAX_FILE_BYTES) {
                val text = synchronized(this) { lines.joinToString("\n", postfix = "\n") }
                f.writeText(text)
                fileBytes = text.length.toLong()
            }
        } catch (_: Throwable) {
        }
    }

    // ------------------------------------------------------------ the switches

    /** Switches [area] on (for the chosen time) or off. Never throws. */
    fun setOn(area: DebugArea, on: Boolean) {
        try {
            val now = System.currentTimeMillis()
            val next: DebugConfig
            synchronized(this) {
                next = if (on) config.turnOn(area, now) else config.turnOff(area)
                apply(next, now)
            }
            persist(next)
            if (on) {
                EventLog.log("Debug", "More logging for " + area.title + " turned on for " + next.hours + " h")
                write(area, "More logging turned on for " + next.hours + " h; it turns itself off")
            } else {
                write(area, "More logging turned off")
                EventLog.log("Debug", "More logging for " + area.title + " turned off")
            }
        } catch (_: Throwable) {
        }
    }

    /** How long each switch stays on (1, 6 or 24 hours). Applies to the next time an area is switched on. */
    fun setHours(h: Int) {
        try {
            val now = System.currentTimeMillis()
            val next: DebugConfig
            synchronized(this) {
                next = config.withHours(h)
                apply(next, now)
            }
            persist(next)
        } catch (_: Throwable) {
        }
    }

    /** Switches every area off. */
    fun allOff() {
        try {
            val now = System.currentTimeMillis()
            val before: DebugConfig
            val next: DebugConfig
            synchronized(this) {
                before = config
                next = config.allOff()
                apply(next, now)
            }
            persist(next)
            if (before.anyOn(now)) EventLog.log("Debug", "More logging turned off for every area")
        } catch (_: Throwable) {
        }
    }

    /** An area's time has run out: switch it off and say so in the normal log. */
    @PublishedApi
    internal fun expire(area: DebugArea) {
        try {
            val now = System.currentTimeMillis()
            var did = false
            var hours = 0
            synchronized(this) {
                val u = config.untilOf(area)
                if (u in 1..now) {
                    val next = config.turnOff(area)
                    apply(next, now)
                    persist(next)
                    did = true
                    hours = next.hours
                }
            }
            if (did) EventLog.log("Debug", "More logging for " + area.title + " turned itself off (after its " + hours + " h)")
        } catch (_: Throwable) {
        }
    }

    // ------------------------------------------------------------ reading

    /** The newest [max] lines, oldest first. */
    fun snapshot(max: Int): List<String> = synchronized(this) { lines.toList().takeLast(max.coerceAtLeast(0)) }

    fun size(): Int = synchronized(this) { lines.size }

    /** All lines as text, cut from the front to at most [maxChars] characters (at a line start). */
    fun text(maxChars: Int = Int.MAX_VALUE): String {
        val all = synchronized(this) { lines.joinToString("\n") }
        if (all.length <= maxChars) return all
        val cut = all.substring(all.length - maxChars)
        val nl = cut.indexOf('\n')
        return if (nl >= 0) cut.substring(nl + 1) else cut
    }

    fun clear() {
        try {
            synchronized(this) { lines.clear() }
            io.execute {
                try {
                    file?.writeText("")
                    fileBytes = 0L
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
        }
    }
}
