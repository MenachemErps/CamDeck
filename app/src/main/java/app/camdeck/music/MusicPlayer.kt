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
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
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
 *  - while it is in effect nothing can start, skip, or seek: every control refuses, and the screen
 *    disables them using [State.lockUntil];
 *  - anything playing when it begins is STOPPED (not just paused) within half a second, and
 *    playback can't resume by itself afterwards (for example when audio focus comes back);
 *  - the queue and the position are kept, so after Shabbos one tap carries on where it stopped.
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
    )

    const val TABLET_ROOT = "This tablet"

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
    private var appContext: Context? = null
    private val errors = CoroutineExceptionHandler { _, e ->
        EventLog.log("Music", "Background error: ${e.javaClass.simpleName}: ${e.message}")
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + errors)
    private var loopStarted = false

    /** Safe to call often (every time a music screen is drawn); only the first call does anything. */
    fun init(context: Context) {
        if (appContext == null) appContext = context.applicationContext
        if (!loopStarted) {
            loopStarted = true
            safely("start") { updateLock() }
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

    /** Music on the tablet (when allowed) plus music on every saved network share. */
    suspend fun loadLibrary(ctx: Context) {
        if (_loading.value) return
        _loading.value = true
        _libraryStatus.value = "Loading\u2026"
        try {
            val (local, err) = if (hasAudioPermission(ctx)) loadLocal(ctx) else emptyList<Track>() to null
            val network = try { NetShares.scanAll() } catch (e: CancellationException) { throw e } catch (e: Exception) {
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

    /** Album art for a tablet track, or null (network tracks show the note icon). Cached; read off the main thread. */
    suspend fun art(ctx: Context, t: Track, px: Int): Bitmap? {
        if (t.isNetwork) return null
        val key = t.id * 2 + (if (px > 200) 1 else 0)
        artCache.get(key)?.let { return it }
        if (synchronized(noArt) { key in noArt }) return null
        val bmp = withContext(Dispatchers.IO) {
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    ctx.contentResolver.loadThumbnail(t.uri, Size(px, px), null)
                } else {
                    val u = ContentUris.withAppendedId(Uri.parse("content://media/external/audio/albumart"), t.albumId)
                    ctx.contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it) }
                }
            } catch (_: Throwable) {
                null
            }
        }
        if (bmp != null) artCache.put(key, bmp) else synchronized(noArt) { noArt += key }
        return bmp
    }

    // ------------------------------------------------------------ playback

    private fun ensurePlayer(): ExoPlayer {
        player?.let { return it }
        val ctx = appContext ?: throw IllegalStateException("MusicPlayer.init was not called")
        val attrs = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()
        val p = ExoPlayer.Builder(ctx)
            .setMediaSourceFactory(DefaultMediaSourceFactory(MusicDataSourceFactory(ctx)))
            .setAudioAttributes(attrs, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        p.addListener(object : Player.Listener {
            // Second line of defence: anything that tries to start during the lock (a tap that
            // slipped through, audio focus coming back) is stopped at once.
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = safely("playWhenReady") {
                if (playWhenReady) enforceLock(p)
                publish()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) = safely("isPlaying") {
                if (isPlaying) enforceLock(p)
                publish()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = safely("transition") { publish() }
            override fun onPlaybackStateChanged(playbackState: Int) = safely("state") { publish() }
            override fun onPlayerError(error: PlaybackException) = safely("error") {
                val cause = generateSequence(error.cause) { it.cause }.mapNotNull { it.message }.firstOrNull()
                val net = queue.getOrNull(p.currentMediaItemIndex)?.isNetwork == true
                note(
                    if (net) "Can't play this file from the network share" + (cause?.let { ": $it" } ?: ".")
                    else "Can't play this file (${error.errorCodeName})."
                )
                EventLog.log("Music", "Playback error: ${error.errorCodeName}" + (cause?.let { " ($it)" } ?: ""))
            }
        })
        player = p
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
            val items = tracks.map { MediaItem.Builder().setUri(it.uri).setMediaId(it.id.toString()).build() }
            p.setMediaItems(items, start.coerceIn(0, tracks.size - 1), 0L)
            p.prepare()
            p.play()
            note("")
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
        )
    }

    /**
     * Every half second while playing (2 s otherwise): enforces the lock, moves the progress bar,
     * and keeps Hebcal's candle-lighting / havdalah times loaded for this month, next month, and
     * (early in the month) last month, so Yom Tov is known even when the calendar card is hidden.
     * Each pass is wrapped: one bad pass is logged and the loop carries on.
     */
    private suspend fun guardLoop() {
        var lastHebcalLoad = 0L
        while (true) {
            safely("loop") {
                val w = updateLock()
                val p = player
                if (p != null) {
                    if (w != null && (p.playWhenReady || p.isPlaying)) enforceLock(p)
                    if (p.isPlaying) publish()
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
