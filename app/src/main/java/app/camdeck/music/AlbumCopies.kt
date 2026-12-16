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

    /**
     * The first song of each album named [album] whose artist matches [artist] (blank matches any). Copies by exactly that artist come
     * first; failing those, copies that share a whole credited name with it ("A" and "A, B" or "A & B").
     *
     * Before, any artist name that contained the other matched, so "Ari" matched "Mari" and "Ari Goldwag", and an album with a common
     * title ("Volume 1") could get another artist's cover.
     */
    fun named(album: String, artist: String): List<MusicPlayer.Track> {
        val list = byName[key(album)].orEmpty()
        val a = key(artist)
        if (a.isEmpty()) return list
        val exact = list.filter { t -> artistOf(t).let { it.isEmpty() || it == a } }
        if (exact.any { artistOf(it).isNotEmpty() }) return exact
        val mine = credits(a)
        return list.filter { t -> artistOf(t).let { it.isEmpty() || it == a || credits(it).any { c -> c in mine } } }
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
    private val JOINERS = Regex("\\s*(?:,|&|\\+|/|;)\\s*|\\s+(?:feat\\.?|ft\\.?|featuring|and|with|x)\\s+")

    private fun key(s: String): String = s.trim().lowercase().replace(SPACES, " ")

    private fun artistOf(t: MusicPlayer.Track): String = key(t.albumArtist.ifBlank { t.artist })

    /** The separate names in a credit ("a, b & c feat. d" is a, b, c, d), already passed through [key]. */
    internal fun credits(k: String): Set<String> = k.split(JOINERS).map { it.trim() }.filter { it.isNotEmpty() }.toSet()
}
