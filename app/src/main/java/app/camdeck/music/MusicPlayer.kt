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
import androidx.media3.session.MediaSession
import app.camdeck.data.ExtraPrefs
import app.camdeck.data.Prefs
import app.camdeck.info.HebcalMonth
import app.camdeck.util.EventLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Music saved on the tablet or on a network share ([NetShares]), played with Media3 ExoPlayer.
 * One player for the whole app. Audio focus is handled, and playback pauses when a Bluetooth
 * speaker or headphones disconnect.
 *
 * Shabbos / Yom Tov lock ([ShabbosGuard]):
 *  - while it is in effect nothing can start, skip, or seek: every control refuses (on screen,
 *    and the play / skip buttons on Bluetooth speakers and headphones), and the screen disables
 *    them using [State.lockUntil];
 *  - anything playing when it begins is STOPPED (not just paused) within half a second, and
 *    playback can't resume by itself afterwards (for example when audio focus comes back);
 *  - the queue and the position are kept, so after Shabbos one tap carries on where it stopped.
 *
 * Also:
 *  - a file that can't be played is skipped (up to 5 in a row) instead of stopping the queue;
 *  - the queue and position are saved, so after a restart the tile shows the last track, paused,
 *    and one tap carries on;
 *  - speaker / headphone buttons (play, pause, next, previous) work through a media session,
 *    and speakers with a display show the title;
 *  - sleep timer: stops after 15-90 minutes (fading out over the last 10 seconds) or at the end
 *    of the track.
 *
 * Crash safety: everything the player does in the background (the half-second loop, player
 * callbacks) is wrapped, so an unexpected error is written to Settings → Diagnostics instead of
 * closing the app. If the Shabbos check itself ever fails, it locks on Friday and Saturday.
 */
object MusicPlayer {
    data class Track(
        val id: Long,
        val title: String,
        val artist: String,
        val album: String,
        val albumId: Long,
        val durationMs: Long,
        /** smb://… address for a network-share track; empty for music saved on the tablet. */
        val remote: String = "",
        /** Folder for the browser, "/"-separated, e.g. "This tablet/Music/Nigunim". */
        val folder: String = "",
    ) {
        val isNetwork: Boolean get() = remote.isNotEmpty()
        val uri: Uri
            get() = if (isNetwork) Uri.parse(remote)
            else ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
    }

    enum class Repeat(val label: String) { OFF("Repeat: off"), ALL("Repeat: all"), ONE("Repeat: one") }

    data class State(
        val current: Track? = null,
        val playing: Boolean = false,
        val positionMs: Long = 0,
        val durationMs: Long = 0,
        val shuffle: Boolean = false,
        val repeat: Repeat = Repeat.OFF,
        val message: String = "",
        /** Non-null while music is locked for Shabbos / Yom Tov: when the lock ends. */
        val lockUntil: LocalDateTime? = null,
        /** "Stops in 23 min" / "Stops after this track", or empty when the sleep timer is off. */
        val sleepText: String = "",
        /** Tracks in the queue; changes when a new queue starts (the Up next list follows it). */
        val queueSize: Int = 0,
    )

    const val TABLET_ROOT = "This tablet"
    private const val RESUME_KEY = "music_resume"

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private val _library = MutableStateFlow<List<Track>>(emptyList())
    val library: StateFlow<List<Track>> = _library
    private val _libraryStatus = MutableStateFlow("")
    val libraryStatus: StateFlow<String> = _libraryStatus
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private var queue: List<Track> = emptyList()
    private var player: ExoPlayer? = null
    private var session: MediaSession? = null
    private var appContext: Context? = null
    private val errors = CoroutineExceptionHandler { _, e ->
        EventLog.log("Music", "Background error: ${e.javaClass.simpleName}: ${e.message}")
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + errors)
    private var loopStarted = false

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
            safely("start") { updateLock() }
            safely("restore") { restore() }
            scope.launch { guardLoop() }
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

    /** "Music/Nigunim/" or "/storage/emulated/0/Music/Nigunim/x.mp3" → "This tablet/Music/Nigunim". */
    private fun localFolder(raw: String?, isData: Boolean): String {
        var p = raw.orEmpty()
        if (isData) {
            p = p.substringBeforeLast('/', "")
            p = p.replace(Regex("^/storage/emulated/\\d+/?"), "").replace(Regex("^/storage/[^/]+/?"), "SD card/")
        }
        p = p.trim('/')
        return if (p.isEmpty()) TABLET_ROOT else "$TABLET_ROOT/$p"
    }

    private suspend fun loadLocal(ctx: Context): Pair<List<Track>, String?> = withContext(Dispatchers.IO) {
        val out = ArrayList<Track>()
        // Everything 20 seconds or longer that isn't a ringtone, alarm or notification (so shiurim show too).
        val folderCol = if (Build.VERSION.SDK_INT >= 29) "relative_path" else "_data"
        val proj = arrayOf("_id", "title", "artist", "album", "album_id", "duration", folderCol)
        val sel = "duration >= 20000 AND is_ringtone = 0 AND is_notification = 0 AND is_alarm = 0"
        try {
            ctx.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, proj, sel, null, "title COLLATE NOCASE ASC")?.use { c ->
                while (c.moveToNext()) {
                    val artist = (c.getString(2) ?: "").let { if (it == "<unknown>") "" else it }
                    out += Track(
                        id = c.getLong(0),
                        title = (c.getString(1) ?: "").ifBlank { "Untitled" },
                        artist = artist,
                        album = c.getString(3) ?: "",
                        albumId = c.getLong(4),
                        durationMs = c.getLong(5),
                        folder = localFolder(c.getString(6), folderCol == "_data"),
                    )
                }
            }
            out to null
        } catch (e: Exception) {
            out to (e.message ?: e.javaClass.simpleName)
        }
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
            val list = (local + network).distinctBy { it.id }.sortedBy { it.title.lowercase() }
            _library.value = list
            val problems = listOfNotNull(err?.let { "Couldn't read the tablet's music: $it" }, NetShares.status.value.ifBlank { null })
            _libraryStatus.value = when {
                problems.isNotEmpty() -> problems.joinToString("\n")
                list.isEmpty() -> "No music found."
                else -> ""
            }
            EventLog.log("Music", "Library: ${local.size} on the tablet, ${network.size} on network shares")
        } finally {
            _loading.value = false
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
     * Network tracks: art saved by [MusicCache] (from the file itself, or a cover.jpg / folder.jpg
     * in its folder, looked up on the share once in the background). Cached; read off the main thread.
     */
    suspend fun art(ctx: Context, t: Track, px: Int): Bitmap? {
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
                    val u = ContentUris.withAppendedId(Uri.parse("content://media/external/audio/albumart"), t.albumId)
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

    private fun sharesSig(): String =
        NetShares.shares.value.sortedBy { it.id }.joinToString("|") { "${it.id}:${it.host}:${it.share}:${it.folder}" }

    private fun indexFile(ctx: Context) = java.io.File(ctx.filesDir, "music_network_index.json")

    private fun trackOf(j: JSONObject) = Track(
        id = j.optLong("id"), title = j.optString("t").ifBlank { "Untitled" }, artist = j.optString("a"),
        album = j.optString("al"), albumId = j.optLong("ai"), durationMs = j.optLong("d"),
        remote = j.optString("r"), folder = j.optString("f"),
    )

    /** The saved network list, or null when there is none, the shares changed, or it is a day old. */
    private fun loadIndex(ctx: Context): List<Track>? = try {
        NetShares.load()
        val f = indexFile(ctx)
        if (!f.exists() || NetShares.shares.value.isEmpty()) null else {
            val o = JSONObject(f.readText())
            if (o.optString("sig") != sharesSig() || System.currentTimeMillis() - o.optLong("at") > INDEX_MAX_AGE) null
            else {
                val a = o.getJSONArray("t")
                (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::trackOf) }.also {
                    EventLog.log("Music", "Network music list loaded from the tablet (${it.size} tracks); Refresh scans the shares again")
                }
            }
        }
    } catch (_: Exception) {
        null
    }

    private fun saveIndex(ctx: Context, list: List<Track>) {
        try {
            val a = JSONArray()
            list.forEach { a.put(trackJson(it)) }
            val f = indexFile(ctx)
            val tmp = java.io.File(f.parentFile, f.name + ".tmp")
            tmp.writeText(JSONObject().put("sig", sharesSig()).put("at", System.currentTimeMillis()).put("t", a).toString())
            if (!tmp.renameTo(f)) tmp.delete()
        } catch (_: Exception) {
        }
    }

    /** Downloads the next network track ahead while this one plays (see [MusicCache]). */
    private fun prefetchNext() {
        try {
            MusicCache.prefetch(upNext(1).firstOrNull()?.second)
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
                if (playWhenReady) enforceLock(p)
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
        // Speaker / headphone / car buttons. They go through the same lock checks as the screen.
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

    fun playQueue(tracks: List<Track>, start: Int): Boolean {
        if (tracks.isEmpty()) return false
        if (refuseIfLocked()) return false
        return try {
            val p = ensurePlayer()
            // Network tracks keep Wi-Fi awake while the screen is off; tablet tracks only the CPU.
            p.setWakeMode(if (tracks.any { it.isNetwork }) C.WAKE_MODE_NETWORK else C.WAKE_MODE_LOCAL)
            queue = tracks
            errorRun = 0
            p.setMediaItems(tracks.map(::itemOf), start.coerceIn(0, tracks.size - 1), 0L)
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

    fun toggle() = safely("toggle") {
        val p = player ?: return@safely
        if (p.playWhenReady) {
            p.pause()
            publish()
            return@safely
        }
        if (refuseIfLocked()) return@safely
        if (p.playbackState == Player.STATE_ENDED) p.seekTo(0, 0L)
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        if (sleepAt == 0L) p.volume = 1f
        p.play()
        note("")
    }

    fun next() = safely("next") {
        if (refuseIfLocked()) return@safely
        val p = player ?: return@safely
        if (p.hasNextMediaItem()) p.seekToNextMediaItem()
        publish()
    }

    fun previous() = safely("previous") {
        if (refuseIfLocked()) return@safely
        player?.seekToPrevious()
        publish()
    }

    fun seekTo(ms: Long) = safely("seek") {
        if (refuseIfLocked()) return@safely
        player?.seekTo(ms.coerceAtLeast(0))
        publish()
    }

    /** Plays the track at [index] in the queue (from the Up next list). */
    fun jumpTo(index: Int) = safely("jump") {
        if (refuseIfLocked()) return@safely
        val p = player ?: return@safely
        if (index !in queue.indices) return@safely
        p.seekTo(index, 0L)
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        p.play()
        note("")
        publish()
    }

    /** What plays after the current track, in play order (shuffle included), with each one's queue index. */
    fun upNext(max: Int = 200): List<Pair<Int, Track>> {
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
        if (appContext == null) return@safely
        ensurePlayer().shuffleModeEnabled = on
        publish()
    }

    fun cycleRepeat() = safely("repeat") {
        if (appContext == null) return@safely
        val p = ensurePlayer()
        p.repeatMode = when (p.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        publish()
    }

    // ------------------------------------------------------------ sleep timer

    /** Off → 15 → 30 → 60 → 90 min → end of this track → off. */
    fun cycleSleep() = safely("sleep") {
        val p = player ?: return@safely
        sleepStage = (sleepStage + 1) % (SLEEP_STEPS.size + 1)
        val minutes = if (sleepStage == 0) 0 else SLEEP_STEPS[sleepStage - 1]
        sleepEndOfTrack = minutes < 0
        sleepAt = if (minutes > 0) SystemClock.elapsedRealtime() + minutes * 60_000L else 0L
        p.pauseAtEndOfMediaItems = sleepEndOfTrack
        p.volume = 1f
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

    // ------------------------------------------------------------ carry on after a restart

    private fun trackJson(t: Track): JSONObject = JSONObject()
        .put("id", t.id).put("t", t.title).put("a", t.artist).put("al", t.album).put("ai", t.albumId)
        .put("d", t.durationMs).put("r", t.remote).put("f", t.folder)

    /** Saves the queue (up to 400 tracks around the current one), the track and the position. */
    private fun saveResume() {
        val p = player ?: return
        if (queue.isEmpty() || !Prefs.ready) return
        try {
            val idx = p.currentMediaItemIndex.coerceIn(0, queue.size - 1)
            val from = (idx - 200).coerceAtLeast(0)
            val part = queue.subList(from, minOf(queue.size, from + 400))
            val a = JSONArray()
            part.forEach { a.put(trackJson(it)) }
            val o = JSONObject().put("q", a).put("i", idx - from).put("pos", p.currentPosition.coerceAtLeast(0))
                .put("sh", p.shuffleModeEnabled).put("rp", p.repeatMode)
            Prefs.putCache(RESUME_KEY, o.toString())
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
        val list = (0 until a.length()).mapNotNull { i ->
            a.optJSONObject(i)?.let { j ->
                Track(
                    id = j.optLong("id"), title = j.optString("t").ifBlank { "Untitled" }, artist = j.optString("a"),
                    album = j.optString("al"), albumId = j.optLong("ai"), durationMs = j.optLong("d"),
                    remote = j.optString("r"), folder = j.optString("f"),
                )
            }
        }
        if (list.isEmpty()) return
        val idx = o.optInt("i").coerceIn(0, list.size - 1)
        val p = ensurePlayer()
        queue = list
        p.setWakeMode(if (list.any { it.isNetwork }) C.WAKE_MODE_NETWORK else C.WAKE_MODE_LOCAL)
        p.setMediaItems(list.map(::itemOf), idx, o.optLong("pos").coerceAtLeast(0))
        p.shuffleModeEnabled = o.optBoolean("sh")
        p.repeatMode = o.optInt("rp").coerceIn(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ALL)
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
        _state.value = _state.value.copy(message = msg)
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

    private fun publish() {
        val p = player ?: return
        val t = queue.getOrNull(p.currentMediaItemIndex)
        val d = p.duration
        val dur = if (d == C.TIME_UNSET || d < 0) (t?.durationMs ?: 0L) else d
        _state.value = _state.value.copy(
            current = t,
            playing = p.isPlaying,
            positionMs = p.currentPosition.coerceIn(0L, if (dur > 0) dur else Long.MAX_VALUE),
            durationMs = dur,
            shuffle = p.shuffleModeEnabled,
            repeat = when (p.repeatMode) {
                Player.REPEAT_MODE_ALL -> Repeat.ALL
                Player.REPEAT_MODE_ONE -> Repeat.ONE
                else -> Repeat.OFF
            },
            sleepText = sleepText(),
            queueSize = queue.size,
        )
    }

    /**
     * Every half second while playing (2 s otherwise): enforces the lock, moves the progress bar,
     * runs the sleep timer, saves the position every 15 s, and keeps Hebcal's candle-lighting /
     * havdalah times loaded for this month, next month, and (early in the month) last month, so
     * Yom Tov is known even when the calendar card is hidden.
     * Each pass is wrapped: one bad pass is logged and the loop carries on.
     */
    private suspend fun guardLoop() {
        var lastHebcalLoad = 0L
        var lastSave = 0L
        while (true) {
            safely("loop") {
                val w = updateLock()
                val p = player
                if (p != null) {
                    if (w != null && (p.playWhenReady || p.isPlaying)) enforceLock(p)
                    tickSleep(p)
                    if (p.isPlaying) {
                        publish()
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
                    } else if (sleepAt > 0) {
                        publish()   // keeps "Stops in N min" current while paused
                    }
                }
            }
            if (System.currentTimeMillis() - lastHebcalLoad > 3600_000L) {
                lastHebcalLoad = System.currentTimeMillis()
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
            }
            delay(if (player?.isPlaying == true) 500L else 2_000L)
        }
    }
}
