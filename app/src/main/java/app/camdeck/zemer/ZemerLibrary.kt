package app.camdeck.zemer

import android.os.SystemClock
import app.camdeck.data.Prefs
import app.camdeck.music.MusicPlayer
import app.camdeck.util.DebugArea
import app.camdeck.util.DebugLog
import app.camdeck.util.EventLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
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
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalTime
import java.util.concurrent.atomic.AtomicBoolean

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
 *  - An album is filed under ONE artist: the album artist for Zemer's own albums, else the approved artist credited on most of its
 *    songs, so a collaboration doesn't split the album between the artists credited on it. Zemer's search gives only its first page,
 *    so each known album is also searched for by its own title (a few per sync) to find the rest of its songs.
 *  - A container (an artist's folder or a search) is read that way at most once every [PROBE_AGAIN_MS]: when some of its songs still
 *    have no album after being read, Zemer has none to give, and reading again every sync only disturbs Zemer's queue for nothing.
 *  - An album with songs of both kinds (some in Zemer's library, some only found by search) is one album: the learned songs take the
 *    album id of the library album of the same folder ([ZemerAlbumIds.unify]), so the Albums view lists it once.
 *
 * This runs on a background thread. Everything that touches the Zemer connection goes through the suspend functions of [ZemerRemote],
 * which switch to the main thread themselves (a Media3 controller throws IllegalStateException when it is used on any other thread).
 *
 * The list is kept on the tablet, so the artists still show when Zemer isn't running (tapping one connects to Zemer first). Un-approving
 * an artist, or switching Zemer off, removes its songs at once.
 *
 * How often Zemer is asked ([ZemerSyncPlan]): reading the library is a burst of requests (every album of Zemer's library, every artist's
 * folder, a search for each artist and for some albums) that Zemer answers in the same process that has to start the song somebody just
 * tapped, and its searches go to the internet. Before, the whole burst ran at every connect (every app start, update and reboot), every
 * 15 minutes after that, and on every Sync button, so a song tapped at the wrong moment took a long time to start. Then (Dec 13) the saved list
 * was trusted for six hours, but a read could still begin in the daytime, for instance minutes after an update. Now:
 *  - an automatic read only runs in the quiet hours, 2 to 6 AM, about once a night (the saved list is older than six hours), or half an hour
 *    after a read that had a problem. It runs at once, at any hour, when the approved artists changed (the saved copy remembers which ones it
 *    was read for), when a Sync button is pressed, or when nothing was ever read. How old the list is is saved with it, so an app update or
 *    a reboot doesn't make it start over (and a list saved by an older version, which has no such record, is taken as read for the current
 *    artists at its own saved time, so the first update with this rule doesn't start a read by itself either: [ZemerSyncPlan.restored]);
 *  - the 15-minute check only decides; with a list that doesn't need reading it asks Zemer nothing. It is skipped while a read is still
 *    running: the collector below restarts on every check, so a check that landed during a long read (one that waits for music) used to
 *    cancel it and start it again from the beginning, every 15 minutes, and a read longer than that never finished;
 *  - the first automatic read after the app started waits until the app has run for a minute and a half;
 *  - before each request to Zemer the read waits while a song is being started, and an automatic read also while music plays, for at most
 *    three minutes ([ZemerRemote.waitQuiet]); then it is put off and nothing is changed (what it had read is thrown away rather than
 *    replacing the list with part of it).
 *
 * Stability:
 *  - The list is changed from more than one background job (the sync, the filing of newly learned albums, un-approving). Each change
 *    is one atomic step on the newest list. Before, the filing job could read the list, the sync or an un-approve could replace it,
 *    and the filing job then wrote back its older copy: fresh sync results were lost, and the songs of an artist just un-approved
 *    could come back until the next sync.
 *  - The saved copy follows the approved list too: un-approving saves the shorter list, and a saved list is filtered by the approved
 *    list when it is loaded. Before, an artist un-approved while Zemer wasn't connected disappeared from the screen but stayed in
 *    the saved copy, and its songs came back after a restart.
 *  - Saving is serialized and always writes the newest list ([persist]), so two jobs saving at the same moment can't leave an
 *    older list on disk.
 *  - Switching Zemer back on shows the saved copy again. Before, it was only read at app start, so after off -> on the list stayed
 *    empty until a sync, and for good while Zemer wasn't connected.
 *  - An unexpected error in one of these jobs is written to Settings -> Diagnostics. Before, it closed the app.
 *
 * With "Zemer music" switched on in Settings > Diagnostics > More logging ([DebugLog]) it also writes why a read was skipped as fresh,
 * waited or was put off. Off, that costs nothing.
 */
object ZemerLibrary {
    private const val KEY = "zemer_lib3"
    private const val PROBED_KEY = "zemer_probed"
    private const val SEARCHED_KEY = "zemer_albsearch"
    private const val ROOT = "Zemer"
    private const val EVERY_MS = 15 * 60_000L
    private const val MAX_PROBES = 6
    private const val PROBE_AGAIN_MS = 12 * 60 * 60_000L
    private const val MAX_ALBUM_SEARCHES = 4
    private const val ALBUM_SEARCH_AGAIN_MS = 3 * 24 * 60 * 60_000L

    private val _tracks = MutableStateFlow<List<MusicPlayer.Track>>(emptyList())
    val tracks: StateFlow<List<MusicPlayer.Track>> = _tracks
    private val _status = MutableStateFlow("")

    /** Empty, or what went wrong the last time the list was synced. */
    val status: StateFlow<String> = _status
    private val _sync = MutableStateFlow(ZemerSync())
    val sync: StateFlow<ZemerSync> = _sync
    private val kick = MutableStateFlow(0)

    private val errors = CoroutineExceptionHandler { _, e ->
        EventLog.log("Zemer", "Background error: ${e.javaClass.simpleName}: ${e.message}")
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + errors)
    @Volatile private var started = false

    /** When [start] ran (SystemClock.elapsedRealtime), for the first automatic read's wait. */
    @Volatile private var startedAt = 0L

    /** Held while the list is written to storage, so saves happen one at a time. */
    private val saveLock = Any()

    /** Container -> when its albums were last read. Only the sync (one coroutine at a time) uses it. */
    private val probedAt = HashMap<String, Long>()
    private var probedLoaded = false

    /** Album title (normalised) -> when Zemer was last searched for the rest of that album. Only the sync uses it. */
    private val searchedAt = HashMap<String, Long>()
    private var searchedLoaded = false

    /** When the last read without a problem finished (epoch ms), 0 = none. Saved with the list. */
    @Volatile private var okAt = 0L

    /** The approved artists ([ZemerSyncPlan.approvedKey]) the saved list was last read for. Saved with the list. */
    @Volatile private var syncedKey = ""

    /** Set by the Sync buttons: the next read is made whatever the age of the saved list. Cleared when a read has finished. */
    private val forceNext = AtomicBoolean(false)

    /** True while [readFromZemer] runs, so the 15-minute check doesn't restart it. */
    private val reading = AtomicBoolean(false)

    /** Thrown inside a read when it has waited too long for music (see [calm]); caught in [refresh]. */
    private class SyncPaused : Exception("The read of Zemer was put off")

    private fun artistFolder(name: String): String = ROOT + "/" + ZemerNames.folderPart(name, "Artist")

    private fun songKey(songId: String): Long = ZemerIds.hash("song:" + songId)

    /** The tracks of [list] that belong to one of the [approved] artists (by the artist folder they are filed in). */
    private fun onlyApproved(list: List<MusicPlayer.Track>, approved: List<ZemerArtist>): List<MusicPlayer.Track> {
        val prefixes = approved.map { artistFolder(it.name) }
        return list.filter { t -> prefixes.any { t.folder == it || t.folder.startsWith("$it/") } }
    }

    /** Syncs again now (the Sync buttons): the list is read from Zemer whatever its age and the hour. */
    fun refreshNow() {
        forceNext.set(true)
        kick.update { it + 1 }
    }

    /** Safe to call often; only the first call does anything. */
    fun start() {
        if (started) return
        started = true
        startedAt = SystemClock.elapsedRealtime()
        scope.launch {
            while (!Prefs.ready) delay(200)
            ZemerPrefs.load()
            ZemerAlbums.load()
            try {
                loadSaved()
            } catch (e: Exception) {
                EventLog.log("Zemer", "The saved list of Zemer songs couldn't be read")
            }
            // True after Zemer was switched off, until it is switched on again. Only this collector uses it, one block at a time.
            var wasOff = false
            combine(
                ZemerRemote.state.map { it.link },
                ZemerPrefs.config.map { it.enabled to it.approved },
                kick,
            ) { link, cfg, k -> Triple(link, cfg, k) }
                .distinctUntilChanged()
                .collectLatest { (link, cfg, _) ->
                    val (enabled, approved) = cfg
                    if (!enabled) {
                        // Hidden, not forgotten: the saved copy stays, so switching Zemer back on shows the songs before the next sync.
                        wasOff = true
                        _tracks.value = emptyList()
                        _sync.value = ZemerSync()
                        return@collectLatest
                    }
                    if (wasOff) {
                        // Switched back on: show the saved copy (only the approved artists') until the sync below, or for as long as
                        // Zemer isn't connected. Before, it was only read at app start, so the list stayed empty.
                        wasOff = false
                        try {
                            loadSaved()
                        } catch (e: Exception) {
                            EventLog.log("Zemer", "The saved list of Zemer songs couldn't be read")
                        }
                    }
                    // An artist taken off the approved list loses its songs at once, on screen and in the saved copy.
                    var removed = false
                    _tracks.update { cur ->
                        val kept = onlyApproved(cur, approved)
                        removed = kept.size != cur.size
                        if (removed) kept else cur
                    }
                    if (removed) persist(_sync.value.at)
                    if (link == ZemerRemote.Link.CONNECTED) {
                        try {
                            val force = forceNext.get()
                            val key = ZemerSyncPlan.approvedKey(approved.map { it.name })
                            val now = System.currentTimeMillis()
                            val quiet = ZemerSyncPlan.quietHour(LocalTime.now().hour)
                            if (!ZemerSyncPlan.due(now, okAt, _sync.value.at, force, key != syncedKey, quiet, _sync.value.at > 0L)) {
                                // Zemer is asked nothing: the saved list is fresh, or it is not one of the quiet hours. This is every connect after
                                // the first read and every 15-minute check outside the night.
                                _sync.update { it.copy(syncing = false, problem = _status.value) }
                                DebugLog.d(DebugArea.ZEMER) {
                                    "The list isn't read from Zemer now: last good read " + (if (okAt > 0L) ((now - okAt) / 60_000L).toString() + " min ago" else "none") +
                                        (if (!quiet) "; automatic reads only run between " + ZemerSyncPlan.QUIET_FROM_HOUR + " and " + ZemerSyncPlan.QUIET_UNTIL_HOUR + " AM" else "")
                                }
                            } else {
                                if (!force) {
                                    // The first automatic read leaves Zemer alone for the first minute and a half after the app started.
                                    val wait = ZemerSyncPlan.startupWaitMs(SystemClock.elapsedRealtime() - startedAt)
                                    if (wait > 0L) {
                                        DebugLog.d(DebugArea.ZEMER) { "The read of Zemer waits " + wait / 1000 + " s: the app has only just started" }
                                        delay(wait)
                                    }
                                }
                                refresh(approved, force)
                            }
                        } catch (e: CancellationException) {
                            // Cancelled by a newer change (Sync pressed again, an artist approved, Zemer off): that block takes over.
                            _sync.update { it.copy(syncing = false) }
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
        // Albums learned while a song plays (or by a probe) move songs out of "Other songs" at once. Done as one atomic step on the
        // newest list, so a sync or an un-approve that lands meanwhile is never overwritten with an older copy.
        scope.launch {
            ZemerAlbums.version.collectLatest {
                try {
                    var changed = false
                    _tracks.updateAndGet { cur ->
                        val t = tidy(cur)
                        changed = t != cur
                        if (changed) t else cur
                    }
                    if (changed) persist(_sync.value.at)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    EventLog.log("Zemer", "Couldn't file the learned albums: ${e.javaClass.simpleName}")
                }
            }
        }
        // The 15-minute check. It only asks the collector above to look; it reads Zemer only when the saved list is due (see ZemerSyncPlan).
        // While a read is running it does nothing: asking the collector would cancel that read and start it over.
        scope.launch {
            while (true) {
                delay(EVERY_MS)
                try {
                    if (!reading.get() && ZemerRemote.state.value.link == ZemerRemote.Link.CONNECTED && ZemerPrefs.current().enabled) {
                        kick.update { it + 1 }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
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

    private fun loadMap(key: String, into: HashMap<String, Long>) {
        try {
            val o = JSONObject(Prefs.getCache(key) ?: return)
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val at = o.optLong(k)
                if (k.isNotBlank() && at > 0L) into[k] = at
            }
        } catch (_: Exception) {
        }
    }

    private fun saveMap(key: String, from: Map<String, Long>) {
        try {
            if (!Prefs.ready) return
            val o = JSONObject()
            for ((k, v) in from) o.put(k, v)
            Prefs.putCache(key, o.toString())
        } catch (_: Exception) {
        }
    }

    private fun loadProbed() {
        if (probedLoaded || !Prefs.ready) return
        probedLoaded = true
        loadMap(PROBED_KEY, probedAt)
    }

    private fun saveProbed() = saveMap(PROBED_KEY, probedAt)

    private fun loadSearched() {
        if (searchedLoaded || !Prefs.ready) return
        searchedLoaded = true
        loadMap(SEARCHED_KEY, searchedAt)
    }

    private fun saveSearched() = saveMap(SEARCHED_KEY, searchedAt)

    /**
     * Before each request to Zemer: waits while a song is being started (and, for an automatic read, while music plays). Throws
     * [SyncPaused] when that takes too long, which ends the read without changing anything.
     */
    private suspend fun calm(force: Boolean) {
        if (!ZemerRemote.waitQuiet(force)) throw SyncPaused()
    }

    /** Reads the library from Zemer. A read that has to wait too long for music is put off: nothing is changed and it is tried again later. */
    private suspend fun refresh(approved: List<ZemerArtist>, force: Boolean) {
        reading.set(true)
        try {
            readFromZemer(approved, force)
        } catch (_: SyncPaused) {
            _sync.update {
                it.copy(
                    syncing = false,
                    problem = if (force) "Zemer is busy with music, so the sync was put off. It runs when the music has stopped, or press Sync again." else it.problem
                )
            }
            DebugLog.d(DebugArea.ZEMER) { "The read of Zemer was put off: music is starting or playing. Nothing was changed; it is tried again later" }
        } finally {
            reading.set(false)
        }
    }

    private suspend fun readFromZemer(approved: List<ZemerArtist>, force: Boolean) {
        val key = ZemerSyncPlan.approvedKey(approved.map { it.name })
        if (approved.isEmpty()) {
            val now = System.currentTimeMillis()
            _tracks.value = emptyList()
            _status.value = ""
            _sync.value = ZemerSync(false, now, 0, "")
            okAt = now
            syncedKey = key
            forceNext.set(false)
            persist(now)
            return
        }
        val began = System.currentTimeMillis()
        DebugLog.d(DebugArea.ZEMER) { "Reading the library from Zemer for " + approved.size + " approved artist(s)" + (if (force) " (asked for with Sync)" else "") }
        _sync.update { it.copy(syncing = true, problem = "") }
        val display = HashMap<String, String>()
        for (a in approved) {
            val k = ZemerRules.normalize(a.name)
            if (k.isNotEmpty()) display[k] = a.name
        }
        val names = display.keys.toSet()
        val out = ArrayList<MusicPlayer.Track>()
        val seen = HashSet<String>()
        var failed = 0
        var fromAlbums = 0
        var hiddenForGuest = 0

        /** The name an artist is shown under: the spelling it was approved with. */
        fun displayOf(key: String, credit: String): String =
            display[key] ?: ZemerNames.credits(credit).firstOrNull().orEmpty().ifBlank { "Artist" }

        // The songs of the artists' folders and of the searches. They are only collected here and filed further down, once every one of
        // them is known: the artist an album is filed under can only be chosen when all of its songs have been seen.
        val loose = ArrayList<ZemerItem>()
        fun collect(items: List<ZemerItem>) {
            for (s in items) {
                if (!s.playable || s.id.isBlank()) continue
                if (!ZemerRules.isApproved(s.subtitle, names)) continue
                loose += s
            }
        }

        // 1. Albums: every album of Zemer's library with an approved artist, its approved songs in the album's own order.
        calm(force)
        val albums = ZemerRemote.children(ZemerRemote.ALBUMS).getOrNull()
        if (albums == null) failed++
        for (al in albums.orEmpty()) {
            if (!al.browsable || al.id.isBlank()) continue
            val whole = ZemerRules.normalize(al.subtitle)
            val ownerKey = ZemerRules.credits(al.subtitle).firstOrNull { it in names } ?: whole.takeIf { it in names } ?: continue
            calm(force)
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
                if (!ZemerRules.isApproved(s.subtitle, names)) {
                    hiddenForGuest++
                    continue
                }
                val sid = ZemerPlan.songId(s.id)
                if (!seen.add(sid)) continue
                out += MusicPlayer.Track(
                    id = songKey(sid), title = s.title.ifBlank { "Untitled" }, artist = owner, album = al.title.ifBlank { "Album" },
                    albumId = ZemerIds.hash("album:" + al.id), durationMs = 0L, folder = folder, zemer = s.id,
                    artUrl = s.iconUri.ifBlank { al.iconUri }, trackNo = n,
                )
                fromAlbums++
            }
        }

        // 2 and 3. Each approved artist: its folder in Zemer (when it has a Zemer id), then Zemer's search for its name.
        for (a in approved) {
            if (!a.byName) {
                calm(force)
                val items = ZemerRemote.children(ZemerRemote.ARTISTS + "/" + a.id).getOrNull()
                if (items == null) failed++ else collect(items)
            }
            val query = a.name.replace('/', ' ').trim()
            if (query.isNotEmpty()) {
                calm(force)
                val found = ZemerRemote.search(query).getOrNull()
                if (found == null) failed++ else collect(found)
            }
        }

        // 3b. The rest of the albums already known: Zemer's search gives only its first page, so an album with more songs than that is
        // searched for by its own title (at most MAX_ALBUM_SEARCHES per sync, each album at most every 3 days). The songs found are
        // filed below and, as they have no album yet, read by the albums step after it. The times of these searches are only kept
        // once the list they went into has replaced the old one (a read that is put off part-way must not skip them for three days).
        loadSearched()
        val albumQueries = LinkedHashMap<String, String>()
        for (s in loose) {
            val album = ZemerAlbums.albumOf(ZemerPlan.songId(s.id)) ?: continue
            val k = ZemerRules.normalize(album)
            if (k.isEmpty() || k in albumQueries) continue
            val who = ZemerNames.credits(s.subtitle).firstOrNull { ZemerRules.normalize(it) in names } ?: continue
            albumQueries[k] = (album + " " + who).replace('/', ' ').trim()
        }
        val searchedNow = HashMap<String, Long>()
        var albumSearches = 0
        val clock = System.currentTimeMillis()
        for ((k, query) in albumQueries) {
            if (albumSearches >= MAX_ALBUM_SEARCHES) break
            if (!ZemerProbePlan.due(searchedAt[k], clock, ALBUM_SEARCH_AGAIN_MS)) continue
            calm(force)
            albumSearches++
            val found = ZemerRemote.search(query).getOrNull()
            if (found == null) {
                failed++
            } else {
                collect(found)
                searchedNow[k] = System.currentTimeMillis()
            }
        }

        // Filing. The album of a song is the one learned from Zemer's queue (or given by Zemer). Each album is filed under ONE artist:
        // the album artist for Zemer's own albums, else the approved artist credited on most of its songs. Without this, an album
        // with collaborations was split, each song under the first approved artist credited on it, so every artist showed only
        // part of the album.
        fun albumOfItem(s: ZemerItem): String? =
            ZemerAlbums.albumOf(ZemerPlan.songId(s.id)) ?: s.album.takeIf { it.isNotBlank() }?.let(ZemerNames::cleanAlbum)

        val albumOwner = HashMap<String, String>()
        for (t in out) {
            val k = ZemerRules.normalize(t.album)
            if (k.isNotEmpty() && k !in albumOwner) albumOwner[k] = ZemerRules.normalize(t.artist)
        }
        val tally = HashMap<String, HashMap<String, Int>>()
        for (s in loose) {
            val album = albumOfItem(s) ?: continue
            val k = ZemerRules.normalize(album)
            if (k.isEmpty() || k in albumOwner) continue
            val counts = tally.getOrPut(k) { HashMap() }
            for (c in ZemerNames.credits(s.subtitle)) {
                val ck = ZemerRules.normalize(c)
                if (ck in names) counts[ck] = (counts[ck] ?: 0) + 1
            }
        }
        for ((k, counts) in tally) {
            ZemerAlbumOwner.best(counts)?.let { albumOwner[k] = it }
        }

        /** The artist a song is filed under: its album's owner when that artist is credited on it, else its first approved credit. */
        fun ownerKeyFor(s: ZemerItem, album: String?): String {
            val own = ZemerNames.ownerKey(s.subtitle, names)
            val want = album?.let { albumOwner[ZemerRules.normalize(it)] } ?: return own
            val credited = ZemerNames.credits(s.subtitle).any { ZemerRules.normalize(it) == want } || ZemerRules.normalize(s.subtitle) == want
            return if (credited) want else own
        }

        for (s in loose) {
            val sid = ZemerPlan.songId(s.id)
            if (!seen.add(sid)) continue
            val album = albumOfItem(s)
            val owner = displayOf(ownerKeyFor(s, album), s.subtitle)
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

        // 4. Albums of the songs that have none yet: have Zemer build each artist's queue (not playing it) and read the albums from it.
        // A container that was read recently is skipped: what it didn't give then it won't give now. What a read learns goes into the
        // remembered albums at once, so its time is kept even if the read is put off later.
        loadProbed()
        var probed = 0
        val unknown = out.filter { isLoose(it) }.groupBy { ZemerPlan.container(it.zemer) }
        try {
            for ((container, group) in unknown) {
                if (probed >= MAX_PROBES) break
                if (!ZemerProbePlan.due(probedAt[container], System.currentTimeMillis(), PROBE_AGAIN_MS)) continue
                calm(force)
                if (!ZemerRemote.canProbe()) break
                probed++
                if (ZemerRemote.learnFrom(group.first().zemer)) probedAt[container] = System.currentTimeMillis()
            }
        } finally {
            if (probed > 0) saveProbed()
        }
        var list = tidy(out).distinctBy { it.id }
        val unsorted = list.count { isLoose(it) }

        if (failed > 0) {
            // Zemer didn't answer for some of it: keep what was listed before for those artists.
            val have = list.map { it.id }.toHashSet()
            list = list + onlyApproved(_tracks.value, approved).filter { it.id !in have }
        }
        val notes = ArrayList<String>()
        if (failed > 0) notes += "Zemer didn't answer for $failed part(s); songs from those are from the last sync."
        if (hiddenForGuest > 0) {
            notes += "$hiddenForGuest song(s) in your approved artists' albums are hidden because another artist credited on them isn't approved."
        }
        if (unsorted > 0) {
            notes += "$unsorted song(s) have no album yet. Zemer only gives an album when it builds the queue to play a song, so they are filed " +
                "when you play them, or at a later Sync while Zemer is idle."
        }
        val problem = notes.joinToString(" ")
        val now = System.currentTimeMillis()
        _tracks.value = list
        _status.value = problem
        _sync.value = ZemerSync(false, now, list.size, problem)
        // The list has replaced the old one: remember when, for which artists, and the album searches it contains. After a read with a
        // problem okAt is 0, so the next automatic read comes after half an hour at the earliest, and only in the quiet hours.
        okAt = if (failed == 0) now else 0L
        syncedKey = key
        forceNext.set(false)
        if (searchedNow.isNotEmpty()) {
            searchedAt.putAll(searchedNow)
            saveSearched()
        }
        persist(now)
        EventLog.log(
            "Zemer",
            "Synced: " + list.size + " songs by " + approved.size + " approved artist(s) (" + fromAlbums + " from Zemer albums, " +
                hiddenForGuest + " hidden for a guest artist, " + albumSearches + " album search(es)), " + unsorted + " without an album" +
                (if (failed > 0) ", $failed part(s) failed" else "") + ", took " + (now - began) / 1000 + " s"
        )
        DebugLog.d(DebugArea.ZEMER) { "The read of Zemer took " + (System.currentTimeMillis() - began) / 1000 + " s; " + probed + " album read(s)" }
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

    /**
     * The saved list, without the songs of artists that are no longer approved (a copy saved by an older version may still have them).
     * It also brings back how old the list is and which artists it was read for ([ZemerSyncPlan.restored]). A copy saved by an older version has
     * neither: it is taken as read for the current artists at its own saved time. Before, it came back with no artists, which counted as "the
     * approved artists changed" and made a full read start at any hour, about 90 s after the first start of the new version. Now it is just an
     * old list: it is refreshed at night, and at once if an artist is approved or removed.
     */
    private fun loadSaved() {
        if (!Prefs.ready) return
        val raw = Prefs.getCache(KEY) ?: return
        val o = JSONObject(raw)
        val a = o.optJSONArray("t") ?: return
        val saved = tidy((0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let(::trackOf) })
        val approved = ZemerPrefs.current().approved
        val list = onlyApproved(saved, approved)
        _tracks.update { cur -> if (cur.isEmpty()) list else cur }
        _sync.update { cur -> if (cur.at == 0L) ZemerSync(false, o.optLong("at"), list.size, "") else cur }
        val (ok, k) = ZemerSyncPlan.restored(
            o.has("k"), o.optString("k", ""), ZemerSyncPlan.approvedKey(approved.map { it.name }), o.optLong("at"), o.optLong("ok", 0L)
        )
        okAt = ok
        syncedKey = k
        if (list.size != saved.size) persist(o.optLong("at"))
    }

    /**
     * Saves the list as it is now. One save at a time, and each one reads the list only once it holds the lock, so the last save
     * always writes the newest list: before, two jobs saving at once could finish in the wrong order and leave an older list on disk.
     * The age of the list and the artists it was read for are saved with it, so an app update or a reboot doesn't start over.
     */
    private fun persist(at: Long) {
        try {
            if (!Prefs.ready) return
            synchronized(saveLock) {
                val a = JSONArray()
                _tracks.value.forEach { a.put(jsonOf(it)) }
                Prefs.putCache(KEY, JSONObject().put("t", a).put("at", at).put("ok", okAt).put("k", syncedKey).toString())
            }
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

    /**
     * The library track that is the same song as what Zemer reports as playing: by id, else by title and artist. The artist Zemer
     * reports is the whole credit ("A, B") while a library song is filed under one of them, so a song matches when its artist is
     * the whole credit or one of the credited names. Before, only the whole credit matched, so a collaboration playing in Zemer
     * was never found by title.
     */
    fun match(songId: String, title: String, artist: String): MusicPlayer.Track? {
        byId(songId)?.let { return it }
        val t = ZemerRules.normalize(title)
        val a = ZemerRules.normalize(artist)
        if (t.isEmpty()) return null
        val credited = ZemerRules.credits(artist).toSet()
        val sameTitle = _tracks.value.filter { ZemerRules.normalize(it.title) == t }
        return sameTitle.firstOrNull { ZemerRules.normalize(it.artist) == a }
            ?: sameTitle.firstOrNull { ZemerRules.normalize(it.artist) in credited }
    }
}
