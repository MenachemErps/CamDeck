package app.camdeck.protect

import kotlin.math.abs

/** What to do with one event message from Protect. */
enum class Verdict { SHOW, SKIP_PEOPLE_ONLY, SKIP_OTHER }

/**
 * Which of the console's event messages become detections, and what time a detection gets. Pure (no Android), so it is unit tested.
 *
 * Protect's documentation says an event has a "type" (a string) and, for smart detections, a list of kinds (person, vehicle, ...). It does
 * not list the type names, and they have differed between Protect's interfaces, so nothing here depends on one exact spelling:
 *  - a person is always shown;
 *  - with "People only" on, nothing else is ([Verdict.SKIP_PEOPLE_ONLY]);
 *  - with it off, anything with a kind (vehicle, animal, package ...) is shown, and so is any type that has "motion" or "smartdetect" in it,
 *    or that is a doorbell ring ([isRing]), in any capitals ("motion", "cameraMotion", "smartDetectZone", "doorbellRing" ...);
 *  - a sensor's or a light's own motion ("sensorMotion", "lightMotion") is not a camera detection, and neither are the console's
 *    housekeeping events (a device disconnecting, a firmware update, a battery, a door opening ...);
 *  - a type this code has never heard of is shown when it comes from a camera the console listed (better to show something odd than to
 *    lose it silently) and skipped otherwise.
 */
object EventJudge {
    /** The console's clock and the tablet's can differ. An event further than this from "now" (either way) gets the tablet's time. */
    const val SKEW_MS = 10 * 60_000L

    private val NOT_DETECTIONS = listOf(
        "connect", "offline", "online", "firmware", "update", "battery", "tamper", "leak", "storage", "disk", "reboot", "restart", "adopt",
        "access", "lock", "opened", "closed", "alarm",
    )

    /** Where a type name breaks into words: between a lower-case letter or digit and a capital (cameraRing), and at anything that isn't a letter or digit. */
    private val WORD_BREAK = Regex("(?<=[a-z0-9])(?=[A-Z])|[^A-Za-z0-9]+")

    /**
     * A doorbell ring: "ring", "cameraRing", "doorbellRing", "camera_ring", "doorbell". The word *ring* has to be a word of its own in the
     * name. Before, any name that ended in the letters "ring" counted, so "cameraTampering" or "monitoring" were taken for a doorbell.
     * Pass the type as the console wrote it (the capitals are what show where the words begin).
     */
    fun isRing(type: String): Boolean {
        val raw = type.trim()
        if (raw.lowercase().contains("doorbell")) return true
        return raw.split(WORD_BREAK).any { it.equals("ring", ignoreCase = true) }
    }

    /** [cameras] are the Protect camera ids the console listed (empty when that list isn't known). */
    fun judge(e: ParsedEvent, peopleOnly: Boolean, cameras: Set<String> = emptySet()): Verdict {
        if (ProtectParse.isPerson(e)) return Verdict.SHOW
        if (peopleOnly) return Verdict.SKIP_PEOPLE_ONLY
        if (e.kinds.isNotEmpty()) return Verdict.SHOW
        val t = e.type.trim().lowercase()
        if (t.startsWith("sensor") || t.startsWith("light")) return Verdict.SKIP_OTHER
        if (t.contains("motion") || t.contains("smartdetect") || isRing(e.type)) return Verdict.SHOW
        if (NOT_DETECTIONS.any { t.contains(it) }) return Verdict.SKIP_OTHER
        return if (cameras.isNotEmpty() && e.cameraId in cameras) Verdict.SHOW else Verdict.SKIP_OTHER
    }

    /**
     * The time a detection gets: the event's own start, or [nowMs] when it has none or is more than [SKEW_MS] from now. Events arrive live,
     * so one that is hours away from now means the console's clock (or a different unit) is off. Before, such an event was dropped the
     * moment it arrived (older than "keep for") or sorted into the future.
     */
    fun arrivalTime(start: Long, nowMs: Long): Long = if (start <= 0L || abs(nowMs - start) > SKEW_MS) nowMs else start

    /** How many minutes the console's clock is behind the tablet's (negative: ahead), or null when it is close enough. */
    fun skewMinutes(start: Long, nowMs: Long): Long? =
        if (start > 0L && abs(nowMs - start) > SKEW_MS) (nowMs - start) / 60_000L else null
}
