package app.camdeck.info

import java.time.LocalDate
import java.time.LocalDateTime

/**
 * How wide the Hebrew-date photo search is (Settings \u2192 Photos \u2192 Pictures from).
 *  - [DAY]: only the Hebrew date itself in each earlier year (how it always worked);
 *  - [FALLBACK]: the day, and when fewer than the chosen number of pictures would be shown, the week around it instead;
 *  - [WEEK]: always the week around the date.
 */
enum class HebSpan(val key: String) {
    DAY("day"),
    FALLBACK("fallback"),
    WEEK("week");

    companion object {
        /** The span saved under [key]; anything unknown (or nothing saved yet) is [FALLBACK]. */
        fun of(key: String?): HebSpan = HebSpan.entries.firstOrNull { it.key == key } ?: FALLBACK
    }
}

/**
 * The pure rules for the week around a Hebrew date: which days it holds, which day a picture belongs to, when the week is
 * needed and which pictures are chosen from it. No Android and no network, so it is unit tested.
 *
 * The "week" is the date itself and the [HALF] days on either side of it, in each earlier year: seven days in all. One question to
 * Immich per earlier year covers all seven (the Hebrew days follow each other, evening to evening, so their windows join up), and
 * the pictures are sorted into their days here, so each one can be shown with its own Hebrew date.
 */
object HebrewWeek {
    /** Days on each side of the date. */
    const val HALF = 3

    /** The week is used when the day gives fewer pictures than this (changeable, 1 to 30). */
    const val DEFAULT_MIN = 8
    val MIN_RANGE: IntRange = 1..30

    /** Most pictures asked for in one answer: for one day, and for the whole week. Bounds what the tablet has to read at a time. */
    const val DAY_SIZE = 100
    const val WEEK_SIZE = 200

    /** The seven civil days of the week around [day], oldest first. The middle one (index [HALF]) is [day]. */
    fun days(day: LocalDate): List<LocalDate> = (-HALF..HALF).map { day.plusDays(it.toLong()) }

    /**
     * The wall-clock time in an Immich date text ("2019-11-05T20:15:00.000Z", with or without an offset). The ending is ignored on
     * purpose: Immich's local time is the time on the camera's clock. Null when the text isn't one.
     */
    fun parseTaken(text: String): LocalDateTime? {
        if (text.length < 19) return null
        return try {
            LocalDateTime.parse(text.substring(0, 19))
        } catch (_: Exception) {
            null
        }
    }

    /**
     * The index of the window that holds [t]. The windows follow each other, oldest first, each from its start up to (not including)
     * its end. A time just outside all of them (a camera clock a little off) goes to the nearest end instead of being lost.
     */
    fun bucket(t: LocalDateTime, windows: List<Pair<LocalDateTime, LocalDateTime>>): Int {
        if (windows.isEmpty()) return 0
        for (i in windows.indices) {
            if (!t.isBefore(windows[i].first) && t.isBefore(windows[i].second)) return i
        }
        return if (t.isBefore(windows.first().first)) 0 else windows.lastIndex
    }

    /** Whether the week should be asked for, given how many pictures the day itself gave. */
    fun needsWeek(span: HebSpan, dayCount: Int, min: Int): Boolean = when (span) {
        HebSpan.DAY -> false
        HebSpan.WEEK -> true
        HebSpan.FALLBACK -> dayCount < min.coerceIn(MIN_RANGE.first, MIN_RANGE.last)
    }

    /** [n] of [list], spread evenly across it (all of it when it is short). */
    fun <T> spread(list: List<T>, n: Int): List<T> =
        if (n <= 0) emptyList() else if (list.size <= n) list else List(n) { i -> list[i * list.size / n] }

    /**
     * The pictures for one earlier year, as (day index, picture), at most [perYear], oldest day first. [byDay] holds the pictures of
     * each of the seven days, oldest first within a day. With [centerFirst] the date's own day (index [center]) is taken first and the
     * rest of the room is filled from the other days; without it they are spread evenly over the whole week.
     */
    fun <T> pick(byDay: List<List<T>>, center: Int, perYear: Int, centerFirst: Boolean): List<Pair<Int, T>> {
        if (perYear <= 0) return emptyList()
        val all = byDay.flatMapIndexed { i, l -> l.map { i to it } }
        if (all.size <= perYear) return all
        if (!centerFirst) return spread(all, perYear)
        val own = spread(byDay.getOrNull(center).orEmpty().map { center to it }, perYear)
        val room = perYear - own.size
        if (room <= 0) return own
        val others = all.filter { it.first != center }
        return (own + spread(others, room)).sortedBy { it.first }
    }
}
