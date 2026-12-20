package app.camdeck.util

import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The parts of the app that can write detailed lines when switched on (Settings -> Diagnostics -> More logging). Only areas whose code
 * really writes lines are listed, so a switch never promises something that isn't there. Adding another area is one entry here and
 * `DebugLog.d(DebugArea.X) { ... }` lines in its code.
 */
enum class DebugArea(val key: String, val title: String, val hint: String) {
    STRIP(
        "strip", "UniFi detection strip",
        "Every event the console sends and why it is shown or skipped, picture tries and how long they take, grouping, and what is saved."
    ),
    MOTION(
        "motion", "Movement detection on this tablet",
        "Why checks wait, a summary every 30 seconds, lighting changes, detections, and what the person / animal look said and how long it took."
    ),
    PHOTOS(
        "photos", "Photos from a folder",
        "Looking through the folder, reading each picture and making its copies, how long each takes, and why one was skipped."
    ),
    NETWORK(
        "network", "Background network pacing",
        "When background requests wait for the cameras to settle and for how long, and when a transfer is slowed to protect the video."
    ),
    ZEMER(
        "zemer", "Zemer music",
        "When a song is asked for and how long it takes to start, when the song list is read from Zemer or left alone as fresh, what makes a read wait for music, and when an album read is refused."
    ),
    SPOTIFY(
        "spotify", "Spotify music",
        "How long a song takes to start after it was asked for, how long each check of what is playing takes, and when an answer was thrown away. Numbers only, never names."
    );

    companion object {
        fun of(key: String): DebugArea? = entries.firstOrNull { it.key == key }
    }
}

/**
 * Which areas are on and until when, and the time every switch stays on for. Pure (no Android), so it is unit tested.
 *
 * An area is on only until a time ([until], epoch ms) and then turns itself off, so detailed logging can't be left on by accident for
 * weeks. Reading a saved choice never throws, drops anything that has run out, ignores unknown areas and caps every time at
 * [MAX_HOURS] from now (a damaged or edited value can't keep it on for ever).
 */
data class DebugConfig(val until: Map<String, Long> = emptyMap(), val hours: Int = DEFAULT_HOURS) {
    fun untilOf(area: DebugArea): Long = until[area.key] ?: 0L

    fun isOn(area: DebugArea, nowMs: Long): Boolean = untilOf(area) > nowMs

    fun anyOn(nowMs: Long): Boolean = until.values.any { it > nowMs }

    fun turnOn(area: DebugArea, nowMs: Long): DebugConfig = copy(until = until + (area.key to nowMs + hours * HOUR_MS))

    fun turnOff(area: DebugArea): DebugConfig = copy(until = until - area.key)

    fun allOff(): DebugConfig = copy(until = emptyMap())

    fun withHours(h: Int): DebugConfig = copy(hours = normalHours(h))

    fun toJson(): String {
        val u = JSONObject()
        until.forEach { (k, v) -> u.put(k, v) }
        return JSONObject().put("hours", hours).put("until", u).toString()
    }

    companion object {
        const val DEFAULT_HOURS = 6
        const val MAX_HOURS = 24
        const val HOUR_MS = 3_600_000L
        val HOUR_CHOICES: List<Int> = listOf(1, 6, 24)

        fun normalHours(h: Int): Int = if (h in HOUR_CHOICES) h else DEFAULT_HOURS

        /** Reads saved text. Never throws: anything unreadable is "everything off". */
        fun fromJson(text: String?, nowMs: Long): DebugConfig {
            if (text.isNullOrBlank()) return DebugConfig()
            return try {
                val o = JSONObject(text)
                val u = LinkedHashMap<String, Long>()
                val m = o.optJSONObject("until")
                if (m != null) {
                    m.keys().forEach { k ->
                        if (DebugArea.of(k) != null) {
                            val v = m.optLong(k, 0L)
                            if (v > nowMs) u[k] = minOf(v, nowMs + MAX_HOURS * HOUR_MS)
                        }
                    }
                }
                DebugConfig(u, normalHours(o.optInt("hours", DEFAULT_HOURS)))
            } catch (_: Exception) {
                DebugConfig()
            }
        }
    }
}

/**
 * Keeps one area's lines from flooding. Pure, with the time passed in, so it is unit tested.
 *
 *  - A line identical to the one just before it, within [repeatWindowMs], is counted instead of written; the next different line is
 *    preceded by "(the line above was repeated N more time(s))".
 *  - At most [maxPerMinute] lines are kept in any minute; the rest are counted, and the next minute starts with one line saying how many
 *    were not kept. So a runaway loop costs a few lines, not the storage.
 * The summary lines are not themselves counted.
 */
class LineGate(private val maxPerMinute: Int = 120, private val repeatWindowMs: Long = 5_000L) {
    private var windowStart = Long.MIN_VALUE
    private var inWindow = 0
    private var dropped = 0
    private var last = ""
    private var lastAt = 0L
    private var repeats = 0

    /** The lines to write for [msg] at [nowMs]: nothing, the line, or a summary and the line. */
    fun offer(msg: String, nowMs: Long): List<String> {
        val out = ArrayList<String>(3)
        if (windowStart == Long.MIN_VALUE || nowMs < windowStart || nowMs - windowStart >= 60_000L) {
            if (dropped > 0) out += "... $dropped more line(s) were not kept: more than $maxPerMinute a minute"
            windowStart = nowMs
            inWindow = 0
            dropped = 0
        }
        if (msg == last && nowMs >= lastAt && nowMs - lastAt <= repeatWindowMs) {
            repeats++
            lastAt = nowMs
            return out
        }
        if (repeats > 0) {
            out += "(the line above was repeated $repeats more time(s))"
            repeats = 0
        }
        if (inWindow >= maxPerMinute) {
            dropped++
            last = ""
            return out
        }
        last = msg
        lastAt = nowMs
        inWindow++
        out += msg
        return out
    }
}

object DebugLogRules {
    const val MAX_MESSAGE = 400
    private val FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS")

    /** One line, at most [MAX_MESSAGE] characters. */
    fun clip(text: String): String {
        val one = text.replace('\r', ' ').replace('\n', ' ')
        return if (one.length <= MAX_MESSAGE) one else one.take(MAX_MESSAGE) + "..."
    }

    /** "12-13 16:04:05.123 [strip] the message". */
    fun format(nowMs: Long, area: DebugArea, msg: String, zone: ZoneId = ZoneId.systemDefault()): String =
        FMT.format(Instant.ofEpochMilli(nowMs).atZone(zone)) + " [" + area.key + "] " + msg
}
