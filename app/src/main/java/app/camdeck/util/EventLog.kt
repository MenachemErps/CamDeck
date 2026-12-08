package app.camdeck.util

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Small persistent event log (like the Pi script's log file), viewable in Settings > Diagnostics. */
object EventLog {
    private const val MAX_LINES = 500
    private const val MAX_FILE_BYTES = 200_000L
    private val lines = ArrayDeque<String>()
    private val _flow = MutableStateFlow<List<String>>(emptyList())
    val flow: StateFlow<List<String>> = _flow
    private var file: File? = null
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)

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
    }

    fun log(tag: String, message: String) {
        val line: String
        synchronized(this) {
            line = "${fmt.format(Date())} [$tag] $message"
            lines.addLast(line)
            while (lines.size > MAX_LINES) lines.removeFirst()
            _flow.value = lines.toList()
            try {
                file?.let { f ->
                    f.appendText(line + "\n")
                    if (f.length() > MAX_FILE_BYTES) f.writeText(lines.joinToString("\n", postfix = "\n"))
                }
            } catch (_: Exception) {
            }
        }
        Log.i("CamDeck", line)
    }

    fun clear() {
        synchronized(this) {
            lines.clear()
            _flow.value = emptyList()
            try { file?.writeText("") } catch (_: Exception) {}
        }
    }

    fun asText(): String = synchronized(this) { lines.joinToString("\n") }
}
