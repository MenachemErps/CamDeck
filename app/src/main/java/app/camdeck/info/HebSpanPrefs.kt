package app.camdeck.info

import app.camdeck.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The two settings for how wide the Hebrew-date photo search is: [HebSpan] and the "fewer than" number. Kept in the small cache
 * store like the Kids button's switch and Picture labels, so the settings schema is untouched. Reading never throws; anything
 * missing or unreadable is the default (fall back to the week when the day gives fewer than [HebrewWeek.DEFAULT_MIN]).
 */
object HebSpanPrefs {
    private const val SPAN_KEY = "heb_span"
    private const val MIN_KEY = "heb_span_min"

    private val _span = MutableStateFlow(HebSpan.FALLBACK)
    private val _min = MutableStateFlow(HebrewWeek.DEFAULT_MIN)
    val span: StateFlow<HebSpan> = _span
    val min: StateFlow<Int> = _min
    @Volatile private var loaded = false

    /** Reads the saved values once. Safe to call from every screen and from the photo code. */
    fun load() {
        if (loaded || !Prefs.ready) return
        loaded = true
        try {
            _span.value = HebSpan.of(Prefs.getCache(SPAN_KEY))
            val saved = Prefs.getCache(MIN_KEY)?.toIntOrNull() ?: HebrewWeek.DEFAULT_MIN
            _min.value = saved.coerceIn(HebrewWeek.MIN_RANGE.first, HebrewWeek.MIN_RANGE.last)
        } catch (_: Exception) {
        }
    }

    fun setSpan(value: HebSpan) {
        load()
        _span.value = value
        try {
            Prefs.putCache(SPAN_KEY, value.key)
        } catch (_: Exception) {
        }
    }

    fun setMin(value: Int) {
        load()
        val v = value.coerceIn(HebrewWeek.MIN_RANGE.first, HebrewWeek.MIN_RANGE.last)
        _min.value = v
        try {
            Prefs.putCache(MIN_KEY, v.toString())
        } catch (_: Exception) {
        }
    }

    /**
     * Part of the photo list's signature, so changing these rebuilds the list. The number only counts while it is used (fall back),
     * so moving it under the other choices doesn't rebuild anything.
     */
    fun tag(): String {
        load()
        val s = _span.value
        return "|span:" + s.key + if (s == HebSpan.FALLBACK) ":" + _min.value else ""
    }
}
