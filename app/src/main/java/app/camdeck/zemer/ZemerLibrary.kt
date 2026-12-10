package app.camdeck.zemer

import app.camdeck.data.Prefs
import app.camdeck.music.MusicPlayer
import app.camdeck.util.EventLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * The songs of the artists you approved, as ordinary tracks of CamDeck's music library: they appear under Folders ("Zemer"),
 * Artists, Songs and Albums next to the music on the tablet and the network shares, with no PIN.
 *
 * The list comes from the Zemer app (its own library, artist by artist) whenever CamDeck is connected to it, and is kept on the
 * tablet, so the artists still show when Zemer isn't running (playing one then says Zemer isn't connected). A song is listed only
 * when every artist on it is approved. Un-approving an artist, or switching Zemer off, removes its songs from the library at once.
 *
 * Only songs that are already in the Zemer app's own library appear. CamDeck can't list everything YouTube Music has for an artist.
 */
object ZemerLibrary {
    private const val KEY = "zemer_lib"
    private const val ROOT = "Zemer"

    private val _tracks = MutableStateFlow<List<MusicPlayer.Track>>(emptyList())
    val tracks: StateFlow<List<MusicPlayer.Track>> = _tracks
    private val _status = MutableStateFlow("")

    /** Empty, or what went wrong the last time the list was refreshed. */
    val status: StateFlow<String> = _status

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var started = false

    fun folderOf(a: ZemerArtist): String = ROOT + "/" + a.name.replace('/', '-').trim().ifBlank { "Artist" }

    /** Safe to call often; only the first call does anything. */
    fun start() {
        if (started) return
        started = true
        scope.launch {
            try {
                loadSaved()
            } catch (e: Exception) {
                EventLog.log("Zemer", "The saved list of Zemer songs couldn't be read")
            }
            combine(ZemerRemote.state.map { it.link }, ZemerPrefs.config.map { it.enabled to it.approved }) { link, cfg -> link to cfg }
                .distinctUntilChanged()
                .collect { (link, cfg) ->
                    val (enabled, approved) = cfg
                    if (!enabled) {
                        _tracks.value = emptyList()
                        return@collect
                    }
                    val folders = approved.map { folderOf(it) }.toSet()
                    val kept = _tracks.value.filter { it.folder in folders }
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
        val names = approved.map { ZemerRules.normalize(it.name) }.filter { it.isNotEmpty() }.toSet()
        val out = ArrayList<MusicPlayer.Track>()
        var failed = 0
        for (a in approved) {
            val folder = folderOf(a)
            val items = ZemerRemote.children(ZemerRemote.ARTISTS + "/" + a.id).getOrNull()
            if (items == null) {
                // Zemer didn't answer for this artist: keep what was listed before.
                failed++
                out += _tracks.value.filter { it.folder == folder }
                continue
            }
            for (item in items) {
                if (!item.playable || item.id.isBlank()) continue
                if (!ZemerRules.isApproved(item.subtitle, names)) continue
                out += MusicPlayer.Track(
                    id = ZemerIds.hash(item.id), title = item.title.ifBlank { "Untitled" }, artist = item.subtitle, album = "",
                    albumId = ZemerIds.hash("artist:" + folder), durationMs = 0L, folder = folder, zemer = item.id, artUrl = item.iconUri,
                )
            }
        }
        val list = out.distinctBy { it.id }
        _tracks.value = list
        _status.value = if (failed > 0) "Zemer didn't list $failed approved artist(s). The songs shown are from the last time." else ""
        save(list)
        EventLog.log("Zemer", "Library: " + list.size + " songs by " + approved.size + " approved artist(s)")
    }

    // ------------------------------------------------------------ saved copy

    private fun jsonOf(t: MusicPlayer.Track): JSONObject =
        JSONObject().put("z", t.zemer).put("t", t.title).put("a", t.artist).put("f", t.folder).put("u", t.artUrl)

    private fun trackOf(j: JSONObject): MusicPlayer.Track? {
        val z = j.optString("z")
        if (z.isBlank()) return null
        val folder = j.optString("f")
        return MusicPlayer.Track(
            id = ZemerIds.hash(z), title = j.optString("t").ifBlank { "Untitled" }, artist = j.optString("a"), album = "",
            albumId = ZemerIds.hash("artist:" + folder), durationMs = 0L, folder = folder, zemer = z, artUrl = j.optString("u"),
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

    /** The library track that is the same song as what Zemer reports as playing, if it is one of the approved artists' songs. */
    fun match(title: String, artist: String): MusicPlayer.Track? {
        val t = ZemerRules.normalize(title)
        val a = ZemerRules.normalize(artist)
        if (t.isEmpty()) return null
        return _tracks.value.firstOrNull { ZemerRules.normalize(it.title) == t && ZemerRules.normalize(it.artist) == a }
    }
}
