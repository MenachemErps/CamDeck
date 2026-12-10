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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** How the last sync of the approved artists' songs went. [at] is when it finished (0 = never). */
data class ZemerSync(val syncing: Boolean = false, val at: Long = 0L, val songs: Int = 0, val problem: String = "")

/**
 * The songs of the artists you approved, as ordinary tracks of CamDeck's music library: they appear under Folders ("Zemer" -> artist ->
 * album), Artists, Songs and Albums next to the music on the tablet and the network shares, with no PIN.
 *
 * Zemer's browse folders only list what is in the Zemer app's own Library (and only artists on its approved list), which is often
 * nothing, so the songs come from three places for each approved artist, whichever answer:
 *  1. Zemer's albums that have an approved artist: real albums, songs in the album's own order;
 *  2. the artist's folder in Zemer (when the artist was approved from that list and so has a Zemer id);
 *  3. Zemer's search for the artist's name (what the PIN tab's Search shows). Only the first page of results comes back.
 * A song is listed only when every artist credited on it is approved.
 *
 * Organising by artist and album:
 *  - Every song is filed under ONE artist, its owner: the first credited artist that is approved. A song by "A, B" is A's when A is
 *    approved. So the Artists view has one row per approved artist and not one per credit line; the guest on a song is not shown.
 *  - Songs from albums of Zemer's own library (1) are real albums. Songs from (2) and (3) carry no album in Zemer's lists, but the
 *    queue Zemer builds to play them does, so the album titles are learned from that queue ([ZemerAlbums]): while a song plays, and,
 *    after each sync, by having Zemer build the queue of each artist's songs without playing it, which is only done while Zemer is
 *    idle. A song whose album isn't known yet is in the artist's "Other songs" and moves to its album as soon as it is learned.
 *  - A container (an artist's folder or a search) is read that way at most once every [PROBE_AGAIN_MS]: when some of its songs still
 *    have no album after being read, Zemer has none to give, and reading again every sync only disturbs Zemer's queue for nothing.
 *  - An album with songs of both kinds (some in Zemer's library, some only found by search) is one album: the learned songs take the
 *    album id of the library album of the same folder ([ZemerAlbumIds.unify]), so the Albums view lists it once.
 *
 * This runs on a background thread. Everything that touches the Zemer connection goes through the suspend functions of [ZemerRemote],
 * which switch to the main thread themselves (a Media3 controller throws IllegalStateException when it is used on any other thread).
 *
 * The list is kept on the tablet, so the artists still show when Zemer isn't running (tapping one connects to Zemer first). It is synced
 * when CamDeck connects to Zemer, when the approved list changes, every 15 minutes while connected, and on [refreshNow]. Un-approving an
 * artist, or switching Zemer off, removes its songs at once.
 */
object ZemerLibrary {
    private const val KEY = "zemer_lib3"
    private const val PROBED_KEY = "zemer_probed"
    private const val ROOT = "Zemer"
    private const val EVERY_MS = 15 * 60_000L
    private const val MAX_PROBES = 6
    private const val PROBE_AGAIN_MS = 12 * 60 * 60_000L

    private val _tracks = MutableStateFlow<List<MusicPlayer.Track>>(emptyList())
    val tracks: StateFlow<List<MusicPlayer.Track>> = _tracks
    private val _status = MutableStateFlow("")

    /** Empty, or what went wrong the last time the list was synced. */
    val status: StateFlow<String> = _status
    private val _sync = MutableStateFlow(ZemerSync())
    val sync: StateFlow<ZemerSync> = _sync
    private val kick = MutableStateFlow(0)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var started = false

    /** Container -> when its albums were last read. Only the sync (one coroutine at a time) uses it. */
    private val probedAt = HashMap<String, Long>()
    private var probedLoaded = false

    private fun artistFolder(name: String): String = ROOT + "/" + ZemerNames.folderPart(name, "Artist")

    private fun songKey(songId: String): Long = ZemerIds.hash("song:" + songId)

    /** Syncs again now (the Sync button). */
    fun refreshNow() {
        kick.value = kick.value + 1
    }

    /** Safe to call often; only the first call does anything. */
    fun start() {
        if (started) return
        started = true
        scope.launch {
            while (!Prefs.ready) delay(200)
            ZemerPrefs.load()
            ZemerAlbums.load()
            try {
                loadSaved()
            } catch (e: Exception) {
                EventLog.log("Zemer", "The saved list of Zemer songs couldn't be read")
            }
            combine(
                ZemerRemote.state.map { it.link },
                ZemerPrefs.config.map { it.enabled to it.approved },
                kick,
            ) { link, cfg, k -> Triple(link, cfg, k) }
                .distinctUntilChanged()
                .collectLatest { (link, cfg, _) ->
                    val (enabled, approved) = cfg
                    if (!enabled) {
                        _tracks.value = emptyList()
                        _sync.value = ZemerSync()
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
                            val why = e.javaClass.simpleName + (e.message?.takeIf { it.isNotBlank() }?.let { ": " + it.take(120) } ?: "")
                            EventLog.log("Zemer", "Couldn't sync the Zemer songs: " + why)
                            _sync.update { it.copy(syncing = false, problem = "The sync failed (" + why + ").") }
                        }
                    } else {
                        _sync.update {
                            it.copy(syncing = false, problem = if (approved.isEmpty()) "" else "Not connected to Zemer, so the songs shown are from the last sync.")
                        }
                    }
                }
        }
        // Albums learned while a song plays (or by a probe) move songs out of "Other songs" at once.
        scope.launch {
            ZemerAlbums.version.collectLatest {
                val cur = _tracks.value
                val next = tidy(cur)
                if (next != cur) {
                    _tracks.value = next
                    save(next, _sync.value.at)
                }
            }
        }
        scope.launch {
            while (true) {
                delay(EVERY_MS)
                if (ZemerRemote.state.value.link == ZemerRemote.Link.CONNECTED && ZemerPrefs.current().enabled) refreshNow()
            }
        }
    }

    /** True for a song that sits directly in its artist's folder with no album known: the "Other songs" of that artist. */
    private fun isLoose(t: MusicPlayer.Track): Boolean = t.isZemer && t.album == ZemerNames.OTHER && t.folder.count { it == '/' } == 1

    /** A loose song whose album has been learned since moves into that album. */
    private fun relabel(t: MusicPlayer.Track): MusicPlayer.Track {
        if (!isLoose(t)) return t
        val album = ZemerAlbums.albumOf(ZemerPlan.songId(t.zemer)) ?: return t
        val owner = t.folder.substringAfter('/')
        return t.copy(
            album = album, folder = t.folder + "/" + ZemerNames.folderPart(album, "Album"),
            albumId = ZemerIds.hash(ZemerNames.albumKey(owner, album)),
        )
    }

    /** Files learned songs into their albums, and gives an album of Zemer's library and its learned songs one album id. */
    private fun tidy(list: List<MusicPlayer.Track>): List<MusicPlayer.Track> =
        ZemerAlbumIds.unify(list.map(::relabel), { it.folder }, { it.albumId }, { it.trackNo > 0 }, { t, id -> t.copy(albumId = id) })

    private fun loadProbed() {
        if (probedLoaded || !Prefs.ready) return
        probedLoaded = true
        try {
            val o = JSONObject(Prefs.getCache(PROBED_KEY) ?: return)
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val at = o.optLong(k)
                if (k.isNotBlank() && at > 0L) probedAt[k] = at
            }
        } catch (_: Exception) {
        }
    }

    private fun saveProbed() {
        try {
            if (!Prefs.ready) return
            val o = JSONObject()
            for ((k, v) in probedAt) o.put(k, v)
            Prefs.putCache(PROBED_KEY, o.toString())
        } catch (_: Exception) {
        }
    }

    private suspend fun refresh(approved: List<ZemerArtist>) {
        if (approved.isEmpty()) {
            _tracks.value = emptyList()
            _status.value = ""
            _sync.value = ZemerSync(false, System.currentTimeMillis(), 0, "")
            save(emptyList(), System.currentTimeMillis())
            return
        }
        _sync.update { it.copy(syncing = true, problem = "") }
        val display = HashMap<String, String>()
        for (a in approved) {
            val key = ZemerRules.normalize(a.name)
            if (key.isNotEmpty()) display[key] = a.name
        }
        val names = display.keys.toSet()
        val out = ArrayList<MusicPlayer.Track>()
        val seen = HashSet<String>()
        var failed = 0

        /** The artist a song is filed under, in the spelling it was approved with. */
        fun ownerOf(credit: String): String {
            val key = ZemerNames.ownerKey(credit, names)
            return display[key] ?: ZemerNames.credits(credit).firstOrNull().orEmpty().ifBlank { "Artist" }
        }

        // Songs that are on no album of Zemer's library: an artist's folder, or the search results for the artist's name.
        fun addLoose(items: List<ZemerItem>) {
            for (s in items) {
                if (!s.playable || s.id.isBlank()) continue
                if (!ZemerRules.isApproved(s.subtitle, names)) continue
                val sid = ZemerPlan.songId(s.id)
                if (!seen.add(sid)) continue
                val owner = ownerOf(s.subtitle)
                val album = ZemerAlbums.albumOf(sid) ?: s.album.takeIf { it.isNotBlank() }?.let(ZemerNames::cleanAlbum)
                out += if (album != null) {
                    MusicPlayer.Track(
                        id = songKey(sid), title = s.title.ifBlank { "Untitled" }, artist = owner, album = album,
                        albumId = ZemerIds.hash(ZemerNames.albumKey(ZemerNames.folderPart(owner, "Artist"), album)), durationMs = 0L,
                        folder = artistFolder(owner) + "/" + ZemerNames.folderPart(album, "Album"), zemer = s.id, artUrl = s.iconUri,
                    )
                } else {
                    MusicPlayer.Track(
                        id = songKey(sid), title = s.title.ifBlank { "Untitled" }, artist = owner, album = ZemerNames.OTHER,
                        albumId = ZemerIds.hash(ZemerNames.otherKey(owner)), durationMs = 0L,
                        folder = artistFolder(owner), zemer = s.id, artUrl = s.iconUri,
                    )
                }
            }
        }

        // 1. Albums: every album of Zemer's library with an approved artist, its approved songs in the album's own order.
        val albums = ZemerRemote.children(ZemerRemote.ALBUMS).getOrNull()
        if (albums == null) failed++
        for (al in albums.orEmpty()) {
            if (!al.browsable || al.id.isBlank()) continue
            val whole = ZemerRules.normalize(al.subtitle)
            val ownerKey = ZemerRules.credits(al.subtitle).firstOrNull { it in names } ?: whole.takeIf { it in names } ?: continue
            val songs = ZemerRemote.children(al.id).getOrNull()
            if (songs == null) {
                failed++
                continue
            }
            val owner = display[ownerKey] ?: ownerKey
            val folder = artistFolder(owner) + "/" + ZemerNames.folderPart(al.title, "Album")
            var n = 0
            for (s in songs) {
                if (!s.playable || s.id.isBlank()) continue
                n++
                if (!ZemerRules.isApproved(s.subtitle, names)) continue
                val sid = ZemerPlan.songId(s.id)
                if (!seen.add(sid)) continue
                out += MusicPlayer.Track(
                    id = songKey(sid), title = s.title.ifBlank { "Untitled" }, artist = owner, album = al.title.ifBlank { "Album" },
                    albumId = ZemerIds.hash("album:" + al.id), durationMs = 0L, folder = folder, zemer = s.id,
                    artUrl = s.iconUri.ifBlank { al.iconUri }, trackNo = n,
                )
            }
        }

        // 2 and 3. Each approved artist: its folder in Zemer (when it has a Zemer id), then Zemer's search for its name.
        for (a in approved) {
            if (!a.byName) {
                val items = ZemerRemote.children(ZemerRemote.ARTISTS + "/" + a.id).getOrNull()
                if (items == null) failed++ else addLoose(items)
            }
            val query = a.name.replace('/', ' ').trim()
            if (query.isNotEmpty()) {
                val found = ZemerRemote.search(query).getOrNull()
                if (found == null) failed++ else addLoose(found)
            }
        }

        // 4. Albums of the songs that have none yet: have Zemer build each artist's queue (not playing it) and read the albums from it.
        // A container that was read recently is skipped: what it didn't give then it won't give now.
        loadProbed()
        var probed = 0
        val unknown = out.filter { isLoose(it) }.groupBy { ZemerPlan.container(it.zemer) }
        for ((container, group) in unknown) {
            if (probed >= MAX_PROBES) break
            if (!ZemerProbePlan.due(probedAt[container], System.currentTimeMillis(), PROBE_AGAIN_MS)) continue
            if (!ZemerRemote.canProbe()) break
            probed++
            if (ZemerRemote.learnFrom(group.first().zemer)) probedAt[container] = System.currentTimeMillis()
        }
        if (probed > 0) saveProbed()
        var list = tidy(out).distinctBy { it.id }
        val unsorted = list.count { isLoose(it) }

        if (failed > 0) {
            // Zemer didn't answer for some of it: keep what was listed before for those artists.
            val have = list.map { it.id }.toHashSet()
            val prefixes = approved.map { artistFolder(it.name) }
            list = list + _tracks.value.filter { t -> t.id !in have && prefixes.any { t.folder == it || t.folder.startsWith("$it/") } }
        }
        val notes = ArrayList<String>()
        if (failed > 0) notes += "Zemer didn't answer for $failed part(s); songs from those are from the last sync."
        if (unsorted > 0) {
            notes += "$unsorted song(s) have no album yet. Zemer only gives an album when it builds the queue to play a song, so they are filed " +
                "when you play them, or at a later Sync while Zemer is idle."
        }
        val problem = notes.joinToString(" ")
        val now = System.currentTimeMillis()
        _tracks.value = list
        _status.value = problem
        _sync.value = ZemerSync(false, now, list.size, problem)
        save(list, now)
        EventLog.log("Zemer", "Synced: " + list.size + " songs by " + approved.size + " approved artist(s), " + unsorted + " without an album" + if (failed > 0) ", $failed part(s) failed" else "")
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
        val o = JSONObject(raw)
        val a = o.optJSONArray("t") ?: return
        val list = tidy((0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let(::trackOf) })
        if (_tracks.value.isEmpty()) _tracks.value = list
        if (_sync.value.at == 0L) _sync.value = ZemerSync(false, o.optLong("at"), list.size, "")
    }

    private fun save(list: List<MusicPlayer.Track>, at: Long) {
        try {
            if (!Prefs.ready) return
            val a = JSONArray()
            list.forEach { a.put(jsonOf(it)) }
            Prefs.putCache(KEY, JSONObject().put("t", a).put("at", at).toString())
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
