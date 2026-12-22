@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package app.camdeck.music

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.ShuffleOrder
import androidx.media3.session.MediaSession
import app.camdeck.data.ExtraPrefs
import app.camdeck.data.Prefs
import app.camdeck.info.HebcalMonth
import app.camdeck.spotify.SpotifyRemote
import app.camdeck.util.EventLog
import app.camdeck.util.NetBudget
import app.camdeck.zemer.ZemerArt
import app.camdeck.zemer.ZemerIds
import app.camdeck.zemer.ZemerItem
import app.camdeck.zemer.ZemerLibrary
import app.camdeck.zemer.ZemerPlan
import app.camdeck.zemer.ZemerRemote
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Music saved on the tablet or on a network share ([NetShares]), played with Media3 ExoPlayer, plus the songs of the artists
 * approved in Zemer, which Zemer itself plays (see below).
 * One player for the whole app. Audio focus is handled, and playback pauses when a Bluetooth
 * speaker or headphones disconnect.
 *
 * Shabbos / Yom Tov lock ([ShabbosGuard]):
 *  - while it is in effect nothing can start, skip, or seek: every control refuses (on screen,
 *    and the play / skip / seek buttons on Bluetooth speakers, headphones and cars), and the screen disables
 *    them using [State.lockUntil];
 *  - anything playing when it begins is STOPPED (not just paused) within half a second, and
 *    playback can't resume by itself afterwards (for example when audio focus comes back);
 *  - the queue and the position are kept, so after Shabbos one tap carries on where it stopped.
 *
 * Also:
 *  - a file that can't be played is skipped (up to 5 in a row) instead of stopping the queue; after that, Next and Previous
 *    start the player again (before, they only moved to the other song and nothing played until Play was tapped);
 *  - the queue and position are saved, so after a restart the tile shows the last track, paused,
 *    and one tap carries on;
 *  - speaker / headphone buttons (play, pause, next, previous) work through a media session,
 *    and speakers with a display show the title;
 *  - sleep timer: stops after 15-90 minutes (fading out over the last 10 seconds) or at the end
 *    of the track;
 *  - Play next / Add to queue (a song, or a whole album or folder with [enqueueAll]) / Remove from Up next / Move to play next /
 *    Move to end, like other music players (tablet and network songs). See "Queue order" below for how they work with shuffle.
 *    When the queue has finished (or stopped on a file that can't be played), the songs added start playing; before, they were
 *    only added after the end and Play started the old queue again from the top.
 *
 * Queue order and shuffle: the queue ([queue], the player's media items) keeps the order the songs were added in; with shuffle on,
 * the player plays them in its shuffle order, and Up next ([upNext]) shows that play order. Media3's default shuffle order puts a song
 * added to the queue at a random place, so before, Play next with shuffle on did not play the song next. Now [enqueueAll] and
 * [moveInQueue] set the shuffle order themselves ([placeInPlayOrder], [QueueOrder]) so the songs really play next (or last), and an
 * album added with shuffle on plays as a block in its own order. With shuffle off they go into the queue itself.
 *
 * Zemer ([ZemerLibrary], [ZemerRemote], [ZemerPlan]): the approved artists' songs are ordinary [Track]s of the library, grouped into
 * real albums (with [Track.trackNo]). Starting one hands the playing to the Zemer app (its sound, its queue) through a Media3
 * remote, and from then on [state], [position], the queue (Up next), shuffle and repeat follow what Zemer reports, so the tile,
 * the strip, the big player and its buttons look and work the same as for any other album. A tapped song starts its own album
 * at that song; Play all / Shuffle / an artist start every album in turn (Zemer plays one album at a time, so the next one is
 * started when the last ends). While Zemer is the source the end-of-track sleep timer isn't available (one that was set is turned
 * off when Zemer takes over), the queue can't be edited, and the queue isn't saved for a restart. Starting a track from the other
 * source pauses the one that was playing.
 *
 * Keeping it light (it runs next to the live cameras for hours):
 *  - [state] only changes when something the screen shows changes (track, play/pause, lock,
 *    shuffle, a message). The moving position is a separate [position] stream, updated once a
 *    second, so only the progress bar redraws. Before, the whole tile, the big player and every
 *    row of the library list redrew twice a second while music played.
 *  - The queue (up to 400 tracks) is written only when it changes; the position every 15 s is a
 *    few bytes in its own entry. Both are written on a background thread.
 *  - The watcher loop runs twice a second only while music is playing or about to; otherwise
 *    every 5 s. The Hebcal download it needs runs in its own loop, so a slow server can never
 *    delay the Shabbos lock.
 *  - Download ahead follows repeat: with Repeat all the first song is fetched before the queue wraps round, with Repeat one
 *    nothing is (the same song plays again).
 *
 * Crash safety: everything the player does in the background (the loop, player callbacks) is
 * wrapped, so an unexpected error is written to Settings \u2192 Diagnostics instead of closing the
 * app. If the Shabbos check itself ever fails, it locks on Friday and Saturday.
 */
object MusicPlayer {
    data class Track(
        val id: Long,
        val title: String,
        val artist: String,
        val album: String,
        val albumId: Long,
        val durationMs: Long,
        /** smb://\u2026 address for a network-share track; empty for music saved on the tablet. */
        val remote: String = "",
        /** Folder for the browser, "/"-separated, e.g. "This tablet/Music/Nigunim". */
        val folder: String = "",
        /** Zemer's id for this song ("album/<album>/<song>"), or empty. A Zemer song is played by the Zemer app, not by this player. */
        val zemer: String = "",
        /** Cover picture address of a Zemer song. */
        val artUrl: String = "",
        /**
         * The song's place on its album (0 = unknown), so an album lists and plays in its own order. Zemer songs: Zemer's order.
         * Songs on the tablet: the track tag from Android's media library, which is disc times 1000 plus track (disc 2 track 3
         * is 2003), so a two-disc album stays in disc order.
         */
        val trackNo: Int = 0,
        /**
         * The album's artist (the ALBUMARTIST tag), or empty when the file has none. Music players list an album, and group the
         * Artists view, under it, so a compilation ("Various Artists") or a song with a guest singer stays with its album instead of
         * making a new artist for every singer. Tablet songs: Android's media library (Android 11 and newer); network songs: the
         * file's tags ([NetTags]). Use [listArtist] to read it.
         */
        val albumArtist: String = "",
        /** The file's own name on disk ("03 - Name.mp3"), for the PC-style folder view; empty for Zemer songs. */
        val file: String = "",
    ) {
        val isNetwork: Boolean get() = remote.isNotEmpty()
        val isZemer: Boolean get() = zemer.isNotEmpty()
        /** The artist the song is listed under: the album artist when known, else the song's own artist. */
        val listArtist: String get() = albumArtist.trim().ifBlank { artist.trim() }
        val uri: Uri
            get() = when {
                isZemer -> Uri.EMPTY
                isNetwork -> Uri.parse(remote)
                else -> ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
            }
    }

    enum class Repeat(val label: String) { OFF("Repeat: off"), ALL("Repeat: all"), ONE("Repeat: one") }

    data class State(
        val current: Track? = null,
        val playing: Boolean = false,
        /** Position when the state last changed. For a live position use [position]. */
        val positionMs: Long = 0,
        val durationMs: Long = 0,
        val shuffle: Boolean = false,
        val repeat: Repeat = Repeat.OFF,
        val message: String = "",
        /** Non-null while music is locked for Shabbos / Yom Tov: when the lock ends. */
        val lockUntil: LocalDateTime? = null,
        /** "Stops in 23 min" / "Stops after this track", or empty when the sleep timer is off. */
        val sleepText: String = "",
        /** Tracks in the queue; changes when a new queue starts or a track is added or removed (the Up next list follows it). */
        val queueSize: Int = 0,
        /** Goes up on every change to the queue's contents or order, so Up next redraws even when the size stays the same. */
        val queueVersion: Int = 0,
    )

    /** Which player is making the sound. */
    private enum class Source { LOCAL, ZEMER }

    const val TABLET_ROOT = "This tablet"
    private const val RESUME_KEY = "music_resume"
    private const val POS_KEY = "music_pos"

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private val _position = MutableStateFlow(0L)
    /** Playback position in ms, updated about once a second while playing (and on every seek or track change). */
    val position: StateFlow<Long> = _position
    private val _library = MutableStateFlow<List<Track>>(emptyList())
    val library: StateFlow<List<Track>> = _library
    private val _libraryStatus = MutableStateFlow("")
    val libraryStatus: StateFlow<String> = _libraryStatus
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    /** The tablet's and the network shares' tracks (without Zemer's), once they have been loaded. */
    private var baseLibrary: List<Track> = emptyList()
    @Volatile private var baseLoaded = false

    /** False until the tablet's and the shares' music has been read once; the library screen loads it then. */
    val libraryLoaded: Boolean get() = baseLoaded

    private var source = Source.LOCAL
    private var queue: List<Track> = emptyList()
    private var queueVersion = 0
    private var player: ExoPlayer? = null
    private var session: MediaSession? = null
    private var appContext: Context? = null
    private val errors = CoroutineExceptionHandler { _, e ->
        EventLog.log("Music", "Background error: ${e.javaClass.simpleName}: ${e.message}")
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + errors)
    private var loopStarted = false

    /** What the user chose for shuffle and repeat. It applies to whichever player starts next, and is changed on whichever plays now. */
    private var shufflePref = false
    private var repeatPref = Player.REPEAT_MODE_OFF

    /** Writes the saved queue and position in order, off the main thread. */
    private val saver: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "music-save").apply { isDaemon = true } }

    /** The queue last written to [RESUME_KEY] (by identity), and which part of it was written. */
    private var savedQueue: List<Track>? = null
    private var savedFrom = 0
    private var savedSize = 0

    /** Files that failed in a row; reset when something plays. */
    private var errorRun = 0
    private var errorNoteAt = 0L

    /** Sleep timer: elapsedRealtime when playback stops (0 = off), or stop at the end of the track. */
    private var sleepAt = 0L
    private var sleepEndOfTrack = false
    private var sleepStage = 0
    private val SLEEP_STEPS = listOf(15, 30, 60, 90, -1)   // minutes; -1 = end of this track

    /** Safe to call often (every time a music screen is drawn); only the first call does anything. */
    fun init(context: Context) {
        if (appContext == null) appContext = context.applicationContext
        MusicCache.init(context)
        if (!loopStarted) {
            loopStarted = true
            val app = context.applicationContext
            safely("start") { updateLock() }
            safely("restore") { restore() }
            scope.launch { guardLoop() }
            scope.launch { hebcalLoop() }
            // Zemer: keep the connection to the Zemer app (when switched on), show its approved artists in the library, and follow it.
            safely("zemer start") { ZemerLibrary.start() }
            scope.launch {
                while (true) {
                    safely("zemer connect") { ZemerRemote.ensureConnected(app) }
                    delay(15_000)
                }
            }
            scope.launch { ZemerRemote.state.collect { safely("zemer state") { if (source == Source.ZEMER) publishZemer() } } }
            scope.launch { ZemerLibrary.tracks.collect { safely("zemer library") { rebuildLibrary() } } }
        }
    }

    val locked: Boolean get() = _state.value.lockUntil != null

    /** Runs [block]; an error is logged instead of closing the app. */
    private inline fun safely(what: String, block: () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EventLog.log("Music", "Error ($what): ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /**
     * The lock in effect now, or null. If the calculation itself fails, Friday and Saturday count as
     * locked (safe side), and the failure is logged.
     */
    private fun blockedNow(): ShabbosGuard.Window? = try {
        ShabbosGuard.blockedNow()
    } catch (e: Exception) {
        EventLog.log("Music", "Shabbos check failed: ${e.javaClass.simpleName}")
        val now = LocalDateTime.now()
        val dow = now.dayOfWeek
        if (lockEnabled() && (dow == DayOfWeek.FRIDAY && now.hour >= 12 || dow == DayOfWeek.SATURDAY)) {
            var fri = now.toLocalDate()
            while (fri.dayOfWeek != DayOfWeek.FRIDAY) fri = fri.minusDays(1)
            ShabbosGuard.Window(fri.atTime(12, 0), fri.plusDays(1).atTime(23, 59), true)
        } else null
    }

    private fun lockEnabled(): Boolean = try { ExtraPrefs.current.musicShabbosBlock } catch (_: Exception) { true }

    // ------------------------------------------------------------ library

    fun audioPermission(): String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

    fun hasAudioPermission(ctx: Context): Boolean =
        ContextCompat.checkSelfPermission(ctx, audioPermission()) == PackageManager.PERMISSION_GRANTED

    /**
     * "Music/Nigunim/" or "/storage/emulated/0/Music/Nigunim/x.mp3" \u2192 "This tablet/Music/Nigunim". A song on an SD card or USB drive
     * goes under "This tablet/SD card/\u2026", as on older Android: before, on Android 10 and newer (which give only the path inside the
     * card, [volume] says which card), an SD card's Music folder was mixed into the tablet's own Music folder.
     */
    private fun localFolder(raw: String?, isData: Boolean, volume: String?): String {
        var p = raw.orEmpty()
        if (isData) {
            p = p.substringBeforeLast('/', "")
            p = p.replace(Regex("^/storage/emulated/\\d+/?"), "").replace(Regex("^/storage/[^/]+/?"), "SD card/")
        } else if (!volume.isNullOrBlank() && volume != "external_primary" && volume != "external") {
            p = "SD card/" + p.trimStart('/')
        }
        p = p.trim('/')
        return if (p.isEmpty()) TABLET_ROOT else "$TABLET_ROOT/$p"
    }

    /** Android's media library writes "<unknown>" for a missing artist. */
    private fun tagOrEmpty(s: String?): String = (s ?: "").let { if (it == "<unknown>") "" else it }

    private suspend fun loadLocal(ctx: Context): Pair<List<Track>, String?> = withContext(Dispatchers.IO) {
        val out = ArrayList<Track>()
        val folderCol = if (Build.VERSION.SDK_INT >= 29) "relative_path" else "_data"
        // "album_artist" is a column of the media library from Android 11 (API 30); "volume_name" (which card) from Android 10.
        val hasAlbumArtist = Build.VERSION.SDK_INT >= 30
        val hasVolume = Build.VERSION.SDK_INT >= 29
        // "track" is the track tag (disc times 1000 plus track), so albums play in their real order, as in other music players.
        // "_display_name" is the file's name, which the folder view shows, like a PC.
        val proj = arrayOf("_id", "title", "artist", "album", "album_id", "duration", folderCol, "track", "_display_name") +
            (if (hasAlbumArtist) arrayOf("album_artist") else emptyArray()) +
            (if (hasVolume) arrayOf("volume_name") else emptyArray())
        val volumeCol = if (hasAlbumArtist) 10 else 9
        // Everything 5 seconds or longer (or whose length Android doesn't know yet) that isn't a ringtone, alarm or notification.
        // Before, songs under 20 seconds were left out, so a folder could look emptier here than on a PC.
        val sel = "(duration IS NULL OR duration = 0 OR duration >= 5000) AND is_ringtone = 0 AND is_notification = 0 AND is_alarm = 0"
        try {
            ctx.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, proj, sel, null, "title COLLATE NOCASE ASC")?.use { c ->
                while (c.moveToNext()) {
                    out += Track(
                        id = c.getLong(0),
                        title = (c.getString(1) ?: "").ifBlank { "Untitled" },
                        artist = tagOrEmpty(c.getString(2)),
                        album = c.getString(3) ?: "",
                        albumId = c.getLong(4),
                        durationMs = if (c.isNull(5)) 0L else c.getLong(5),
                        folder = localFolder(c.getString(6), folderCol == "_data", if (hasVolume) c.getString(volumeCol) else null),
                        trackNo = (if (c.isNull(7)) 0 else c.getInt(7)).coerceAtLeast(0),
                        file = c.getString(8) ?: "",
                        albumArtist = if (hasAlbumArtist) tagOrEmpty(c.getString(9)) else "",
                    )
                }
            }
            out to null
        } catch (e: Exception) {
            out to (e.message ?: e.javaClass.simpleName)
        }
    }

    /** The library as shown: the tablet's and the shares' music plus the approved Zemer artists' songs. */
    private suspend fun rebuildLibrary() {
        if (!baseLoaded) return
        val merged = withContext(Dispatchers.Default) {
            (baseLibrary + ZemerLibrary.tracks.value).distinctBy { it.id }.sortedBy { it.title.lowercase() }
        }
        _library.value = merged
    }

    /**
     * Music on the tablet (when allowed) plus music on every saved network share. The list of
     * network tracks is saved, so opening the player after a restart doesn't walk every folder on
     * the share again: the shares are scanned on Refresh ([force]), when they change, or when the
     * saved list is a day old.
     */
    suspend fun loadLibrary(ctx: Context, force: Boolean = false) {
        if (_loading.value) return
        _loading.value = true
        _libraryStatus.value = "Loading\u2026"
        try {
            val (local, err) = if (hasAudioPermission(ctx)) loadLocal(ctx) else emptyList<Track>() to null
            val network = (if (force) null else withContext(Dispatchers.IO) { loadIndex(ctx) }) ?: try {
                NetShares.scanAll().also { found ->
                    // Only a scan where every share answered is kept.
                    if (NetShares.status.value.isBlank()) withContext(Dispatchers.IO) { saveIndex(ctx, found) }
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                EventLog.log("Music", "Network scan failed: ${e.javaClass.simpleName}")
                emptyList()
            }
            // distinctBy: never two rows with the same id (the library list uses ids as keys).
            // Sorted off the main thread: a big library takes a moment to sort.
            baseLibrary = withContext(Dispatchers.Default) { (local + network).distinctBy { it.id } }
            baseLoaded = true
            val zemer = ZemerLibrary.tracks.value
            val list = withContext(Dispatchers.Default) { (baseLibrary + zemer).distinctBy { it.id }.sortedBy { it.title.lowercase() } }
            _library.value = list
            val problems = listOfNotNull(
                err?.let { "Couldn't read the tablet's music: $it" },
                NetShares.status.value.ifBlank { null },
                NetShares.notice.value.ifBlank { null },
            )
            _libraryStatus.value = when {
                problems.isNotEmpty() -> problems.joinToString("\n")
                list.isEmpty() -> "No music found."
                else -> ""
            }
            EventLog.log(
                "Music",
                "Library: ${local.size} on the tablet (${local.count { it.trackNo > 0 }} with a track number, " +
                    "${local.count { it.albumArtist.isNotBlank() }} with an album artist), ${network.size} on network shares, ${zemer.size} from Zemer"
            )
        } finally {
            _loading.value = false
        }
    }

    /**
     * Shows tags read in the background ([NetTags]) for the network songs [remotes]: the library already loaded is rebuilt with them
     * on the tablet ([NetShares.retag]), without listing the shares again, and the saved network list is updated so they show after
     * a restart too. Before, every 400 songs read meant a full network scan of every share ([loadLibrary] with force).
     * A load that is under way is waited for first; one that finishes meanwhile already has the new tags, so nothing more is done.
     */
    suspend fun applyNetworkTags(ctx: Context, remotes: Set<String>) {
        if (!baseLoaded || remotes.isEmpty()) return
        if (_loading.value) withTimeoutOrNull(10 * 60_000L) { _loading.first { !it } }
        if (_loading.value) return
        val before = baseLibrary
        val updated = withContext(Dispatchers.Default) { NetShares.retag(before, remotes) }
        if (baseLibrary !== before || _loading.value) return
        baseLibrary = updated
        rebuildLibrary()
        val at = indexAt
        if (at > 0 && NetShares.status.value.isBlank()) {
            val network = updated.filter { it.isNetwork }
            withContext(Dispatchers.IO) { saveIndex(ctx, network, at) }
        }
    }

    private val artCache = object : LruCache<Long, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: Long, value: Bitmap): Int = value.byteCount
    }
    private val noArt = HashSet<Long>()

    private val _artVersion = MutableStateFlow(0)
    /** Goes up when new album art was saved for network music, so the screens load it again. */
    val artVersion: StateFlow<Int> = _artVersion

    private fun artChanged() {
        synchronized(noArt) { noArt.clear() }
        _artVersion.value = _artVersion.value + 1
    }

    /**
     * Album art, or null (the note icon shows). Tablet tracks: from Android's media library.
     * Network tracks: art saved by [MusicCache] (a picture in the album's folder, or the one inside the file, looked up on the
     * share once in the background). Zemer songs: the picture Zemer gives for them.
     * Cached; read off the main thread.
     */
    suspend fun art(ctx: Context, t: Track, px: Int): Bitmap? {
        if (t.isZemer) return ZemerArt.load(ctx, t.artUrl, px)
        val key = t.id * 2 + (if (px > 200) 1 else 0)
        artCache.get(key)?.let { return it }
        if (synchronized(noArt) { key in noArt }) return null
        val bmp = withContext(Dispatchers.IO) {
            try {
                if (t.isNetwork) {
                    MusicCache.savedArt(t, if (px > 200) 640 else 200)
                } else if (Build.VERSION.SDK_INT >= 29) {
                    ctx.contentResolver.loadThumbnail(t.uri, Size(px, px), null)
                } else {
                    val u = ContentUris.withAppendedId(Uri.parse("content" + "://media/external/audio/albumart"), t.albumId)
                    ctx.contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it) }
                }
            } catch (_: Throwable) {
                null
            }
        }
        if (bmp != null) {
            artCache.put(key, bmp)
        } else {
            synchronized(noArt) { if (noArt.size > 5000) noArt.clear(); noArt += key }
            if (t.isNetwork) scope.launch(Dispatchers.IO) { if (MusicCache.lookUpFolderArt(t)) artChanged() }
        }
        return bmp
    }

    // ------------------------------------------------------------ saved list of network tracks

    private const val INDEX_MAX_AGE = 24 * 3600_000L

    /** When the saved network list was made by a scan (0 = no saved list known). Updating it with new tags keeps this time. */
    @Volatile private var indexAt = 0L

    private fun sharesSig(): String =
        NetShares.shares.value.sortedBy { it.id }.joinToString("|") { "${it.id}:${it.host}:${it.share}:${it.folder}" }

    private fun indexFile(ctx: Context) = java.io.File(ctx.filesDir, "music_network_index.json")

    private fun trackOf(j: JSONObject) = Track(
        id = j.optLong("id"), title = j.optString("t").ifBlank { "Untitled" }, artist = j.optString("a"),
        album = j.optString("al"), albumId = j.optLong("ai"), durationMs = j.optLong("d"),
        remote = j.optString("r"), folder = j.optString("f"), trackNo = j.optInt("n").coerceAtLeast(0),
        albumArtist = j.optString("aa"), file = j.optString("fn"),
    )

    /** The saved network list, or null when there is none, the shares changed, or it is a day old. */
    private fun loadIndex(ctx: Context): List<Track>? = try {
        NetShares.load()
        val f = indexFile(ctx)
        if (!f.exists() || NetShares.shares.value.isEmpty()) null else {
            val o = JSONObject(f.readText())
            val at = o.optLong("at")
            if (o.optString("sig") != sharesSig() || System.currentTimeMillis() - at > INDEX_MAX_AGE) null
            else {
                val a = o.getJSONArray("t")
                (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::trackOf) }.also {
                    indexAt = at
                    EventLog.log("Music", "Network music list loaded from the tablet (${it.size} tracks); Refresh scans the shares again")
                }
            }
        }
    } catch (_: Exception) {
        null
    }

    /** [at]: when the list was scanned (a list updated with new tags keeps its scan time, so it still expires after a day). */
    private fun saveIndex(ctx: Context, list: List<Track>, at: Long = System.currentTimeMillis()) {
        try {
            val a = JSONArray()
            list.forEach { a.put(trackJson(it)) }
            val f = indexFile(ctx)
            val tmp = java.io.File(f.parentFile, f.name + ".tmp")
            tmp.writeText(JSONObject().put("sig", sharesSig()).put("at", at).put("t", a).toString())
            if (tmp.renameTo(f)) indexAt = at else tmp.delete()
        } catch (_: Exception) {
        }
    }

    /**
     * Downloads the next network track ahead while this one plays (see [MusicCache]): the one the player really goes to next, so
     * with Repeat all the first song when the queue wraps round, and nothing with Repeat one (the same song plays again). Before,
     * Repeat was ignored: Repeat one fetched a song that wasn't going to play, and Repeat all never fetched the first one.
     */
    private fun prefetchNext() {
        try {
            val p = player
            val next: Track? = if (source != Source.LOCAL || p == null || p.repeatMode == Player.REPEAT_MODE_ONE) null else {
                val tl = p.currentTimeline
                val cur = p.currentMediaItemIndex
                if (tl.isEmpty || cur !in 0 until tl.windowCount) null else {
                    val i = tl.getNextWindowIndex(cur, p.repeatMode, p.shuffleModeEnabled)
                    if (i == C.INDEX_UNSET || i == cur) null else queue.getOrNull(i)
                }
            }
            MusicCache.prefetch(next)
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------ playback

    /** Title, artist and album go with each item, so speakers and headphones with a display can show them. */
    private fun itemOf(t: Track): MediaItem = MediaItem.Builder()
        .setUri(t.uri)
        .setMediaId(t.id.toString())
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(t.title)
                .setArtist(t.artist.ifBlank { null })
                .setAlbumTitle(t.album.ifBlank { null })
                .setAlbumArtist(t.albumArtist.ifBlank { null })
                .build()
        )
        .build()

    private fun ensurePlayer(): ExoPlayer {
        player?.let { return it }
        val ctx = appContext ?: throw IllegalStateException("MusicPlayer.init was not called")
        val attrs = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()
        val p = ExoPlayer.Builder(ctx)
            .setMediaSourceFactory(DefaultMediaSourceFactory(MusicDataSourceFactory(ctx)))
            .setAudioAttributes(attrs, true)
            .setHandleAudioBecomingNoisy(true)
            // Network music: fill up to 4 minutes ahead in one go, then leave the network alone
            // until less than 30 s are left (before: a steady trickle for the whole track).
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(30_000, 240_000, 1_500, 3_000).build())
            .build()
        p.addListener(object : Player.Listener {
            // Second line of defence: anything that tries to start during the lock (a tap that
            // slipped through, audio focus coming back) is stopped at once.
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = safely("playWhenReady") {
                if (playWhenReady && !enforceLock(p) && source == Source.LOCAL) SpotifyRemote.pauseFromOtherSource()
                // Sleep timer "end of this track": the player paused itself at the end of the item.
                if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && sleepEndOfTrack) {
                    clearSleep(p)
                    EventLog.log("Music", "Sleep timer: stopped at the end of the track")
                }
                publish()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) = safely("isPlaying") {
                if (isPlaying) {
                    enforceLock(p)
                    errorRun = 0
                } else {
                    saveResume()
                }
                publish()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = safely("transition") {
                publish()
                saveResume()
                prefetchNext()
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) =
                safely("seek") { if (source == Source.LOCAL) _position.value = p.currentPosition.coerceAtLeast(0) }

            // The picture inside a network track, read by the player as it plays: saved as its album art.
            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) = safely("metadata") {
                val t = queue.getOrNull(p.currentMediaItemIndex) ?: return@safely
                val bytes = mediaMetadata.artworkData ?: return@safely
                if (t.isNetwork) scope.launch(Dispatchers.IO) { if (MusicCache.artFromPlayer(t, bytes)) artChanged() }
            }

            override fun onPlaybackStateChanged(playbackState: Int) = safely("state") { publish() }

            override fun onPlayerError(error: PlaybackException) = safely("error") {
                val cause = generateSequence(error.cause) { it.cause }.mapNotNull { it.message }.firstOrNull()
                val net = queue.getOrNull(p.currentMediaItemIndex)?.isNetwork == true
                val msg = if (net) "Can't play this file from the network share" + (cause?.let { ": $it" } ?: ".")
                else "Can't play this file (${error.errorCodeName})."
                EventLog.log("Music", "Playback error: ${error.errorCodeName}" + (cause?.let { " ($it)" } ?: ""))
                // Before, one bad file stopped the whole queue. Now it is skipped, up to 5 in a row
                // (so a share that went away doesn't loop through hundreds of files).
                errorRun++
                if (errorRun < 5 && errorRun < queue.size && p.hasNextMediaItem() && blockedNow() == null) {
                    note("$msg Skipped to the next track.")
                    errorNoteAt = SystemClock.elapsedRealtime()
                    p.seekToNextMediaItem()
                    p.prepare()
                    p.play()
                } else {
                    note(msg)
                }
            }
        })
        player = p
        // Speaker / headphone / car buttons. They go through the same lock checks as the screen: play, skip, and (review MP-2) every
        // kind of seek, so a car or speaker that jumps within or between songs is refused too, not only stopped afterwards by the listener.
        try {
            val guarded = object : ForwardingPlayer(p) {
                override fun play() { if (!refuseIfLocked()) super.play() }
                override fun setPlayWhenReady(playWhenReady: Boolean) {
                    if (!playWhenReady || !refuseIfLocked()) super.setPlayWhenReady(playWhenReady)
                }
                override fun seekToNext() { if (!refuseIfLocked()) super.seekToNext() }
                override fun seekToPrevious() { if (!refuseIfLocked()) super.seekToPrevious() }
                override fun seekToNextMediaItem() { if (!refuseIfLocked()) super.seekToNextMediaItem() }
                override fun seekToPreviousMediaItem() { if (!refuseIfLocked()) super.seekToPreviousMediaItem() }
                override fun seekTo(positionMs: Long) { if (!refuseIfLocked()) super.seekTo(positionMs) }
                override fun seekTo(mediaItemIndex: Int, positionMs: Long) { if (!refuseIfLocked()) super.seekTo(mediaItemIndex, positionMs) }
                override fun seekToDefaultPosition() { if (!refuseIfLocked()) super.seekToDefaultPosition() }
                override fun seekToDefaultPosition(mediaItemIndex: Int) { if (!refuseIfLocked()) super.seekToDefaultPosition(mediaItemIndex) }
                override fun seekBack() { if (!refuseIfLocked()) super.seekBack() }
                override fun seekForward() { if (!refuseIfLocked()) super.seekForward() }
            }
            session = MediaSession.Builder(ctx, guarded).setId("camdeck-music").build()
        } catch (e: Exception) {
            EventLog.log("Music", "Speaker buttons unavailable: ${e.javaClass.simpleName}: ${e.message}")
        }
        return p
    }

    /** Stops [p] if the lock is in effect. Returns true when it stopped (or refused) playback. */
    private fun enforceLock(p: ExoPlayer): Boolean {
        val w = blockedNow() ?: return false
        val wasActive = p.playWhenReady || p.isPlaying
        p.playWhenReady = false          // pause() alone would let focus changes resume it
        if (p.playbackState != Player.STATE_IDLE) p.stop()   // releases the audio entirely; queue and position stay
        _state.value = _state.value.copy(lockUntil = w.end)
        note("Stopped for Shabbos / Yom Tov until " + timeText(w.end))
        if (wasActive) EventLog.log("Music", "Stopped: Shabbos / Yom Tov lock until ${w.end}")
        publish()
        return true
    }

    /**
     * After a file that couldn't be played the player stands still (idle) until it is prepared again. A skip there (Next, Previous)
     * prepares it, so the song skipped to really plays when playback was on; before, the skip only moved to the other song.
     */
    private fun wakeIfIdle(p: ExoPlayer) {
        if (p.playbackState == Player.STATE_IDLE && p.mediaItemCount > 0) p.prepare()
    }

    /** Hands playback over to the app's own player: Zemer, if it was the one playing, is paused. */
    private fun takeOverFromZemer() {
        cancelPendingZemer()
        if (source == Source.ZEMER) {
            ZemerRemote.pause()
            source = Source.LOCAL
        }
    }

    /**
     * Plays [tracks] starting at [start]. [whole] is true for Play all, Shuffle, an album or an artist (the whole list, from its
     * beginning) and false for a song picked in a list (that song, then on through the list). Songs of the Zemer app are played by
     * Zemer, the rest by the app's own player; the first song decides which one plays and the other kind is left out.
     */
    fun playQueue(tracks: List<Track>, start: Int, whole: Boolean = false): Boolean {
        if (tracks.isEmpty()) return false
        if (refuseIfLocked()) return false
        val first = tracks[start.coerceIn(0, tracks.size - 1)]
        if (first.isZemer) return playZemerTracks(tracks.filter { it.isZemer }, first, whole)
        val local = tracks.filter { !it.isZemer }
        val startIn = local.indexOf(first).coerceAtLeast(0)
        return try {
            takeOverFromZemer()
            // A new queue can start without changing playWhenReady; the listener covers resume.
            if (player?.playWhenReady == true) SpotifyRemote.pauseFromOtherSource()
            val p = ensurePlayer()
            // Network tracks keep Wi-Fi awake while the screen is off; tablet tracks only the CPU.
            p.setWakeMode(if (local.any { it.isNetwork }) C.WAKE_MODE_NETWORK else C.WAKE_MODE_LOCAL)
            queue = local
            queueVersion++
            errorRun = 0
            p.shuffleModeEnabled = shufflePref
            p.repeatMode = repeatPref
            p.setMediaItems(local.map(::itemOf), startIn.coerceIn(0, local.size - 1), 0L)
            p.prepare()
            if (sleepAt == 0L) p.volume = 1f
            p.play()
            note("")
            publish()
            saveResume()
            prefetchNext()
            true
        } catch (e: Exception) {
            EventLog.log("Music", "Couldn't start playback: ${e.javaClass.simpleName}: ${e.message}")
            note("Couldn't start playback: ${e.message ?: e.javaClass.simpleName}")
            false
        }
    }

    /** True when [t] can be put in the queue with [enqueue]: a tablet or network song (Zemer keeps its own queue). */
    fun canEnqueue(t: Track): Boolean = !t.isZemer

    /** True when at least one of [tracks] can be put in the queue ([enqueueAll] leaves out the rest). */
    fun canEnqueueAny(tracks: List<Track>): Boolean = tracks.any(::canEnqueue)

    /** True when the queue shown in Up next can be edited (remove, move): the app's own player is the one playing. */
    val queueEditable: Boolean get() = source == Source.LOCAL && player != null && queue.isNotEmpty()

    /** Play next or Add to queue for one song; see [enqueueAll]. */
    fun enqueue(t: Track, next: Boolean): Boolean = enqueueAll(listOf(t), next)

    /**
     * Play next ([next] = true: right after the song playing) or Add to queue (at the end) for [tracks] (a song, an album, a folder),
     * the way other music players do it. The songs go in as one block in their own order, in a single change to the player, so Play
     * next on an album plays the album next from its first song (adding songs one by one would have reversed it). Tablet and network
     * songs only; Zemer songs in [tracks] are left out. When nothing of the app's own is playing (or Zemer is), the songs simply start.
     * With shuffle on, the block is also placed in the play order (next, or last) and plays in its own order ([placeInPlayOrder]).
     * When the queue had already played to its end, or stopped on a file that couldn't be played, the added songs start playing.
     * Returns false when it couldn't (no tablet or network song, or the Shabbos / Yom Tov lock).
     */
    fun enqueueAll(tracks: List<Track>, next: Boolean): Boolean {
        val local = tracks.filter(::canEnqueue)
        if (local.isEmpty()) return false
        if (refuseIfLocked()) return false
        val p = player
        if (source == Source.ZEMER || p == null || queue.isEmpty() || p.mediaItemCount == 0) return playQueue(local, 0, whole = true)
        return try {
            // Nothing will play by itself any more: the queue ended, or stopped on a file that couldn't be played.
            val stopped = p.playbackState == Player.STATE_ENDED || (p.playbackState == Player.STATE_IDLE && p.playerError != null)
            val at = if (next) (p.currentMediaItemIndex + 1).coerceIn(0, queue.size) else queue.size
            p.addMediaItems(at, local.map(::itemOf))
            queue = ArrayList(queue).apply { addAll(at, local) }
            if (p.shuffleModeEnabled) placeInPlayOrder(p, (at until at + local.size).toList(), next)
            queueVersion++
            if (local.any { it.isNetwork }) p.setWakeMode(C.WAKE_MODE_NETWORK)
            if (stopped) {
                cancelPendingZemer()
                errorRun = 0
                p.seekTo(at, 0L)
                if (p.playbackState == Player.STATE_IDLE) p.prepare()
                if (sleepAt == 0L) p.volume = 1f
                p.play()
                note("")
            }
            val what = if (local.size == 1) "\u201C${local[0].title}\u201D" else "${local.size} songs"
            EventLog.log("Music", (if (next) "Play next: " else "Added to the queue: ") + what)
            publish()
            saveResume()
            prefetchNext()
            true
        } catch (e: Exception) {
            EventLog.log("Music", "Couldn't add to the queue: ${e.javaClass.simpleName}: ${e.message}")
            false
        }
    }

    /** Removes the track at queue [index] (from the Up next list). The song playing can't be removed. Not while Zemer plays. */
    fun removeFromQueue(index: Int) = safely("remove") {
        if (source == Source.ZEMER) return@safely
        val p = player ?: return@safely
        if (index !in queue.indices || index == p.currentMediaItemIndex || index >= p.mediaItemCount) return@safely
        p.removeMediaItem(index)
        queue = ArrayList(queue).apply { removeAt(index) }
        queueVersion++
        publish()
        saveResume()
        prefetchNext()
    }

    /**
     * Moves the track at queue [index] (from the Up next list) to play right after the song playing ([toNext]) or last. The song
     * playing can't be moved; not while Zemer plays. Shuffle off: the song moves in the queue itself. Shuffle on: the queue stays as
     * it is and only the play order changes ([placeInPlayOrder]), which is what Up next shows.
     */
    fun moveInQueue(index: Int, toNext: Boolean) = safely("move") {
        if (source == Source.ZEMER) return@safely
        val p = player ?: return@safely
        val cur = p.currentMediaItemIndex
        if (index !in queue.indices || index == cur || index >= p.mediaItemCount) return@safely
        if (p.shuffleModeEnabled) {
            placeInPlayOrder(p, listOf(index), toNext)
        } else {
            // moveMediaItem's target is the place after the move: right after the song playing, or the end.
            val target = if (toNext) (if (index < cur) cur else cur + 1) else queue.size - 1
            if (target == index) return@safely
            p.moveMediaItem(index, target)
            queue = ArrayList(queue).apply { add(target, removeAt(index)) }
        }
        queueVersion++
        publish()
        saveResume()
        prefetchNext()
    }

    /** The queue indexes in the order the player plays them with shuffle on (its shuffle order). */
    private fun shuffledOrder(p: ExoPlayer): List<Int> {
        val tl = p.currentTimeline
        val out = ArrayList<Int>()
        if (tl.isEmpty) return out
        var i = tl.getFirstWindowIndex(true)
        while (i != C.INDEX_UNSET && out.size < tl.windowCount) {
            out += i
            i = tl.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, true)
        }
        return out
    }

    /**
     * With shuffle on: puts the songs at queue [indexes] right after the song playing ([afterCurrent]) or last in the play order, as a
     * block in the order given, keeping the rest of the shuffled order as it was ([QueueOrder.place]). Media3 plays in the shuffle order
     * it is given ([ShuffleOrder.DefaultShuffleOrder] with explicit indexes), so the songs really play there.
     */
    private fun placeInPlayOrder(p: ExoPlayer, indexes: List<Int>, afterCurrent: Boolean) {
        val order = shuffledOrder(p)
        if (order.size != p.mediaItemCount) return
        val placed = QueueOrder.place(order, indexes, p.currentMediaItemIndex, afterCurrent)
        p.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(placed.toIntArray(), System.nanoTime()))
    }

    /**
     * Songs of the Zemer app, as a list of library tracks: a tapped song starts its own album, Play all starts every album in turn. Zemer
     * queues a whole container (an artist's search has every album in it), so the songs of the list that was played are handed on too:
     * once Zemer has built the queue, the songs that are not in the list are removed, and an album plays as that album.
     */
    private fun playZemerTracks(list: List<Track>, first: Track, whole: Boolean): Boolean {
        val items = list.map { ZemerPlan.Item(it.zemer, it.folder, it.trackNo) }
        val tapped = ZemerPlan.Item(first.zemer, first.folder, first.trackNo)
        val ids = ZemerPlan.starts(items, tapped, whole, shufflePref)
        val allowed = ids.associate { ZemerPlan.container(it) to ZemerPlan.allowedIn(items, it) }
        val shuffle = shufflePref
        val repeat = repeatPref
        return startZemer { ZemerRemote.playChain(ids, shuffle, repeat, allowed) }
    }

    private var pendingZemerJob: Job? = null

    private fun cancelPendingZemer() {
        pendingZemerJob?.cancel()
        pendingZemerJob = null
    }

    /**
     * Starts something on Zemer. When Zemer isn't connected yet (just after the tablet started, or Zemer was closed), it is connected
     * first and the start is carried out as soon as it answers, so the first tap isn't lost.
     */
    private fun startZemer(start: () -> String?): Boolean {
        cancelPendingZemer()
        if (ZemerRemote.state.value.link == ZemerRemote.Link.CONNECTED) return afterZemerStart(start())
        appContext?.let { ZemerRemote.ensureConnected(it) }
        note("Connecting to Zemer\u2026")
        pendingZemerJob = scope.launch {
            val s = withTimeoutOrNull(20_000L) {
                ZemerRemote.state.first {
                    it.link == ZemerRemote.Link.CONNECTED || it.link == ZemerRemote.Link.FAILED ||
                        it.link == ZemerRemote.Link.NOT_INSTALLED || it.link == ZemerRemote.Link.OFF
                }
            }
            if (!isActive) return@launch
            pendingZemerJob = null
            if (s != null && s.link == ZemerRemote.Link.CONNECTED) afterZemerStart(start())
            else note(s?.message?.ifBlank { null } ?: "Zemer didn't connect. Open the Zemer app once, then try again.")
        }
        return true
    }

    /**
     * After Zemer was told to play: whatever the app's own player was playing is paused, and Zemer becomes the source. A sleep timer
     * set to "end of this track" is turned off: Zemer can't do it, and before, the strip kept saying "Stops after this track" while
     * Zemer played on.
     */
    private fun afterZemerStart(msg: String?): Boolean {
        if (msg != null) {
            if (source == Source.ZEMER) ZemerRemote.setNotice(msg) else note(msg)
            return false
        }
        player?.let { if (it.playWhenReady || it.isPlaying) it.pause() }
        if (sleepEndOfTrack) {
            sleepEndOfTrack = false
            sleepStage = 0
            player?.pauseAtEndOfMediaItems = false
            EventLog.log("Music", "Sleep timer: \"end of this track\" turned off (Zemer is playing)")
        }
        source = Source.ZEMER
        note("")
        publishZemer()
        return true
    }

    /**
     * Starts a Zemer song, album or playlist by its Zemer id, from the PIN-protected Zemer tab. Returns a message when it couldn't
     * (Shabbos, not connected), else null. During the Shabbos / Yom Tov lock nothing is sent to Zemer at all and the lock message is
     * returned (review MP-1: the lock was checked but its answer ignored, and the request went on to Zemer, which refused it itself).
     * When Zemer isn't connected yet, the start happens a moment later ([startZemer]) and null means "asked"; the music screen shows
     * "Connecting to Zemer\u2026" and then any problem.
     */
    fun playZemerMedia(mediaId: String): String? {
        if (refuseIfLocked()) return _state.value.message.ifBlank { "Music is off for Shabbos / Yom Tov." }
        var result: String? = null
        val shuffle = shufflePref
        val repeat = repeatPref
        startZemer { ZemerRemote.play(mediaId, shuffle, repeat).also { result = it } }
        return result
    }

    private fun zemerAct(msg: String?) {
        if (msg != null) ZemerRemote.setNotice(msg)
        publishZemer()
    }

    /** Called on the main thread when Spotify starts; keep the local queue and position. */
    fun pauseForOtherSource() = safely("pause for other source") {
        cancelPendingZemer()
        player?.pause()
        publish()
    }

    /**
     * Called on the main thread when a video's sound is switched on: whatever music is playing is paused (the app's own player,
     * Zemer, or Spotify), because the video does not take audio focus. Nothing is started again when the video is muted.
     */
    fun pauseForVideoSound() = safely("pause for video sound") {
        cancelPendingZemer()
        if (source == Source.ZEMER) ZemerRemote.pause()
        player?.pause()
        SpotifyRemote.pauseFromOtherSource()
        publish()
    }

    fun toggle() = safely("toggle") {
        if (source == Source.ZEMER) {
            cancelPendingZemer()
            zemerAct(ZemerRemote.toggle())
            return@safely
        }
        val p = player ?: return@safely
        if (p.playWhenReady) {
            cancelPendingZemer()
            p.pause()
            publish()
            return@safely
        }
        if (refuseIfLocked()) return@safely
        cancelPendingZemer()
        if (p.playbackState == Player.STATE_ENDED) p.seekTo(0, 0L)
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        if (sleepAt == 0L) p.volume = 1f
        p.play()
        note("")
    }

    fun next() = safely("next") {
        if (source == Source.ZEMER) {
            zemerAct(ZemerRemote.next())
            return@safely
        }
        if (refuseIfLocked()) return@safely
        val p = player ?: return@safely
        if (p.hasNextMediaItem()) {
            p.seekToNextMediaItem()
            wakeIfIdle(p)
        }
        publish()
    }

    fun previous() = safely("previous") {
        if (source == Source.ZEMER) {
            zemerAct(ZemerRemote.previous())
            return@safely
        }
        if (refuseIfLocked()) return@safely
        val p = player ?: return@safely
        p.seekToPrevious()
        wakeIfIdle(p)
        publish()
    }

    fun seekTo(ms: Long) = safely("seek") {
        if (source == Source.ZEMER) {
            zemerAct(ZemerRemote.seekTo(ms))
            return@safely
        }
        if (refuseIfLocked()) return@safely
        player?.seekTo(ms.coerceAtLeast(0))
        publish()
    }

    /** Plays the track at [index] in the queue (from the Up next list). */
    fun jumpTo(index: Int) = safely("jump") {
        if (source == Source.ZEMER) {
            cancelPendingZemer()
            zemerAct(ZemerRemote.jumpTo(index))
            return@safely
        }
        if (refuseIfLocked()) return@safely
        val p = player ?: return@safely
        if (index !in queue.indices) return@safely
        cancelPendingZemer()
        p.seekTo(index, 0L)
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        p.play()
        note("")
        publish()
    }

    /** True while Zemer is the one playing (its Up next can't be edited from here). */
    val zemerIsSource: Boolean get() = source == Source.ZEMER

    /** A song of Zemer's own queue as a track: the library's own track when it is one of the approved songs. */
    private fun zemerTrack(z: ZemerItem): Track =
        ZemerLibrary.byId(ZemerPlan.songId(z.id)) ?: Track(
            id = ZemerIds.hash("queue|" + ZemerPlan.songId(z.id)), title = z.title.ifBlank { "Untitled" }, artist = z.subtitle,
            album = z.album, albumId = 0L, durationMs = 0L, zemer = z.id.ifBlank { "queue" }, artUrl = z.iconUri,
        )

    /** What plays after the current track, in play order (shuffle included), with each one's queue index. */
    fun upNext(max: Int = 200): List<Pair<Int, Track>> {
        if (source == Source.ZEMER) return ZemerRemote.queueAhead(max).map { (i, z) -> i to zemerTrack(z) }
        val p = player ?: return emptyList()
        val tl = p.currentTimeline
        if (tl.isEmpty) return emptyList()
        val out = ArrayList<Pair<Int, Track>>()
        var i = p.currentMediaItemIndex
        val seen = HashSet<Int>()
        while (out.size < max) {
            i = tl.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, p.shuffleModeEnabled)
            if (i == C.INDEX_UNSET || !seen.add(i)) break
            queue.getOrNull(i)?.let { out += i to it }
        }
        return out
    }

    fun setShuffle(on: Boolean) = safely("shuffle") {
        shufflePref = on
        if (source == Source.ZEMER) {
            ZemerRemote.setShuffle(on)
            publishZemer()
            return@safely
        }
        if (appContext == null) return@safely
        val p = ensurePlayer()
        if (p.shuffleModeEnabled == on) return@safely
        p.shuffleModeEnabled = on
        publish()
        saveResume()
        prefetchNext()   // the next track depends on the play order
    }

    fun cycleRepeat() = safely("repeat") {
        if (source == Source.ZEMER) {
            val next = when (ZemerRemote.state.value.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
            repeatPref = next
            ZemerRemote.setRepeat(next)
            publishZemer()
            return@safely
        }
        if (appContext == null) return@safely
        val p = ensurePlayer()
        p.repeatMode = when (p.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        repeatPref = p.repeatMode
        publish()
        saveResume()
        prefetchNext()   // the next track depends on repeat too
    }

    // ------------------------------------------------------------ sleep timer

    /** Off \u2192 15 \u2192 30 \u2192 60 \u2192 90 min \u2192 end of this track \u2192 off. ("End of this track" is skipped while Zemer plays.) */
    fun cycleSleep() = safely("sleep") {
        val p = player
        var next = (sleepStage + 1) % (SLEEP_STEPS.size + 1)
        if (source == Source.ZEMER && next == SLEEP_STEPS.size) next = 0
        sleepStage = next
        val minutes = if (sleepStage == 0) 0 else SLEEP_STEPS[sleepStage - 1]
        sleepEndOfTrack = minutes < 0
        sleepAt = if (minutes > 0) SystemClock.elapsedRealtime() + minutes * 60_000L else 0L
        p?.pauseAtEndOfMediaItems = sleepEndOfTrack
        p?.volume = 1f
        EventLog.log("Music", "Sleep timer: " + sleepText().ifBlank { "off" })
        publish()
    }

    private fun clearSleep(p: ExoPlayer) {
        sleepAt = 0L
        sleepEndOfTrack = false
        sleepStage = 0
        p.pauseAtEndOfMediaItems = false
        p.volume = 1f
    }

    private fun sleepText(): String = when {
        sleepEndOfTrack -> "Stops after this track"
        sleepAt > 0 -> "Stops in ${((sleepAt - SystemClock.elapsedRealtime()).coerceAtLeast(0) + 59_999) / 60_000} min"
        else -> ""
    }

    /** Fades out over the last 10 seconds, then pauses. */
    private fun tickSleep(p: ExoPlayer) {
        if (sleepAt == 0L) return
        val left = sleepAt - SystemClock.elapsedRealtime()
        if (left <= 0) {
            p.pause()
            clearSleep(p)
            EventLog.log("Music", "Sleep timer: stopped")
            publish()
        } else if (left < 10_000 && p.isPlaying) {
            p.volume = (left / 10_000f).coerceIn(0f, 1f)
        }
    }

    /**
     * The sleep timer while Zemer plays: Zemer has no volume to fade from here, so it just pauses when the time is up. The app's own
     * player gets its full volume back (a fade it had started before Zemer took over would otherwise stay).
     */
    private fun tickSleepZemer() {
        if (sleepAt == 0L || SystemClock.elapsedRealtime() < sleepAt) return
        ZemerRemote.pause()
        sleepAt = 0L
        sleepEndOfTrack = false
        sleepStage = 0
        player?.volume = 1f
        EventLog.log("Music", "Sleep timer: stopped Zemer")
        publishZemer()
    }

    // ------------------------------------------------------------ carry on after a restart

    private fun trackJson(t: Track): JSONObject = JSONObject()
        .put("id", t.id).put("t", t.title).put("a", t.artist).put("al", t.album).put("ai", t.albumId)
        .put("d", t.durationMs).put("r", t.remote).put("f", t.folder).put("n", t.trackNo).put("aa", t.albumArtist).put("fn", t.file)

    /**
     * Saves where the music is. Two entries:
     *  - [RESUME_KEY]: up to 400 tracks of the queue around the current one. Written only when the
     *    queue changes, or when playback moves outside the part that was written.
     *  - [POS_KEY]: the track, position, shuffle and repeat: a few bytes, written every 15 s while
     *    playing, on pause and on every track change.
     * Before, all 400 tracks were turned into text and written every 15 seconds. Both writes now
     * happen on a background thread, in order. Nothing is saved while Zemer is the source (Zemer keeps its own queue).
     * The shuffled play order isn't saved: after a restart, shuffle starts a new order.
     */
    private fun saveResume() {
        if (source == Source.ZEMER) return
        val p = player ?: return
        val q = queue
        if (q.isEmpty() || !Prefs.ready) return
        try {
            val idx = p.currentMediaItemIndex.coerceIn(0, q.size - 1)
            val pos = p.currentPosition.coerceAtLeast(0)
            val sh = p.shuffleModeEnabled
            val rp = p.repeatMode
            val id = q[idx].id
            if (savedQueue !== q || idx < savedFrom || idx >= savedFrom + savedSize) {
                val from = (idx - 200).coerceAtLeast(0)
                val part = ArrayList(q.subList(from, minOf(q.size, from + 400)))
                savedQueue = q
                savedFrom = from
                savedSize = part.size
                saver.execute {
                    try {
                        val a = JSONArray()
                        part.forEach { a.put(trackJson(it)) }
                        val o = JSONObject().put("q", a).put("from", from).put("i", idx - from).put("pos", pos)
                            .put("sh", sh).put("rp", rp)
                        Prefs.putCache(RESUME_KEY, o.toString())
                    } catch (e: Exception) {
                        EventLog.log("Music", "Couldn't save the queue: ${e.javaClass.simpleName}")
                    }
                }
            }
            val small = JSONObject().put("i", idx).put("id", id).put("pos", pos).put("sh", sh).put("rp", rp).toString()
            saver.execute {
                try { Prefs.putCache(POS_KEY, small) } catch (_: Exception) {}
            }
        } catch (e: Exception) {
            EventLog.log("Music", "Couldn't save the queue: ${e.javaClass.simpleName}")
        }
    }

    /** After a restart: the last queue, at the same track and position, paused. */
    private fun restore() {
        if (player != null || !Prefs.ready) return
        val raw = Prefs.getCache(RESUME_KEY) ?: return
        val o = JSONObject(raw)
        val a = o.optJSONArray("q") ?: return
        val list = (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let(::trackOf) }
        if (list.isEmpty()) return
        val from = o.optInt("from", 0)
        var idx = o.optInt("i").coerceIn(0, list.size - 1)
        var pos = o.optLong("pos").coerceAtLeast(0)
        var sh = o.optBoolean("sh")
        var rp = o.optInt("rp")
        // The newer, smaller position entry, when it belongs to this queue.
        try {
            Prefs.getCache(POS_KEY)?.let { r ->
                val q = JSONObject(r)
                val li = q.optInt("i", -1) - from
                if (li in list.indices && list[li].id == q.optLong("id")) {
                    idx = li
                    pos = q.optLong("pos").coerceAtLeast(0)
                    sh = q.optBoolean("sh")
                    rp = q.optInt("rp")
                }
            }
        } catch (_: Exception) {
        }
        val p = ensurePlayer()
        queue = list
        queueVersion++
        savedQueue = null   // the restored queue starts at 0: the next save writes it again once
        p.setWakeMode(if (list.any { it.isNetwork }) C.WAKE_MODE_NETWORK else C.WAKE_MODE_LOCAL)
        p.setMediaItems(list.map(::itemOf), idx, pos)
        p.shuffleModeEnabled = sh
        p.repeatMode = rp.coerceIn(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ALL)
        shufflePref = p.shuffleModeEnabled
        repeatPref = p.repeatMode
        publish()
        EventLog.log("Music", "Restored the last queue (${list.size} tracks), paused at \u201C${list[idx].title}\u201D")
    }

    // ------------------------------------------------------------ state

    private fun refuseIfLocked(): Boolean {
        val w = blockedNow() ?: return false
        _state.value = _state.value.copy(lockUntil = w.end)
        note("Music is off for Shabbos / Yom Tov until " + timeText(w.end))
        return true
    }

    private fun note(msg: String) {
        if (_state.value.message != msg) _state.value = _state.value.copy(message = msg)
    }

    /** Publishes when the lock starts and ends; clears the "stopped for Shabbos" note afterwards. */
    private fun updateLock(): ShabbosGuard.Window? {
        val w = blockedNow()
        val cur = _state.value
        val until = w?.end
        if (cur.lockUntil != until) {
            val msg = if (until == null && cur.lockUntil != null) "" else cur.message
            _state.value = cur.copy(lockUntil = until, message = msg)
        }
        return w
    }

    private fun timeText(t: LocalDateTime): String {
        val pattern = if (Prefs.current.use24h) "HH:mm" else "h:mm a"
        val time = t.format(DateTimeFormatter.ofPattern(pattern, Locale.US))
        val today = LocalDate.now()
        return when (t.toLocalDate()) {
            today -> time
            today.plusDays(1) -> "tomorrow $time"
            else -> t.format(DateTimeFormatter.ofPattern("EEE ", Locale.US)) + time
        }
    }

    private fun durationOf(p: ExoPlayer, t: Track?): Long {
        val d = p.duration
        return if (d == C.TIME_UNSET || d < 0) (t?.durationMs ?: 0L) else d
    }

    private fun publish() {
        if (source == Source.ZEMER) {
            publishZemer()
            return
        }
        val p = player ?: return
        val t = queue.getOrNull(p.currentMediaItemIndex)
        val dur = durationOf(p, t)
        val pos = p.currentPosition.coerceIn(0L, if (dur > 0) dur else Long.MAX_VALUE)
        _position.value = pos
        _state.value = _state.value.copy(
            current = t,
            playing = p.isPlaying,
            positionMs = pos,
            durationMs = dur,
            shuffle = p.shuffleModeEnabled,
            repeat = when (p.repeatMode) {
                Player.REPEAT_MODE_ALL -> Repeat.ALL
                Player.REPEAT_MODE_ONE -> Repeat.ONE
                else -> Repeat.OFF
            },
            sleepText = sleepText(),
            queueSize = queue.size,
            queueVersion = queueVersion,
        )
    }

    /** The same state, from what the Zemer app reports: the song (the library's own track when it is one of them), play/pause, length, shuffle, repeat. */
    private fun publishZemer() {
        val z = ZemerRemote.state.value
        val cur: Track? = if (z.title.isBlank()) null else ZemerLibrary.match(z.songId, z.title, z.artist) ?: Track(
            id = ZemerIds.hash("now|" + z.songId + "|" + z.title), title = z.title, artist = z.artist, album = z.album, albumId = 0L,
            durationMs = 0L, zemer = z.songId.ifBlank { "now" }, artUrl = z.art,
        )
        val dur = ZemerRemote.durationMs()
        val pos = ZemerRemote.positionMs().coerceIn(0L, if (dur > 0) dur else Long.MAX_VALUE)
        _position.value = pos
        _state.value = _state.value.copy(
            current = cur,
            playing = z.playing,
            positionMs = pos,
            durationMs = dur,
            shuffle = z.shuffle,
            repeat = when (z.repeatMode) {
                Player.REPEAT_MODE_ALL -> Repeat.ALL
                Player.REPEAT_MODE_ONE -> Repeat.ONE
                else -> Repeat.OFF
            },
            message = z.notice,
            lockUntil = blockedNow()?.end,
            sleepText = sleepText(),
            queueSize = ZemerRemote.queueSize(),
        )
    }

    /** Moves the progress bar: only when the second shown changes. */
    private fun tickPosition(p: ExoPlayer) {
        val dur = durationOf(p, queue.getOrNull(p.currentMediaItemIndex))
        val pos = p.currentPosition.coerceIn(0L, if (dur > 0) dur else Long.MAX_VALUE)
        if (pos / 1000 != _position.value / 1000) _position.value = pos
        // A duration that only became known while playing (some network files).
        if (dur != _state.value.durationMs) publish()
    }

    /**
     * Twice a second while music plays or is about to (5 s otherwise): enforces the lock, moves
     * the progress bar, runs the sleep timer and saves the position every 15 s.
     * Each pass is wrapped: one bad pass is logged and the loop carries on.
     */
    private suspend fun guardLoop() {
        var lastSave = 0L
        while (true) {
            var active = false
            safely("loop") {
                val w = updateLock()
                if (source == Source.ZEMER) {
                    // Zemer makes the sound; Zemer's own gate and the Shabbos stop are in ZemerRemote. Here: the progress bar and the timer.
                    active = ZemerRemote.state.value.playing
                    tickSleepZemer()
                    val dur = ZemerRemote.durationMs()
                    val pos = ZemerRemote.positionMs().coerceIn(0L, if (dur > 0) dur else Long.MAX_VALUE)
                    if (pos / 1000 != _position.value / 1000) _position.value = pos
                    if (dur != _state.value.durationMs || sleepText() != _state.value.sleepText) publishZemer()
                } else {
                    val p = player
                    if (p != null) {
                        active = p.playWhenReady || p.isPlaying
                        if (w != null && active) enforceLock(p)
                        tickSleep(p)
                        if (p.isPlaying) {
                            tickPosition(p)
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastSave > 15_000) {
                                lastSave = now
                                saveResume()
                            }
                            // A "skipped a file" note goes away once the next track has played a while.
                            if (errorNoteAt > 0 && now - errorNoteAt > 15_000) {
                                errorNoteAt = 0
                                if (_state.value.message.startsWith("Can't play")) note("")
                            }
                        }
                        // "Stops in N min" only changes once a minute.
                        if (sleepText() != _state.value.sleepText) publish()
                    }
                }
            }
            delay(
                when {
                    active -> 500L
                    sleepAt > 0 -> 2_000L
                    else -> 5_000L
                }
            )
        }
    }

    /**
     * Keeps Hebcal's candle-lighting / havdalah times loaded for this month, next month, and
     * (early in the month) last month, so Yom Tov is known even when the calendar card is hidden.
     * Its own loop, so a slow server can't hold up the lock above; it waits for the cameras to
     * settle first like the rest of CamDeck's downloads.
     */
    private suspend fun hebcalLoop() {
        while (true) {
            NetBudget.awaitQuiet()
            val ym = YearMonth.now()
            val months = if (LocalDate.now().dayOfMonth <= 3) listOf(ym.minusMonths(1), ym, ym.plusMonths(1)) else listOf(ym, ym.plusMonths(1))
            for (m in months) {
                try {
                    withContext(Dispatchers.IO) { HebcalMonth.load(m, Prefs.current) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
            delay(3600_000L)
        }
    }
}
