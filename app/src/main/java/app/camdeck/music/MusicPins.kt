package app.camdeck.music

import app.camdeck.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray

/**
 * Albums pinned to the top of the music Home page, like pinning in Spotify or Apple Music. Kept in the order they were
 * pinned (the newest first) and saved, so they stay after a restart. Albums are known by their album id.
 */
object MusicPins {
    private const val KEY = "music_pins"
    const val MAX = 50

    private val _pins = MutableStateFlow<List<Long>>(emptyList())
    val pins: StateFlow<List<Long>> = _pins
    @Volatile private var loaded = false

    fun load() {
        if (loaded || !Prefs.ready) return
        synchronized(this) {
            if (loaded) return
            loaded = true
            val raw = Prefs.getCache(KEY) ?: return
            _pins.value = try {
                val a = JSONArray(raw)
                (0 until a.length()).map { a.optLong(it) }.filter { it != 0L }.distinct()
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    fun isPinned(albumId: Long): Boolean = albumId in _pins.value

    /** Pins (to the front) or unpins [albumId]. */
    fun toggle(albumId: Long) {
        load()
        if (albumId == 0L) return
        synchronized(this) {
            val cur = _pins.value
            val next = if (albumId in cur) cur - albumId else (listOf(albumId) + cur).take(MAX)
            _pins.value = next
            try { Prefs.putCache(KEY, JSONArray().apply { next.forEach { put(it) } }.toString()) } catch (_: Exception) {}
        }
    }

    /**
     * The pinned albums that are in [albums], in pin order. Pins of albums that aren't in the library right now are skipped, not
     * deleted (a network share may simply be offline).
     */
    fun <T> pick(pins: List<Long>, albums: List<T>, idOf: (T) -> Long): List<T> {
        if (pins.isEmpty()) return emptyList()
        val byId = albums.associateBy(idOf)
        return pins.mapNotNull { byId[it] }
    }
}
