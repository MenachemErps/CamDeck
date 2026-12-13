package app.camdeck.util

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Small persistent event log (like the Pi script's log file), viewable in Settings > Diagnostics.
 *
 * The file is written on its own background thread. Before, every line was written to storage on
 * whichever thread logged it, which is usually the main thread (camera status changes, music,
 * the watchdog), so a slow write could hold up the screen. A crash is the exception: its lines
 * rewrite the whole file at once from the in-memory list, before the process ends, so nothing
 * queued is lost.
 *
 * Every message goes through [LogRedactor] first, so a camera login, an API key or a token never reaches the log, the screen or an export.
 *
 * Detailed, per-area logging that is off unless switched on lives in [DebugLog] (Settings > Diagnostics > More logging); it is started
 * from [init] and keeps its own log, so it can never push this one's lines out.
 */
object EventLog {
    private const val MAX_LINES = 500
    private const val MAX_FILE_BYTES = 200_000L
    private val lines = ArrayDeque<String>()
    private val _flow = MutableStateFlow<List<String>>(emptyList())
    val flow: StateFlow<List<String>> = _flow
    @Volatile private var file: File? = null
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
    private val io: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "event-log").apply { isDaemon = true } }
    private val fileLock = Any()

    /** Number of the last line logged, and of the last line the file is known to contain. */
    private var seq = 0L
    private var writtenUpTo = 0L   // guarded by fileLock

    fun init(context: Context) {
        synchronized(this) {
            val f = File(context.filesDir, "events.log")
            file = f
            try {
                if (f.exists()) f.readLines().takeLast(MAX_LINES).forEach { lines.addLast(it) }
            } catch (_: Exception) {
            }
            _flow.value = lines.toList()
        }
        // Outside the lock above, and guarded: the detailed log can never stop this one from starting.
        try {
            DebugLog.init(context)
        } catch (_: Throwable) {
        }
    }

    fun log(tag: String, message: String) {
        val safe = LogRedactor.redact(message)
        val line: String
        val n: Long
        synchronized(this) {
            line = "${fmt.format(Date())} [$tag] $safe"
            lines.addLast(line)
            while (lines.size > MAX_LINES) lines.removeFirst()
            _flow.value = lines.toList()
            n = ++seq
        }
        Log.i("CamDeck", line)
        if (tag == "CRASH") {
            rewriteAll(n)
            return
        }
        try {
            io.execute { append(line, n) }
        } catch (_: Exception) {
        }
    }

    private fun append(line: String, n: Long) {
        synchronized(fileLock) {
            if (n <= writtenUpTo) return   // already in the file (a crash rewrote it)
            try {
                file?.let { f ->
                    f.appendText(line + "\n")
                    writtenUpTo = n
                    if (f.length() > MAX_FILE_BYTES) rewriteLocked()
                }
            } catch (_: Exception) {
            }
        }
    }

    /** Writes the whole in-memory log to the file now, on the calling thread. */
    private fun rewriteAll(upTo: Long) {
        synchronized(fileLock) {
            try {
                rewriteLocked()
                if (upTo > writtenUpTo) writtenUpTo = upTo
            } catch (_: Exception) {
            }
        }
    }

    private fun rewriteLocked() {
        val f = file ?: return
        val (text, n) = synchronized(this) { lines.joinToString("\n", postfix = "\n") to seq }
        f.writeText(text)
        if (n > writtenUpTo) writtenUpTo = n
    }

    fun clear() {
        val n: Long
        synchronized(this) {
            lines.clear()
            _flow.value = emptyList()
            n = seq
        }
        synchronized(fileLock) {
            try { file?.writeText("") } catch (_: Exception) {}
            writtenUpTo = n
        }
    }

    fun asText(): String = synchronized(this) { lines.joinToString("\n") }
}
