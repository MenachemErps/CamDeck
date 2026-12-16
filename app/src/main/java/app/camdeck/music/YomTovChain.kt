package app.camdeck.music

import java.time.Duration
import java.time.LocalDateTime

/**
 * Turns Hebcal's candle-lighting and havdalah times into locked spans. No Android in here, so every rule can be tested.
 *
 * A span runs from a candle lighting to the next havdalah. Second-night candle lightings inside a span start no span of their own.
 *
 * Before, a candle lighting with no havdalah in the data (the month wasn't downloaded) got an estimated end one day later, and the
 * next candle lighting (the second night of a two-day Yom Tov, or the Shabbos right after it) started a new span. The daytime between
 * the two stayed unlocked. Now, when a span has no known end, the candle lightings that come before its estimated end, or within a
 * few hours after it (a second-night lighting is after nightfall, which the estimate may put a little early), belong to the same run,
 * so a two-day Yom Tov, or Yom Tov next to Shabbos, is locked from the first candle lighting to the end of the last day.
 *
 * That window used to be 30 hours, which also joined a Yom Tov starting on Sunday night to the Shabbos before it and kept all of
 * Sunday daytime locked. A real next night never starts a whole day after the estimated end, so the window is now [JOIN_AFTER_HOURS].
 */
object YomTovChain {
    data class Span(val start: LocalDateTime, val end: LocalDateTime, val estimated: Boolean)

    private const val MAX_RUN_HOURS = 100L
    const val JOIN_AFTER_HOURS = 3L

    /** [estimateEnd] gives the end of a day that starts at a candle lighting when no havdalah is known for it. */
    fun build(candles: List<LocalDateTime>, ends: List<LocalDateTime>, estimateEnd: (LocalDateTime) -> LocalDateTime): List<Span> {
        val cs = candles.distinct().sorted()
        val es = ends.distinct().sorted()
        fun havdalahAfter(c: LocalDateTime): LocalDateTime? =
            es.firstOrNull { it.isAfter(c) && Duration.between(c, it).toHours() < MAX_RUN_HOURS }

        val out = ArrayList<Span>()
        var lastEnd: LocalDateTime? = null
        var i = 0
        while (i < cs.size) {
            val c = cs[i]
            val le = lastEnd
            if (le != null && c.isBefore(le)) {
                i++
                continue
            }
            val first = havdalahAfter(c)
            var finish: LocalDateTime
            var estimated: Boolean
            var j = i + 1
            if (first != null) {
                finish = first
                estimated = false
            } else {
                finish = estimateEnd(c)
                estimated = true
                while (j < cs.size && cs[j].isBefore(finish.plusHours(JOIN_AFTER_HOURS))) {
                    val known = havdalahAfter(cs[j])
                    val e2 = known ?: estimateEnd(cs[j])
                    if (e2.isAfter(finish)) finish = e2
                    j++
                    if (known != null) {
                        estimated = false
                        break
                    }
                }
            }
            out += Span(c, finish, estimated)
            lastEnd = finish
            i = j
        }
        return out
    }
}
