package app.camdeck.protect

import app.camdeck.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs

/** Which one is shown when UniFi and this tablet both report the same moment. */
enum class CrossPick(val key: String) {
    /** UniFi's detection stays, the tablet's is hidden (the default: Protect's own events are the more reliable of the two). */
    UNIFI("unifi"),

    /** The tablet's detection stays, UniFi's is hidden. */
    TABLET("tablet"),

    /** Whichever of the two came first stays. */
    FIRST("first");

    companion object {
        /** The choice saved under [key]; anything unknown (or nothing saved yet) is [UNIFI]. */
        fun of(key: String?): CrossPick = entries.firstOrNull { it.key == key } ?: UNIFI
    }
}

/**
 * The rule for one picture when UniFi Protect and this tablet's own movement detection both report the same moment. Pure (no Android), so it is
 * unit tested.
 *
 * Before, "Several detections for one visit" ([DetectionGrouping]) only combined UniFi detections of the same camera with each other; the tablet's
 * detections were never combined with anything, so with both on, one person walking up to the door gave two thumbnails (UniFi's and the tablet's).
 * Now a UniFi detection and a tablet detection that are within [windowSec] seconds of each other count as the same moment, and only one of them
 * is shown ([CrossPick] says which). This is applied to one tile's detections at a time (one CamDeck camera), after UniFi's own detections of a
 * visit have been combined, and only when the two are known to be about the same camera ([canMatch]).
 *
 * Pictures: when the one that stays has no picture (the snapshot failed, or the event has none yet) and the one that was hidden has, the one that
 * stays shows the hidden one's picture ([lend]), the same fallback as within a visit. Nothing is borrowed from a detection that is further away than
 * the window.
 */
object DetectionCrossMerge {
    const val DEFAULT_WINDOW_SEC = 10
    val WINDOW_RANGE: IntRange = 3..60

    fun clampWindow(sec: Int): Int = sec.coerceIn(WINDOW_RANGE.first, WINDOW_RANGE.last)

    /**
     * Whether the UniFi detections shown on a tile are known to be about the tile's own camera, so they can be compared with the tablet's detections
     * of it. [link] is the Protect camera the tile is linked to ("*" = all Protect cameras, "" = none); [protectCameras] is how many cameras the
     * console listed. With one specific camera, yes. With "all cameras" only when the console has exactly one: with several, an event of another
     * camera at the same moment would wrongly hide this camera's detection.
     */
    fun canMatch(link: String, protectCameras: Int): Boolean = when {
        link.isEmpty() -> false
        link == "*" -> protectCameras == 1
        else -> true
    }

    /**
     * [unifi] and [tablet] with the duplicates of the same moment left out (the order of each list is kept, UniFi's first). A pair is the same moment
     * when their times are within [windowSec] seconds (the end of the window counts). With [CrossPick.UNIFI] every tablet detection that is within the
     * window of any UniFi detection is hidden; with [CrossPick.TABLET] the other way round; with [CrossPick.FIRST] the detections are taken in time
     * order and one is hidden when a detection of the other kind that stays came no more than the window before it (at the same time UniFi's stays).
     * Detections of the same kind never hide each other here. With either list empty nothing is changed.
     */
    fun <T> merge(
        unifi: List<T>,
        tablet: List<T>,
        windowSec: Int,
        pick: CrossPick,
        atOf: (T) -> Long,
        ready: (T) -> Boolean = { true },
        lend: (T, T) -> T = { chosen, _ -> chosen },
    ): List<T> {
        if (unifi.isEmpty() || tablet.isEmpty()) return unifi + tablet
        val w = clampWindow(windowSec) * 1000L
        fun near(a: T, b: T): Boolean = abs(atOf(a) - atOf(b)) <= w
        val keepU = BooleanArray(unifi.size) { true }
        val keepT = BooleanArray(tablet.size) { true }
        when (pick) {
            CrossPick.UNIFI -> for (j in tablet.indices) if (unifi.any { near(it, tablet[j]) }) keepT[j] = false
            CrossPick.TABLET -> for (i in unifi.indices) if (tablet.any { near(unifi[i], it) }) keepU[i] = false
            CrossPick.FIRST -> {
                val order = ArrayList<Pair<Boolean, Int>>(unifi.size + tablet.size)
                unifi.indices.forEach { order += true to it }
                tablet.indices.forEach { order += false to it }
                // Stable: at the same time UniFi's comes first.
                order.sortBy { (isU, i) -> atOf(if (isU) unifi[i] else tablet[i]) }
                val keptU = ArrayList<Long>()
                val keptT = ArrayList<Long>()
                for ((isU, i) in order) {
                    val t = atOf(if (isU) unifi[i] else tablet[i])
                    val clash = (if (isU) keptT else keptU).any { t - it <= w }
                    if (clash) {
                        if (isU) keepU[i] = false else keepT[i] = false
                    } else {
                        (if (isU) keptU else keptT).add(t)
                    }
                }
            }
        }

        /** [item] as it is, or with the picture of the nearest hidden detection of the other kind within the window when it has none of its own. */
        fun fill(item: T, others: List<T>, keep: BooleanArray): T {
            if (ready(item)) return item
            var best = -1
            var bestGap = Long.MAX_VALUE
            for (k in others.indices) {
                if (keep[k] || !ready(others[k])) continue
                val gap = abs(atOf(item) - atOf(others[k]))
                if (gap <= w && gap < bestGap) {
                    best = k
                    bestGap = gap
                }
            }
            return if (best < 0) item else lend(item, others[best])
        }

        val out = ArrayList<T>(unifi.size + tablet.size)
        for (i in unifi.indices) if (keepU[i]) out += fill(unifi[i], tablet, keepT)
        for (j in tablet.indices) if (keepT[j]) out += fill(tablet[j], unifi, keepU)
        return out
    }
}

/**
 * The saved choices for [DetectionCrossMerge], in the small settings cache like [DetectionGroupPrefs], so the settings document is untouched. On by
 * default: it only does anything when a tile has both UniFi's and this tablet's detections. Reading never throws; anything missing or unreadable is
 * the default (on, 10 s, UniFi's stays).
 */
object DetectionCrossPrefs {
    private const val ON_KEY = "det_cross_on"
    private const val SEC_KEY = "det_cross_sec"
    private const val PICK_KEY = "det_cross_pick"

    private val _on = MutableStateFlow(true)
    private val _windowSec = MutableStateFlow(DetectionCrossMerge.DEFAULT_WINDOW_SEC)
    private val _pick = MutableStateFlow(CrossPick.UNIFI)
    val on: StateFlow<Boolean> = _on
    val windowSec: StateFlow<Int> = _windowSec
    val pick: StateFlow<CrossPick> = _pick
    @Volatile private var loaded = false

    /** Reads the saved choices once. Safe to call from every screen. */
    fun load() {
        if (loaded || !Prefs.ready) return
        loaded = true
        try {
            _on.value = Prefs.getCache(ON_KEY) != "0"
            _windowSec.value = DetectionCrossMerge.clampWindow(Prefs.getCache(SEC_KEY)?.toIntOrNull() ?: DetectionCrossMerge.DEFAULT_WINDOW_SEC)
            _pick.value = CrossPick.of(Prefs.getCache(PICK_KEY))
        } catch (_: Exception) {
        }
    }

    fun setOn(value: Boolean) {
        load()
        _on.value = value
        try {
            Prefs.putCache(ON_KEY, if (value) "1" else "0")
        } catch (_: Exception) {
        }
    }

    fun setWindow(value: Int) {
        load()
        val v = DetectionCrossMerge.clampWindow(value)
        _windowSec.value = v
        try {
            Prefs.putCache(SEC_KEY, v.toString())
        } catch (_: Exception) {
        }
    }

    fun setPick(value: CrossPick) {
        load()
        _pick.value = value
        try {
            Prefs.putCache(PICK_KEY, value.key)
        } catch (_: Exception) {
        }
    }
}
