package app.camdeck.music

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The other copies of each album (on the tablet, a network share, in Zemer), set by the library each time it is read. Used for covers:
 * a song Zemer downloaded to the tablet has no picture inside it, so the album shows the cover of its Zemer or network copy, and the
 * NAS copy gets that cover as its cover.jpg ([ZemerNasCopy]). Holds one song per copy. Read from any thread.
 */
object AlbumCopies {
    @Volatile private var byId: Map<Long, List<MusicPlayer.Track>> = emptyMap()
    @Volatile private var byName: Map<String, List<MusicPlayer.Track>> = emptyMap()
    private val _version = MutableStateFlow(0)

    /** Goes up each time the copies change, so covers drawn before can look again. */
    val version: StateFlow<Int> = _version

    /** The first song of each other copy of the album [albumId]. */
    fun of(albumId: Long): List<MusicPlayer.Track> = byId[albumId].orEmpty()

    /** The first song of each album named [album] whose artist matches [artist] (blank matches any). */
    fun named(album: String, artist: String): List<MusicPlayer.Track> {
        val list = byName[key(album)].orEmpty()
        val a = key(artist)
        if (a.isEmpty()) return list
        return list.filter { t -> key(t.albumArtist.ifBlank { t.artist }).let { it.isEmpty() || it == a || it.contains(a) || a.contains(it) } }
    }

    fun set(copies: Map<Long, List<MusicPlayer.Track>>, albums: List<MusicPlayer.Track>) {
        val names = HashMap<String, MutableList<MusicPlayer.Track>>()
        for (t in albums) {
            val k = key(t.album)
            if (k.isNotEmpty()) names.getOrPut(k) { ArrayList() }.add(t)
        }
        if (copies == byId && names == byName) return
        byId = copies
        byName = names
        _version.value = _version.value + 1
    }

    private val SPACES = Regex("\\s+")

    private fun key(s: String): String = s.trim().lowercase().replace(SPACES, " ")
}
