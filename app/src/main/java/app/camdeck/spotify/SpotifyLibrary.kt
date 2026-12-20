package app.camdeck.spotify

import app.camdeck.data.Prefs
import app.camdeck.util.NetBudget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The answer of a list load: the approved [rows], and [failed] when the list couldn't be loaded (so a screen can show "Try again"
 * instead of "nothing here"). A failure with no saved copy gives no rows and `failed = true`; with a saved copy it gives the copy.
 */
data class LibraryResult<T>(val rows: List<T>, val failed: Boolean = false)

/**
 * The albums and songs of the approved artists, and nothing else. Every list that leaves this object was filtered by
 * [SpotifyRules.parseAlbums] / [SpotifyRules.parseTracks] against the approved list read at the moment of the call, so an album or
 * song with any credited artist that isn't approved never gets into a list, into memory or into a saved copy.
 *
 * Lists are kept in memory and, one entry per artist, in the saved settings (`spotify_lib_<artistId>`), so a screen opened before
 * appears at once and is refreshed quietly behind it (section 11.5). A saved copy is trusted only while the approved list is exactly
 * the one it was made with ([SpotifyCopies.signature]); any change of that list makes every copy useless at once, and the saved
 * entries are deleted. A copy of an artist that is not approved is never read.
 *
 * Nothing in here throws (apart from a cancelled coroutine passing through) and nothing logs. Failures give an empty list, or
 * `failed = true` in the `...Result` functions. Background loading ([prefetchTracks]) waits for the camera video to settle; the loads
 * a person asked for never do.
 */
object SpotifyLibrary {
    private const val PAGE_SIZE = 50
    private const val MAX_ALBUMS = 200
    private const val MAX_TRACKS = 300

    /** Only the first six albums of an artist are loaded ahead, two at a time (section 11.2, item 6). */
    private const val PREFETCH_ALBUMS = 6
    private const val PREFETCH_PARALLEL = 2

    /** The wait, at start, for the saved settings to be ready: 20 tries half a second apart. */
    private const val READY_TRIES = 20
    private const val READY_STEP_MS = 500L

    /** A list in memory with the approved-list signature it was filtered with and the wall-clock time it was read. */
    private class Mem<T>(val sig: String, val at: Long, val rows: List<T>)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val started = AtomicBoolean(false)

    @Volatile private var lastSignature: String? = null
    private val albumsMem = ConcurrentHashMap<String, Mem<AlbumRow>>()
    private val tracksMem = ConcurrentHashMap<String, Mem<TrackRow>>()

    /** Which artist each album was listed under, so its songs are saved inside that artist's saved copy and deleted with it. */
    private val albumOwner = ConcurrentHashMap<String, String>()
    private val refreshing = ConcurrentHashMap.newKeySet<String>()
    private val indexLock = Any()

    @Volatile private var prefetchJob: Job? = null

    private val _revision = MutableStateFlow(0)

    /**
     * Counts the quiet refreshes that changed a list. A screen that shows a saved list collects this and reads
     * [cachedAlbums] / [cachedTracks] again when it changes, so the list updates in place.
     */
    val revision: StateFlow<Int> = _revision

    // ---- Reading what is saved (no network, no waiting) ------------------------------------------------------------------

    /**
     * The saved albums of an approved artist, or null when nothing usable is saved (or the artist isn't approved). No network and
     * nothing to wait for. The first read of an artist after the app started reads its saved copy (a few milliseconds at most);
     * the start-up work in the background has usually done that already.
     */
    fun cachedAlbums(artistId: String): List<AlbumRow>? {
        ensureStarted()
        return try {
            val approved = SpotifyPrefs.current().approvedIds
            if (artistId !in approved) return null
            val sig = SpotifyCopies.signature(approved)
            val mem = albumsMem[artistId]
            if (mem != null && mem.sig == sig) return mem.rows
            albumsMem.remove(artistId)
            if (!loadSaved(artistId, sig)) return null
            albumsMem[artistId]?.takeIf { it.sig == sig }?.rows
        } catch (_: Exception) {
            null
        }
    }

    /** The saved songs of an album, or null when nothing usable is saved. No network and nothing to wait for. */
    fun cachedTracks(albumId: String): List<TrackRow>? {
        ensureStarted()
        return try {
            val approved = SpotifyPrefs.current().approvedIds
            val sig = SpotifyCopies.signature(approved)
            val owner = albumOwner[albumId] ?: return null
            if (owner !in approved || approvedAlbum(albumId, owner, sig) == null) return null
            val mem = tracksMem[albumId]
            if (mem != null && mem.sig == sig) return mem.rows
            tracksMem.remove(albumId)
            if (!loadSaved(owner, sig)) return null
            tracksMem[albumId]?.takeIf { it.sig == sig }?.rows
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Proves that all the supplied songs belong to one currently approved album, without a network or disk read.
     * Returns the trusted album and its approved browsing artist for the pending display, never caller-supplied metadata.
     */
    internal fun approvedAlbumForTracks(rows: List<TrackRow>, config: SpotifyConfig): Pair<AlbumRow, SpotifyArtist>? {
        if (rows.isEmpty() || !SpotifyRules.areLibraryRows(rows)) return null
        val sig = SpotifyCopies.signature(config.approvedIds)
        for ((albumId, saved) in tracksMem) {
            if (saved.sig != sig || !saved.rows.containsAll(rows)) continue
            val owner = config.approved.firstOrNull { it.id == albumOwner[albumId] } ?: continue
            val album = approvedAlbum(albumId, owner.id, sig) ?: continue
            return album to owner
        }
        return null
    }

    private fun approvedAlbum(albumId: String, owner: String, sig: String): AlbumRow? =
        albumsMem[owner]?.takeIf { it.sig == sig }?.rows?.firstOrNull { it.id == albumId }

    private fun findApprovedAlbum(albumId: String, approved: Set<String>, sig: String): String? {
        val owner = albumOwner[albumId]
        if (owner != null && owner in approved && approvedAlbum(albumId, owner, sig) != null) return owner
        for (artistId in approved) {
            cachedAlbums(artistId)
            if (approvedAlbum(albumId, artistId, sig) != null) {
                albumOwner[albumId] = artistId
                return artistId
            }
        }
        return null
    }

    // ---- Loading ---------------------------------------------------------------------------------------------------------

    /** The approved albums of [artistId]; see [albumsResult]. Empty on any failure and for an artist that isn't approved. */
    suspend fun albums(artistId: String, refresh: Boolean = false): List<AlbumRow> = albumsResult(artistId, refresh).rows

    /** The approved songs of [albumId]; see [tracksResult]. Empty on any failure. */
    suspend fun tracks(albumId: String, refresh: Boolean = false): List<TrackRow> = tracksResult(albumId, refresh).rows

    /**
     * The approved albums and singles of [artistId] (pages of 50, at most 200 albums). Returns the saved copy at once when there is one
     * and [refresh] is false; when that copy is older than 24 hours it is loaded again quietly in the background (see [revision]).
     * With [refresh] true, or without a saved copy, the albums are asked for now. Asks Spotify nothing at all for an artist that isn't
     * approved.
     */
    suspend fun albumsResult(artistId: String, refresh: Boolean = false): LibraryResult<AlbumRow> {
        ensureStarted()
        return try {
            withContext<LibraryResult<AlbumRow>>(Dispatchers.Default) {
                val approved = SpotifyPrefs.current().approvedIds
                if (artistId !in approved) return@withContext LibraryResult(emptyList())
                val sig = SpotifyCopies.signature(approved)
                val saved = cachedAlbums(artistId)
                if (saved != null && !refresh) {
                    if (SpotifyRules.copyIsOld(albumsMem[artistId]?.at ?: 0L, System.currentTimeMillis())) {
                        refreshInBackground("a:$artistId") { albumsResult(artistId, refresh = true) }
                    }
                    return@withContext LibraryResult(saved)
                }
                val fresh = fetchAlbums(artistId, approved)
                when {
                    fresh == null -> if (saved != null) LibraryResult(saved) else LibraryResult(emptyList(), failed = true)
                    storeAlbums(artistId, sig, fresh) -> LibraryResult(fresh)
                    else -> LibraryResult(emptyList(), failed = true)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            LibraryResult(emptyList(), failed = true)
        }
    }

    /**
     * The approved songs of [albumId] (pages of 50, at most 300 songs), each with every credited artist approved. Saved copy first,
     * exactly as in [albumsResult].
     */
    suspend fun tracksResult(albumId: String, refresh: Boolean = false): LibraryResult<TrackRow> {
        ensureStarted()
        return try {
            withContext<LibraryResult<TrackRow>>(Dispatchers.Default) {
                val approved = SpotifyPrefs.current().approvedIds
                if (approved.isEmpty() || !SpotifyRules.isValidId(albumId)) return@withContext LibraryResult(emptyList())
                val sig = SpotifyCopies.signature(approved)
                // Tracks alone cannot prove that all the album's artists were approved.
                if (findApprovedAlbum(albumId, approved, sig) == null) return@withContext LibraryResult(emptyList())
                val saved = cachedTracks(albumId)
                if (saved != null && !refresh) {
                    if (SpotifyRules.copyIsOld(tracksMem[albumId]?.at ?: 0L, System.currentTimeMillis())) {
                        refreshInBackground("t:$albumId") { tracksResult(albumId, refresh = true) }
                    }
                    return@withContext LibraryResult(saved)
                }
                val fresh = fetchTracks(albumId, approved)
                when {
                    fresh == null -> if (saved != null) LibraryResult(saved) else LibraryResult(emptyList(), failed = true)
                    storeTracks(albumId, sig, fresh) -> LibraryResult(fresh)
                    else -> LibraryResult(emptyList(), failed = true)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            LibraryResult(emptyList(), failed = true)
        }
    }

    /**
     * Quietly loads the songs of the first six of [albumIds] that have no saved copy, two at a time, so opening an album and tapping a
     * song needs no network. Each request first waits for the camera video to settle (`NetBudget.awaitQuiet`). A failure is ignored.
     * A newer call replaces an older one that is still running. Returns at once.
     */
    fun prefetchTracks(albumIds: List<String>) {
        ensureStarted()
        val approved = SpotifyPrefs.current().approvedIds
        val sig = SpotifyCopies.signature(approved)
        val ids = albumIds.filter { id ->
            val owner = albumOwner[id]
            SpotifyRules.isValidId(id) && owner != null && owner in approved && approvedAlbum(id, owner, sig) != null
        }
            .distinct().take(PREFETCH_ALBUMS).filter { cachedTracks(it) == null }
        if (ids.isEmpty()) return
        prefetchJob?.cancel()
        prefetchJob = scope.launch {
            try {
                val gate = Semaphore(PREFETCH_PARALLEL)
                coroutineScope {
                    for (id in ids) {
                        launch {
                            gate.withPermit {
                                NetBudget.awaitQuiet()
                                tracksResult(id)
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A song list loaded ahead is a convenience; the album loads it itself when it is opened.
            }
        }
    }

    // ---- Asking Spotify --------------------------------------------------------------------------------------------------

    /** All pages of an artist's albums, filtered against [approved]. Null when any page failed (a half list is never kept). */
    private suspend fun fetchAlbums(artistId: String, approved: Set<String>): List<AlbumRow>? {
        val pages = ArrayList<List<AlbumRow>>()
        var offset = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val body = SpotifyApi.albumsPage(artistId, offset) ?: return null
            val parsed = SpotifyRules.parseAlbums(body, approved)
            pages.add(parsed)
            offset = SpotifyRules.nextPageOffset(offset, PAGE_SIZE, SpotifyRules.hasNext(body), MAX_ALBUMS) ?: break
        }
        return SpotifyRules.mergeAlbums(pages)
    }

    /** All pages of an album's songs, filtered against [approved], in disc and track order. Null when any page failed. */
    private suspend fun fetchTracks(albumId: String, approved: Set<String>): List<TrackRow>? {
        val rows = ArrayList<TrackRow>()
        var offset = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val body = SpotifyApi.tracksPage(albumId, offset) ?: return null
            rows.addAll(SpotifyRules.parseTracks(body, approved))
            offset = SpotifyRules.nextPageOffset(offset, PAGE_SIZE, SpotifyRules.hasNext(body), MAX_TRACKS) ?: break
        }
        return rows.distinctBy { it.id }.sortedWith(compareBy<TrackRow>({ it.disc }, { it.no }))
    }

    // ---- Keeping what was loaded -----------------------------------------------------------------------------------------

    /**
     * Remembers freshly loaded albums, but only when the approved list is still the one they were filtered with (a list that changed
     * during the load makes them possibly wrong). Returns false when they were not kept.
     */
    private fun storeAlbums(artistId: String, sig: String, rows: List<AlbumRow>): Boolean {
        if (sig != SpotifyCopies.signature(SpotifyPrefs.current().approvedIds)) return false
        val old = albumsMem[artistId]
        albumsMem[artistId] = Mem(sig, System.currentTimeMillis(), rows)
        rows.forEach { albumOwner[it.id] = artistId }
        save(artistId)
        if (old != null && old.rows != rows) _revision.update { it + 1 }
        return true
    }

    /** Same as [storeAlbums] for songs. The songs are also saved inside their artist's copy when the artist is known. */
    private fun storeTracks(albumId: String, sig: String, rows: List<TrackRow>): Boolean {
        val approved = SpotifyPrefs.current().approvedIds
        if (sig != SpotifyCopies.signature(approved)) return false
        val owner = albumOwner[albumId] ?: return false
        if (owner !in approved || approvedAlbum(albumId, owner, sig) == null) return false
        val old = tracksMem[albumId]
        tracksMem[albumId] = Mem(sig, System.currentTimeMillis(), rows)
        albumOwner[albumId]?.let { owner -> if (owner in approved) save(owner) }
        if (old != null && old.rows != rows) _revision.update { it + 1 }
        return true
    }

    /** Writes the saved copy of [artistId] from what is in memory. Too long a copy is not saved (and an older saved one is deleted). */
    private fun save(artistId: String) {
        val albums = albumsMem[artistId] ?: return
        val tracks = LinkedHashMap<String, SavedTracks>()
        for (album in albums.rows) {
            val t = tracksMem[album.id]
            if (t != null && t.sig == albums.sig) tracks[album.id] = SavedTracks(t.at, t.rows)
        }
        val text = SpotifyCopies.encode(SavedCopy(albums.sig, albums.at, albums.rows, tracks))
        if (text == null) {
            removeEntry(artistId)
            return
        }
        Prefs.putCache(SpotifyCopies.key(artistId), text)
        changeIndex { it + artistId }
    }

    /** Reads the saved copy of [artistId] into memory when it was made with the current approved list. False when there is none or it is out of date. */
    private fun loadSaved(artistId: String, sig: String): Boolean {
        val copy = SpotifyCopies.decode(Prefs.getCache(SpotifyCopies.key(artistId))) ?: return false
        if (copy.signature != sig) return false
        albumsMem.putIfAbsent(artistId, Mem(sig, copy.fetchedAtMs, copy.albums))
        copy.albums.forEach { albumOwner[it.id] = artistId }
        for ((albumId, saved) in copy.tracks) tracksMem.putIfAbsent(albumId, Mem(sig, saved.fetchedAtMs, saved.rows))
        return true
    }

    private fun removeEntry(artistId: String) {
        Prefs.removeCache(SpotifyCopies.key(artistId))
        changeIndex { it - artistId }
    }

    /** Changes the saved list of artist ids that have an entry. One change at a time. */
    private fun changeIndex(change: (Set<String>) -> Set<String>) {
        synchronized(indexLock) {
            val before = SpotifyCopies.decodeIndex(Prefs.getCache(SpotifyCopies.INDEX_KEY))
            val after = change(before)
            if (after != before) Prefs.putCache(SpotifyCopies.INDEX_KEY, SpotifyCopies.encodeIndex(after))
        }
    }

    /** Runs [block] in the library's own scope, one at a time per [key]. A failure is ignored: a quiet refresh is a convenience. */
    private fun refreshInBackground(key: String, block: suspend () -> Unit) {
        if (!refreshing.add(key)) return
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The saved copy stays as it was; the next open tries again.
            } finally {
                refreshing.remove(key)
            }
        }
    }

    // ---- Following the approved list -------------------------------------------------------------------------------------

    /** Starts, once, the background work that follows the approved list (see [onApprovedChanged]). */
    private fun ensureStarted() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            try {
                var tries = 0
                while (!Prefs.ready && tries < READY_TRIES) {
                    delay(READY_STEP_MS)
                    tries++
                }
                SpotifyPrefs.load()
                SpotifyPrefs.config.collect { onApprovedChanged(it.approvedIds) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                started.set(false)
            }
        }
    }

    /**
     * Called with the approved list at start and each time it changes. Does nothing when the list is the same as last time.
     *
     * - A change drops everything in memory made with another list, and deletes every saved entry: a copy made with another list may
     *   hold a song of an artist that was just removed (an album they share), or miss one that was just allowed.
     * - At start it keeps only the saved entries of approved artists that were made with the current list, deletes the rest, and reads
     *   the kept ones into memory, so the first screen opens from memory.
     */
    private fun onApprovedChanged(approved: Set<String>) {
        val sig = SpotifyCopies.signature(approved)
        val previous = lastSignature
        if (sig == previous) return
        lastSignature = sig
        albumsMem.entries.removeIf { it.value.sig != sig }
        tracksMem.entries.removeIf { it.value.sig != sig }
        albumOwner.entries.removeIf { it.value !in approved }
        if (!Prefs.ready || !SpotifyPrefs.isLoaded) {
            // The saved copies can't be read yet: the next call is still the "start" call, so they are reloaded then instead of
            // being deleted by the first real change.
            if (previous == null) lastSignature = null
            return
        }
        synchronized(indexLock) {
            val saved = SpotifyCopies.decodeIndex(Prefs.getCache(SpotifyCopies.INDEX_KEY))
            val kept = LinkedHashSet<String>()
            for (id in saved) {
                val keep = previous == null && id in approved && loadSaved(id, sig)
                if (keep) kept.add(id) else Prefs.removeCache(SpotifyCopies.key(id))
            }
            if (kept != saved) Prefs.putCache(SpotifyCopies.INDEX_KEY, SpotifyCopies.encodeIndex(kept))
        }
    }
}
