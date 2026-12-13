package app.camdeck.protect

import app.camdeck.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * What the strip does when UniFi Protect sends more than one detection for what is really one visit (a person walking up the steps
 * can give two or more events from the same camera a few seconds apart, each with its own picture).
 *  - [ALL]: show every one of them (how it always worked, and the default);
 *  - [FIRST]: show only the first of each visit;
 *  - [LATEST]: show only the latest of each visit.
 */
enum class GroupMode(val key: String) {
    ALL("all"),
    FIRST("first"),
    LATEST("latest");

    companion object {
        /** The mode saved under [key]; anything unknown (or nothing saved yet) is [ALL]. */
        fun of(key: String?): GroupMode = GroupMode.entries.firstOrNull { it.key == key } ?: ALL
    }
}

/**
 * The pure rule for what counts as one visit. No Android, so it is unit tested.
 *
 * Detections of the same camera count as one visit when they are within [windowSec] of the first one of the visit (not of each
 * other, so a long chain of detections can't grow into one endless visit). Different cameras are never merged. Which one of a visit is
 * kept is up to the mode. The result is newest first.
 *
 * A picture can fail: the snapshot that was asked for the moment the event began may not come, or the event's own picture may not exist
 * (yet). So when the chosen detection of a visit has no picture ([ready] is false) it takes the picture of the nearest other detection of the
 * same visit that has one ([lend]): for "first" the next ones, for "latest" the earlier ones. If none has one, the chosen detection is
 * returned as it is. This only happens when a mode that picks one of several is on; "show all" never borrows.
 *
 * It must be applied before anything is counted: the strip's "Most shown at once" and the number of saved detections both count the
 * result, so with one picture per visit the number on the screen is the number of visits.
 */
object DetectionGrouping {
    const val DEFAULT_WINDOW_SEC = 60
    val WINDOW_RANGE: IntRange = 10..300

    fun <T> collapse(
        items: List<T>,
        mode: GroupMode,
        windowSec: Int,
        cameraOf: (T) -> String,
        atOf: (T) -> Long,
        ready: (T) -> Boolean = { true },
        lend: (T, T) -> T = { chosen, _ -> chosen },
    ): List<T> {
        if (mode == GroupMode.ALL || items.size < 2) return items
        val windowMs = windowSec.coerceIn(WINDOW_RANGE.first, WINDOW_RANGE.last) * 1000L
        val out = ArrayList<T>(items.size)
        for (group in items.groupBy(cameraOf).values) {
            val sorted = group.sortedBy(atOf)
            var i = 0
            while (i < sorted.size) {
                val start = atOf(sorted[i])
                var j = i
                while (j + 1 < sorted.size && atOf(sorted[j + 1]) - start <= windowMs) j++
                out += standIn(sorted, i, j, mode, ready, lend)
                i = j + 1
            }
        }
        return out.sortedByDescending(atOf)
    }

    /** The detection that stands for the visit [first]..[last] of [sorted] (oldest first), borrowing a picture when it has none. */
    private fun <T> standIn(sorted: List<T>, first: Int, last: Int, mode: GroupMode, ready: (T) -> Boolean, lend: (T, T) -> T): T {
        val chosen = sorted[if (mode == GroupMode.FIRST) first else last]
        if (ready(chosen)) return chosen
        val donor = if (mode == GroupMode.FIRST) {
            (first + 1..last).firstOrNull { ready(sorted[it]) }
        } else {
            (last - 1 downTo first).firstOrNull { ready(sorted[it]) }
        }
        return if (donor == null) chosen else lend(chosen, sorted[donor])
    }
}

/**
 * [DetectionGrouping.collapse] for detections: a visit's chosen detection that has no picture (still loading, or failed) shows the
 * picture of its nearest neighbour in the visit that has one. Its own time, label and id stay, and its own picture replaces the borrowed
 * one when it arrives.
 */
fun collapseDetections(items: List<Detection>, mode: GroupMode, windowSec: Int): List<Detection> =
    DetectionGrouping.collapse(
        items, mode, windowSec, { it.cameraId }, { it.at },
        { it.image != null },
        { chosen, donor -> chosen.copy(image = donor.image, imageFailed = false) },
    )

/**
 * The two saved choices ([GroupMode] and the window), in the small cache store like the other small choices, so the settings schema and
 * the UniFi preferences file are untouched. Reading never throws; anything missing or unreadable is the default (show all, 60 s).
 */
object DetectionGroupPrefs {
    private const val MODE_KEY = "det_group_mode"
    private const val SEC_KEY = "det_group_sec"

    private val _mode = MutableStateFlow(GroupMode.ALL)
    private val _windowSec = MutableStateFlow(DetectionGrouping.DEFAULT_WINDOW_SEC)
    val mode: StateFlow<GroupMode> = _mode
    val windowSec: StateFlow<Int> = _windowSec
    @Volatile private var loaded = false

    /** Reads the saved choices once. Safe to call from every screen and from the saving code. */
    fun load() {
        if (loaded || !Prefs.ready) return
        loaded = true
        try {
            _mode.value = GroupMode.of(Prefs.getCache(MODE_KEY))
            val s = Prefs.getCache(SEC_KEY)?.toIntOrNull() ?: DetectionGrouping.DEFAULT_WINDOW_SEC
            _windowSec.value = s.coerceIn(DetectionGrouping.WINDOW_RANGE.first, DetectionGrouping.WINDOW_RANGE.last)
        } catch (_: Exception) {
        }
    }

    fun setMode(value: GroupMode) {
        load()
        _mode.value = value
        try {
            Prefs.putCache(MODE_KEY, value.key)
        } catch (_: Exception) {
        }
    }

    fun setWindow(value: Int) {
        load()
        val v = value.coerceIn(DetectionGrouping.WINDOW_RANGE.first, DetectionGrouping.WINDOW_RANGE.last)
        _windowSec.value = v
        try {
            Prefs.putCache(SEC_KEY, v.toString())
        } catch (_: Exception) {
        }
    }
}
