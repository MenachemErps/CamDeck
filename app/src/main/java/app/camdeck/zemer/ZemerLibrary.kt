package app.camdeck.zemer

import app.camdeck.data.Prefs
import app.camdeck.music.MusicPlayer
import app.camdeck.util.EventLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * The songs of the artists you approved, as ordinary tracks of CamDeck's music library: they appear under Folders ("Zemer" \u2192 artist \u2192
 * album), Artists, Songs and Albums next to the music on the tablet and the network shares, with no PIN.
 *
 * The list comes from the Zemer app (its own library) whenever CamDeck is connected to it, and is kept on the tablet, so the artists
 * still show when Zemer isn't running (playing one then connects to Zemer first). It is built from Zemer's albums: every album that
 * has an approved artist becomes a real album with its songs in their own order, and an approved artist's songs that are on no such
 * album are listed under "Other songs". A song is listed only when every artist on it is approved. Un-approving an artist, or
 * switching Zemer off, removes its songs from the library at once.
 *
 * Only songs that are already in the Zemer app's own library appear. CamDeck can't list everything YouTube Music has for an artist.
 */
object ZemerLibrary {
    private const val KEY = "zemer_lib2"
    private const val ROOT = "Zemer"
    private const val OTHER = "Other songs"

    private val _tracks = MutableStateFlow<List<MusicPlayer.Track>>(emptyList())
    val tracks: StateFlow<List<MusicPlayer.Track>> = _tracks
    private val _status = MutableStateFlow("")

    /** Empty, or what went wrong the last time the list was refreshed. */
    val status: StateFlow<String> = _status

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var started = false

    private fun clean(s: String, fallback: String): String = s.replace('/', '-').trim().ifBlank { fallback }

    private fun artistFolder(name: String): String = ROOT + "/" + clean(name, "Artist")

    private fun songKey(songId: String): Long = ZemerIds.hash("song:" + songId)

    /** Safe to call often; only the first call does anything. */
    fun start() {
        if (started) return
        started = true
        scope.launch {
            while (!Prefs.ready) delay(200)
            ZemerPrefs.load()
            try {
                loadSaved()
            } catch (e: Exception) {
                EventLog.log("Zemer", "The saved list of Zemer songs couldn't be read")
            }
            combine(ZemerRemote.state.map { it.link }, ZemerPrefs.config.map { it.enabled to it.approved }) { link, cfg -> link to cfg }
                .distinctUntilChanged()
                .collectLatest { (link, cfg) ->
                    val (enabled, approved) = cfg
                    if (!enabled) {
                        _tracks.value = emptyList()
                        return@collectLatest
                    }
                    val prefixes = approved.map { artistFolder(it.name) }
                    val kept = _tracks.value.filter { t -> prefixes.any { t.folder == it || t.folder.startsWith("$it/") } }
                    if (kept.size != _tracks.value.size) _tracks.value = kept
                    if (link == ZemerRemote.Link.CONNECTED) {
                        try {
                            refresh(approved)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            EventLog.log("Zemer", "Couldn't refresh the Zemer songs: " + e.javaClass.simpleName)
                        }
                    }
                }
        }
    }

    private suspend fun refresh(approved: List<ZemerArtist>) {
        if (approved.isEmpty()) {
            _tracks.value = emptyList()
            _status.value = ""
            save(emptyList())
            return
        }
        val display = HashMap<String, String>()
        for (a in approved) {
            val key = ZemerRules.normalize(a.name)
            if (key.isNotEmpty()) display[key] = a.name
        }
        val names = display.keys.toSet()
        val out = ArrayList<MusicPlayer.Track>()
        val seen = HashSet<String>()
        var failed = 0

        // 1. Albums: every Zemer album with an approved artist, its approved songs in the album's own order.
        val albums = ZemerRemote.children(ZemerRemote.ALBUMS).getOrNull()
        if (albums == null) failed++
        for (al in albums.orEmpty()) {
            if (!al.browsable || al.id.isBlank()) continue
            val whole = ZemerRules.normalize(al.subtitle)
            val owner = ZemerRules.credits(al.subtitle).firstOrNull { it in names } ?: whole.takeIf { it in names } ?: continue
            val songs = ZemerRemote.children(al.id).getOrNull()
            if (songs == null) {
                failed++
                continue
            }
            val folder = artistFolder(display[owner] ?: owner) + "/" + clean(al.title, "Album")
            var n = 0
            for (s in songs) {
                if (!s.playable || s.id.isBlank()) continue
                n++
                if (!ZemerRules.isApproved(s.subtitle, names)) continue
                val sid = ZemerPlan.songId(s.id)
                if (!seen.add(sid)) continue
                out += MusicPlayer.Track(
                    id = songKey(sid), title = s.title.ifBlank { "Untitled" }, artist = s.subtitle, album = al.title.ifBlank { "Album" },
                    albumId = ZemerIds.hash("album:" + al.id), durationMs = 0L, folder = folder, zemer = s.id,
                    artUrl = s.iconUri.ifBlank { al.iconUri }, trackNo = n,
                )
            }
        }

        // 2. Each approved artist's other songs (the ones on none of the albums above).
        for (a in approved) {
            val items = ZemerRemote.children(ZemerRemote.ARTISTS + "/" + a.id).getOrNull()
            if (items == null) {
                failed++
                continue
            }
            val folder = artistFolder(a.name)
            for (s in items) {
                if (!s.playable || s.id.isBlank()) continue
                if (!ZemerRules.isApproved(s.subtitle, names)) continue
                val sid = ZemerPlan.songId(s.id)
                if (!seen.add(sid)) continue
                out += MusicPlayer.Track(
                    id = songKey(sid), title = s.title.ifBlank { "Untitled" }, artist = s.subtitle, album = OTHER,
                    albumId = ZemerIds.hash("other:" + a.id), durationMs = 0L, folder = folder, zemer = s.id, artUrl = s.iconUri,
                )
            }
        }

        var list = out.distinctBy { it.id }
        if (failed > 0) {
            // Zemer didn't answer for some of it: keep what was listed before for those parts.
            val have = list.map { it.id }.toHashSet()
            list = list + _tracks.value.filter { it.id !in have }
        }
        _tracks.value = list
        _status.value = if (failed > 0) "Zemer didn't answer for $failed part(s) of the approved artists. Those songs are from the last time." else ""
        save(list)
        EventLog.log("Zemer", "Library: " + list.size + " songs by " + approved.size + " approved artist(s)")
    }

    // ------------------------------------------------------------ saved copy

    private fun jsonOf(t: MusicPlayer.Track): JSONObject = JSONObject()
        .put("z", t.zemer).put("t", t.title).put("a", t.artist).put("al", t.album).put("ai", t.albumId)
        .put("n", t.trackNo).put("f", t.folder).put("u", t.artUrl)

    private fun trackOf(j: JSONObject): MusicPlayer.Track? {
        val z = j.optString("z")
        if (z.isBlank()) return null
        return MusicPlayer.Track(
            id = songKey(ZemerPlan.songId(z)), title = j.optString("t").ifBlank { "Untitled" }, artist = j.optString("a"),
            album = j.optString("al"), albumId = j.optLong("ai"), durationMs = 0L, folder = j.optString("f"), zemer = z,
            artUrl = j.optString("u"), trackNo = j.optInt("n"),
        )
    }

    private fun loadSaved() {
        if (!Prefs.ready) return
        val raw = Prefs.getCache(KEY) ?: return
        val a = JSONObject(raw).optJSONArray("t") ?: return
        val list = (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let(::trackOf) }
        if (_tracks.value.isEmpty()) _tracks.value = list
    }

    private fun save(list: List<MusicPlayer.Track>) {
        try {
            if (!Prefs.ready) return
            val a = JSONArray()
            list.forEach { a.put(jsonOf(it)) }
            Prefs.putCache(KEY, JSONObject().put("t", a).toString())
        } catch (e: Exception) {
            EventLog.log("Zemer", "Couldn't save the list of Zemer songs")
        }
    }

    /** The library track for Zemer's song id, if it is one of the approved artists' songs. */
    fun byId(songId: String): MusicPlayer.Track? {
        if (songId.isBlank()) return null
        val id = songKey(songId)
        return _tracks.value.firstOrNull { it.id == id }
    }

    /** The library track that is the same song as what Zemer reports as playing: by id, else by title and artist. */
    fun match(songId: String, title: String, artist: String): MusicPlayer.Track? {
        byId(songId)?.let { return it }
        val t = ZemerRules.normalize(title)
        val a = ZemerRules.normalize(artist)
        if (t.isEmpty()) return null
        return _tracks.value.firstOrNull { ZemerRules.normalize(it.title) == t && ZemerRules.normalize(it.artist) == a }
    }
}
