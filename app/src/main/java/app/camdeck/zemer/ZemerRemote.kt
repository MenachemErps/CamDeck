package app.camdeck.zemer

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaBrowser
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.camdeck.data.Prefs
import app.camdeck.music.ShabbosGuard
import app.camdeck.util.DebugArea
import app.camdeck.util.DebugLog
import app.camdeck.util.EventLog
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** One entry of Zemer's media library: a folder (artist, album, playlist) or a song. */
data class ZemerItem(
    val id: String,
    val title: String,
    /** For a song the artists ("A, B"); for a folder a short count or the artists of an album. */
    val subtitle: String,
    val iconUri: String,
    val browsable: Boolean,
    val playable: Boolean,
    val album: String = "",
)

data class ZemerState(
    val link: ZemerRemote.Link = ZemerRemote.Link.OFF,
    val message: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    /** The picture Zemer reports for the playing song (an https address or one of Zemer's own resources). */
    val art: String = "",
    /** Zemer's id of the playing song (the last part of its media id). */
    val songId: String = "",
    val playing: Boolean = false,
    val shuffle: Boolean = false,
    /** [Player.REPEAT_MODE_OFF], [Player.REPEAT_MODE_ONE] or [Player.REPEAT_MODE_ALL]. */
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    /** Why something was skipped, paused or can't play right now. Goes away by itself a few seconds after music plays again. */
    val notice: String = "",
)

/** Who has the PIN in. Not saved: every start, and every close of the player, locks it again. */
object ZemerLock {
    private val _unlocked = MutableStateFlow(false)
    val unlocked: StateFlow<Boolean> = _unlocked
    val lockout = PinLockout()

    fun isUnlocked(): Boolean = _unlocked.value
    fun unlock() { _unlocked.value = true }
    fun lock() { _unlocked.value = false }
}

/**
 * CamDeck as a remote control for the Zemer app installed on the same tablet.
 *
 * Zemer's player service is a Media3 library service (it is what Android Auto talks to). CamDeck connects to it with Media3's own
 * [MediaBrowser], which is a full remote player: browse the library, play any folder, shuffle, repeat, the queue, seeking, the
 * position. So a Zemer song plays like any other album. Nothing from Zemer's code is in CamDeck, and Zemer keeps doing all the
 * playing, its own sign-in and its own approved-artist list from its servers.
 *
 * What CamDeck adds is a gate in front of it:
 *  - tracks of approved artists play without the PIN; everything else needs the Zemer PIN;
 *  - the gate is enforced on what actually plays (the current track's artists): in an album with a guest artist who isn't approved,
 *    that song is skipped, and Zemer carrying on into other songs is paused;
 *  - what the PIN holder started stays allowed ([authorized]) only until somebody presses next, previous or a song in Up next without
 *    the PIN in: from then on every song is checked again, so unlocking, starting an album and walking away can't be used to skip
 *    into songs that were never approved;
 *  - during Shabbos and Yom Tov (the same lock as CamDeck's own music player) it stops playing and refuses to start.
 * The gate covers playback started from CamDeck. Playback started inside the Zemer app is only guarded when "guard everything" is on.
 *
 * Play all across albums is run by CamDeck (the "chain"): Zemer plays one album, and the next starts when it ends, when Next is
 * pressed on its last song, or when its remaining songs can't play. Repeat All during a Play all loops the whole list of albums;
 * Zemer's own repeat would loop only the album it is playing, so it is kept off then and CamDeck does the looping.
 *
 * Starting a song can take Zemer a while (it has to find the song, sometimes on the internet), and during that time its player may
 * report nothing playing. So a song that was asked for in the last minute ([ZemerQuiet.RECENT_MS]) counts as starting: the gate and the
 * trim of the album's queue are kept (they used to be forgotten if a check came while the song was still loading), CamDeck does not borrow
 * Zemer's queue to read albums, and the library is not read from Zemer ([waitQuiet]) until the song has started.
 *
 * A start that doesn't finish is no longer silent: while Zemer hasn't answered (the player shows the pause button and "Nothing playing"),
 * after [SLOW_START_MS] the player says "Zemer is still finding this song", after [STUCK_START_MS] it says what to do, and once a line in
 * Settings -> Diagnostics says what Zemer's player was doing ([watchStart]). A song that took [SLOW_START_MS] or more is also written down.
 *
 * Zemer queues the whole container behind a tapped song and keeps adding to it, so to play an album as that album CamDeck removes the songs
 * that aren't the album's ([removeOutside]). That is done gently, because it is done to a player that may still be working out the song that was
 * tapped: only once Zemer has answered for the song (it has a title), at most twice a second however many songs Zemer adds ([scheduleRetrim]),
 * and as a few ranges of songs ([QueueRuns]) instead of one call for every song. The Dec 13 evening log shows 211, 352 and 347 songs removed in
 * one go; that used to be as many separate calls.
 *
 * Everything here runs on the main thread: Media3 controllers may only be used from the thread they were built on, and throw
 * IllegalStateException anywhere else. Code that runs on another thread (the library sync) must go through the suspend functions below,
 * which switch to the main thread themselves.
 *
 * Stability: the player callback and the five-second check run on the main thread, where an uncaught error closes the app. Both are
 * wrapped and log the error instead. The Shabbos / Yom Tov lock comes from [ShabbosGuard.blockedNow], which never throws and falls
 * back to the plain Shabbos times itself when its full calculation fails, so it is safe to ask from every control button.
 *
 * Only the connection in use can report that Zemer closed it. Before, releasing a connection on purpose (Retry, switching Zemer off, a
 * reconnect) also fired its "disconnected" call a moment later, which put "Zemer closed the connection" (FAILED) over the new connection
 * that was still being made, or over "switched off" after Zemer was turned off in Settings. A connection that Zemer had already closed by
 * the time it was handed over (its "disconnected" call came before CamDeck started using it) is treated as failed too, instead of showing
 * CONNECTED until the next check.
 *
 * While CamDeck borrows Zemer's idle queue to read album titles ([learnFrom]), the song it loads there isn't shown as the one loaded on
 * the player: before, its title appeared for a few seconds as if somebody had paused it.
 *
 * With "Zemer music" switched on in Settings > Diagnostics > More logging ([DebugLog]) it also writes when a song was asked for and how many
 * milliseconds it took to start, and why a read of Zemer waited or an album read was refused. Off, that costs nothing.
 */
object ZemerRemote {
    const val PACKAGE = "com.jtech.zemer"
    private const val SERVICE = "com.jtech.zemer.playback.MusicService"

    // The folder ids of Zemer's library (the constants of its MusicService).
    const val ROOT = "root"
    const val ARTISTS = "artist"
    const val ALBUMS = "album"
    const val PLAYLISTS = "playlist"

    /** The result code of a library call that worked (Media3's RESULT_SUCCESS). */
    private const val OK = 0

    /** The albums of the queue are read at most this often: Zemer fills a queue in a song at a time, and every step is an event. */
    private const val HARVEST_EVERY_MS = 1_000L

    /** The queue is trimmed to the album at most this often, for the same reason. */
    private const val RETRIM_EVERY_MS = 500L

    /** A song that hasn't started this long after it was asked for gets a "still finding it" note, and a start that took this long is logged. */
    private const val SLOW_START_MS = 10_000L

    /** A song that hasn't started this long after it was asked for gets the "what to do" note and one line in Diagnostics. */
    private const val STUCK_START_MS = 30_000L

    private const val WAIT_TEXT = "Zemer is still finding this song\u2026"
    private const val STUCK_TEXT = "Zemer hasn't started this song yet. Press pause and then play, or open the Zemer app once."

    enum class Link { OFF, NOT_INSTALLED, CONNECTING, CONNECTED, FAILED }

    private val _state = MutableStateFlow(ZemerState())
    val state: StateFlow<ZemerState> = _state

    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var pending: ListenableFuture<MediaBrowser>? = null
    private var browser: MediaBrowser? = null
    private var connectStartedAt = 0L
    private var polling = false
    private var noticeAt = 0L
    private var skips = 0

    /** Containers still to play after the current one ends (Play all across albums). */
    private var chain: List<String> = emptyList()

    /** Every container of the current Play all, in order: what Repeat All starts again from. */
    private var chainAll: List<String> = emptyList()

    /** Repeat All during a Play all: CamDeck loops the list of albums (Zemer's own repeat stays off). */
    private var chainRepeat = false

    /** Albums moved past in a row because nothing left in them could play. Stops an endless loop when nothing is approved. */
    private var chainHops = 0

    /** For each container of a Play all: the songs that may stay in its queue (see [ZemerPlan.allowedIn]). */
    private var chainAllowed: Map<String, Set<String>> = emptyMap()

    /** The songs to keep once the queue of the song just started has been built by Zemer, and how many times it was looked at. */
    private var trimAllowed: Set<String>? = null
    private var trimTries = 0

    /**
     * After the first trim: the songs that may be in the queue until something else is started. Zemer can add songs to the queue
     * after CamDeck first looked at it; every change of the queue is checked against this, so other albums can't slip back in.
     */
    private var keepAllowed: Set<String>? = null

    /** True while CamDeck borrows Zemer's idle queue to read album titles; anything the user starts ends it. */
    @Volatile private var probing = false

    /** True while what plays was started by the PIN holder (or approved by them), until playback stops or somebody navigates without the PIN. */
    @Volatile private var authorized = false

    /** True once CamDeck started the current playback: only then is the gate applied (unless "guard everything" is on). */
    @Volatile private var startedHere = false

    /** Logged once per run: whether Zemer's queue carries track numbers (they would give the order of albums learned from search). */
    private var trackNumbersLogged = false

    /** When a song was last asked for (SystemClock.elapsedRealtime), 0 = never. */
    @Volatile private var lastRequestAt = 0L

    /** True from asking for a song until it is heard playing (or paused by somebody). Main thread. */
    private var awaitingStart = false

    /** True once the "what Zemer's player was doing" line has been written for the current request. Main thread. */
    private var stuckLogged = false

    /** True while the notice on the player is one of ours ("still finding this song"), so it is taken away when the song starts. Main thread. */
    private var waitNoteShown = false

    /** True while an album read of the queue is waiting for its turn (see [scheduleHarvest]). Main thread. */
    private var harvestPending = false

    /** True while a trim of the queue is waiting for its turn (see [scheduleRetrim]). Main thread. */
    private var retrimPending = false

    fun installed(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(PACKAGE, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    } catch (_: Exception) {
        false
    }

    // ------------------------------------------------------------ connection (main thread)

    /** Connects when the feature is on and the app is installed; does nothing when already connected or trying. Main thread. */
    fun ensureConnected(context: Context) {
        val c = context.applicationContext
        app = c
        if (!ZemerPrefs.current().enabled) {
            if (_state.value.link != Link.OFF) disconnect()
            return
        }
        if (!installed(c)) {
            _state.update { it.copy(link = Link.NOT_INSTALLED, message = "The Zemer app isn't installed on this tablet.") }
            return
        }
        if (browser?.isConnected == true) return
        if (_state.value.link == Link.CONNECTING && SystemClock.elapsedRealtime() - connectStartedAt < 20_000L) return
        start(c)
    }

    /** Drops the connection and connects again, for the Retry and Test buttons. Main thread. */
    fun retry(context: Context) {
        val c = context.applicationContext
        app = c
        if (!ZemerPrefs.current().enabled) {
            _state.update { it.copy(link = Link.OFF, message = "Zemer is switched off.") }
            return
        }
        if (!installed(c)) {
            _state.update { it.copy(link = Link.NOT_INSTALLED, message = "The Zemer app isn't installed on this tablet.") }
            return
        }
        start(c)
    }

    private fun start(c: Context) {
        release()
        _state.update { it.copy(link = Link.CONNECTING, message = "Connecting to Zemer\u2026") }
        connectStartedAt = SystemClock.elapsedRealtime()
        try {
            val token = SessionToken(c, ComponentName(PACKAGE, SERVICE))
            val future = MediaBrowser.Builder(c, token).setListener(listener).buildAsync()
            pending = future
            future.addListener({
                if (pending !== future) return@addListener
                try {
                    val b = future.get()
                    if (!b.isConnected) {
                        // Zemer closed it before CamDeck started using it; its "disconnected" call found no connection in use, so
                        // say so here instead of showing CONNECTED for a connection that is gone.
                        pending = null
                        try { MediaController.releaseFuture(future) } catch (_: Exception) {}
                        fail("Zemer closed the connection. Open the Zemer app once, then press Retry.")
                        return@addListener
                    }
                    browser = b
                    b.addListener(playerListener)
                    _state.update { it.copy(link = Link.CONNECTED, message = "") }
                    EventLog.log("Zemer", "Connected to the Zemer app")
                    publish()
                    startPolling()
                } catch (e: Exception) {
                    val why = (e.cause?.message ?: e.message ?: e.javaClass.simpleName)
                    fail("Zemer didn't accept the connection (" + why + "). Open the Zemer app once, then press Retry.")
                }
            }, ContextCompat.getMainExecutor(c))
        } catch (e: Exception) {
            fail("Zemer couldn't be reached: " + (e.message ?: e.javaClass.simpleName))
        }
    }

    private fun clearChain() {
        chain = emptyList()
        chainAll = emptyList()
        chainRepeat = false
        chainHops = 0
        chainAllowed = emptyMap()
    }

    /** True while another album of a Play all is still to come (or Repeat All will start the list again). */
    private fun chainPending(): Boolean = chain.isNotEmpty() || (chainRepeat && chainAll.size > 1)

    private fun release() {
        clearChain()
        main.removeCallbacks(trimStep)
        main.removeCallbacks(harvestStep)
        main.removeCallbacks(retrimStep)
        harvestPending = false
        retrimPending = false
        awaitingStart = false
        stuckLogged = false
        waitNoteShown = false
        lastRequestAt = 0L
        trimAllowed = null
        keepAllowed = null
        probing = false
        browser?.let { b -> try { b.removeListener(playerListener) } catch (_: Exception) {} }
        browser = null
        pending?.let { f -> try { MediaController.releaseFuture(f) } catch (_: Exception) {} }
        pending = null
        authorized = false
        startedHere = false
    }

    /** Switched off in Settings: what CamDeck started stops too, because CamDeck can no longer watch it. */
    fun disconnect() {
        if (startedHere) {
            try { browser?.pause() } catch (_: Exception) {}
        }
        release()
        _state.value = ZemerState(link = Link.OFF, message = "Zemer is switched off in Settings.")
    }

    private fun fail(message: String) {
        EventLog.log("Zemer", message)
        _state.update { it.copy(link = Link.FAILED, message = message, playing = false) }
    }

    private val listener = object : MediaBrowser.Listener {
        override fun onDisconnected(controller: MediaController) {
            main.post {
                // Only the connection in use counts. A connection CamDeck released itself (Retry, switched off, a reconnect) also
                // reports this a moment later; it used to mark the new connection, or "switched off", as failed.
                if (browser !== controller) return@post
                browser = null
                fail("Zemer closed the connection. Open the Zemer app once, then press Retry.")
            }
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            try {
                if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) && player.playbackState == Player.STATE_ENDED) nextInChain()
                // The albums are read, and the queue is trimmed to the album, whenever the queue, the song or the song's details change: Zemer
                // fills in the details of the songs a little after it builds the queue, and a read taken only when the queue first changed
                // missed them. Zemer fills a queue in a song at a time, so these events come in dozens; the read (which looks at up to 800
                // songs) and the trim are each limited to a few times a second.
                if (events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_MEDIA_METADATA_CHANGED)) {
                    scheduleHarvest()
                    scheduleRetrim()
                }
                publish()
            } catch (e: Exception) {
                EventLog.log("Zemer", "Player update failed: " + e.javaClass.simpleName + ": " + e.message)
            }
        }
    }

    private val poll = object : Runnable {
        override fun run() {
            if (browser == null) {
                polling = false
                return
            }
            try {
                enforce()
            } catch (e: Exception) {
                EventLog.log("Zemer", "Check failed: " + e.javaClass.simpleName + ": " + e.message)
            }
            main.postDelayed(this, 5_000L)
        }
    }

    private fun startPolling() {
        if (polling) return
        polling = true
        main.postDelayed(poll, 5_000L)
    }

    // ------------------------------------------------------------ a song being started, and leaving Zemer alone meanwhile

    /** Notes that a song was asked for (play, next, previous, a song of Up next): Zemer may need a while to start it. */
    private fun markRequest(what: String) {
        lastRequestAt = SystemClock.elapsedRealtime()
        awaitingStart = true
        stuckLogged = false
        DebugLog.d(DebugArea.ZEMER) { "A song was asked for (" + what + ")" }
    }

    /** Milliseconds since a song was last asked for, or null when none was. */
    private fun sinceRequest(): Long? = lastRequestAt.takeIf { it != 0L }?.let { SystemClock.elapsedRealtime() - it }

    /** For the logs and the player: notes that the song is playing, how long it took, and takes our "still finding it" note away. */
    private fun noteStarted(b: MediaBrowser?) {
        if (!awaitingStart || b == null) return
        if (b.playWhenReady && b.playbackState == Player.STATE_READY) {
            awaitingStart = false
            val ms = sinceRequest() ?: return
            if (waitNoteShown) {
                waitNoteShown = false
                _state.update { if (it.notice == WAIT_TEXT || it.notice == STUCK_TEXT) it.copy(notice = "") else it }
            }
            if (ms >= SLOW_START_MS) EventLog.log("Zemer", "A song took " + ms / 1000 + " s to start")
            DebugLog.d(DebugArea.ZEMER) { "The song is playing, " + ms + " ms after it was asked for" }
        }
    }

    private fun stateName(s: Int): String = when (s) {
        Player.STATE_IDLE -> "idle"
        Player.STATE_BUFFERING -> "loading"
        Player.STATE_READY -> "ready"
        Player.STATE_ENDED -> "ended"
        else -> "state " + s
    }

    /**
     * A song that was asked for and has not started: from [SLOW_START_MS] on the player says Zemer is still finding it (it was a pause button
     * with "Nothing playing" and no word on why), from [STUCK_START_MS] on it says what to do, and once a line in Diagnostics says what Zemer's
     * player was doing and whether the library was being read. Runs with every check (every five seconds and on every change), which also keeps
     * the note on the player (a note is taken away eight seconds after it was set while something is playing). Somebody pausing it ends the wait.
     */
    private fun watchStart(b: MediaBrowser) {
        if (!awaitingStart) return
        val since = sinceRequest() ?: return
        if (since < SLOW_START_MS) return
        if (!b.playWhenReady) {
            awaitingStart = false
            return
        }
        val stuck = since >= STUCK_START_MS
        if (stuck && !stuckLogged) {
            stuckLogged = true
            val title = _state.value.title
            EventLog.log(
                "Zemer",
                "A song asked for " + since / 1000 + " s ago has not started (Zemer's player is " + stateName(b.playbackState) + ", " +
                    (if (title.isBlank()) "no song loaded yet" else "'" + title + "' is loaded") + ", " + b.mediaItemCount + " in its queue, " +
                    "the library is " + (if (ZemerLibrary.sync.value.syncing) "being read from Zemer" else "not being read") + ")"
            )
        }
        waitNoteShown = true
        note(if (stuck) STUCK_TEXT else WAIT_TEXT)
    }

    /** True while Zemer's player is waiting for the data of a song that is meant to play. */
    private fun bufferingNow(b: MediaBrowser): Boolean = b.playWhenReady && b.playbackState == Player.STATE_BUFFERING

    /** Main thread: whether reading Zemer has to wait now (see [ZemerQuiet.mustWait]). */
    private fun mustWaitHere(force: Boolean): Boolean = try {
        val b = browser
        if (b == null || !b.isConnected) {
            false
        } else {
            ZemerQuiet.mustWait(force, bufferingNow(b), b.playWhenReady && b.playbackState == Player.STATE_READY, sinceRequest())
        }
    } catch (_: IllegalStateException) {
        true
    }

    /**
     * Waits, from any thread, until Zemer can be asked something without disturbing a song that is starting (and, when [force] is false,
     * without disturbing music that plays). Returns true when it can, false when it still can't after [maxMs]: the caller then puts its
     * work off and changes nothing. Checks every two seconds.
     */
    suspend fun waitQuiet(force: Boolean, maxMs: Long = ZemerSyncPlan.WAIT_MAX_MS): Boolean = withContext(Dispatchers.Main.immediate) {
        var waited = 0L
        var told = false
        while (mustWaitHere(force)) {
            if (waited >= maxMs) {
                DebugLog.d(DebugArea.ZEMER) { "Reading Zemer gave up waiting after " + waited / 1000 + " s: a song is starting or music is playing" }
                return@withContext false
            }
            if (!told) {
                told = true
                DebugLog.d(DebugArea.ZEMER) { "Reading Zemer waits: a song is starting" + (if (force) "" else " or music is playing") }
            }
            delay(2_000L)
            waited += 2_000L
        }
        if (told) DebugLog.d(DebugArea.ZEMER) { "Reading Zemer goes on after waiting " + waited / 1000 + " s" }
        true
    }

    // ------------------------------------------------------------ what is playing, and the gate

    private fun isActive(b: MediaBrowser): Boolean {
        val st = b.playbackState
        return b.playWhenReady && (st == Player.STATE_READY || st == Player.STATE_BUFFERING)
    }

    private fun publish() {
        val b = browser
        val item = b?.currentMediaItem
        val md = item?.mediaMetadata
        val title = (md?.title ?: md?.displayTitle)?.toString().orEmpty()
        val artist = (md?.artist ?: md?.albumArtist)?.toString().orEmpty().trim()
        val album = md?.albumTitle?.toString().orEmpty()
        val art = md?.artworkUri?.toString().orEmpty()
        val songId = item?.mediaId?.let { ZemerPlan.songId(it) }.orEmpty()
        val playing = b != null && isActive(b)
        val now = SystemClock.elapsedRealtime()
        // During a Play all with Repeat All, Zemer's own repeat is off on purpose (CamDeck loops the albums), so show Repeat All.
        val repeat = if (chainRepeat) Player.REPEAT_MODE_ALL else (b?.repeatMode ?: Player.REPEAT_MODE_OFF)
        // While the queue is borrowed to read albums, the song loaded there is CamDeck's, not somebody's: keep showing what was shown.
        val borrowed = probing
        _state.update {
            it.copy(
                title = if (borrowed) it.title else title,
                artist = if (borrowed) it.artist else artist,
                album = if (borrowed) it.album else album,
                art = if (borrowed) it.art else art,
                songId = if (borrowed) it.songId else songId,
                playing = playing,
                shuffle = b?.shuffleModeEnabled ?: false, repeatMode = repeat,
                notice = if (playing && it.notice.isNotEmpty() && now - noticeAt > 8_000L) "" else it.notice,
            )
        }
        noteStarted(b)
        enforce()
    }

    /** The length of the playing song in ms, or 0 when Zemer doesn't say. */
    fun durationMs(): Long = try {
        val d = browser?.duration ?: C.TIME_UNSET
        if (d == C.TIME_UNSET || d < 0L) 0L else d
    } catch (_: Exception) {
        0L
    }

    /** Where the playing song is, in ms. */
    fun positionMs(): Long = try {
        (browser?.currentPosition ?: 0L).coerceAtLeast(0L)
    } catch (_: Exception) {
        0L
    }

    fun whenText(t: LocalDateTime): String {
        val time = t.format(DateTimeFormatter.ofPattern(if (Prefs.current.use24h) "HH:mm" else "h:mm a", Locale.US))
        val today = java.time.LocalDate.now()
        return when (t.toLocalDate()) {
            today -> time
            today.plusDays(1) -> "tomorrow $time"
            else -> t.format(DateTimeFormatter.ofPattern("EEE ", Locale.US)) + time
        }
    }

    private fun note(text: String) {
        noticeAt = SystemClock.elapsedRealtime()
        _state.update { it.copy(notice = text) }
    }

    /** Shows [text] where Zemer's own notices show (the music player does this for messages from its controls). */
    fun setNotice(text: String) = note(text)

    /**
     * Stops what must not play now: anything during Shabbos or Yom Tov, and (when the gate applies) a song whose artists aren't all
     * approved while the PIN isn't in. A song CamDeck started is skipped (up to 25 in a row, so an album with one guest artist just
     * plays on); at the end of an album of a Play all it moves on to the next album; anything else is paused. Runs on every change of
     * song or state and every five seconds. It also watches a song that was asked for and hasn't started ([watchStart]).
     */
    fun enforce() {
        val b = browser ?: return
        watchStart(b)
        val st = b.playbackState
        if (!isActive(b)) {
            // Playback is over: what was started here and what the PIN allowed end with it. Not while albums are still queued to follow
            // (Play all): the end of one album is not the end of the playback, and forgetting here would let the next album play unchecked.
            // And not while a song that was just asked for is still loading: Zemer can report nothing playing for a while then, and
            // forgetting here dropped the gate, the trim of the album's queue and the Play all that were set up for that song.
            if ((st == Player.STATE_IDLE || st == Player.STATE_ENDED) && !chainPending() && !ZemerQuiet.recent(sinceRequest())) {
                authorized = false
                startedHere = false
                keepAllowed = null
            }
            return
        }
        val lock = ShabbosGuard.blockedNow()
        if (lock != null) {
            clearChain()
            keepAllowed = null
            b.pause()
            b.stop()
            note("Music is locked for Shabbos / Yom Tov until " + whenText(lock.end) + ".")
            EventLog.log("Zemer", "Stopped: Shabbos / Yom Tov lock")
            return
        }
        val cfg = ZemerPrefs.current()
        if (!cfg.enabled) return
        val s = _state.value
        if (s.title.isBlank()) return
        val guard = cfg.guardAll || startedHere
        if (ZemerRules.mayPlay(s.artist, cfg.approvedNames, ZemerLock.isUnlocked(), authorized, guard)) {
            skips = 0
            chainHops = 0
            return
        }
        val who = s.artist.ifBlank { "this artist" }
        if (startedHere && skips < 25 && b.hasNextMediaItem()) {
            skips++
            note("Skipped " + s.title + ": " + who + " isn't approved.")
            EventLog.log("Zemer", "Skipped a song by an artist that isn't approved")
            b.seekToNextMediaItem()
        } else if (startedHere && chainPending() && chainHops < chainAll.size.coerceAtLeast(1)) {
            // The last song of this album can't play: go on to the next album of the Play all instead of stopping everything.
            note("Skipped " + s.title + ": " + who + " isn't approved. Moving on to the next album.")
            EventLog.log("Zemer", "Skipped to the next album: the rest of this one isn't approved")
            advanceChain(hop = true)
        } else {
            b.pause()
            note("Paused: " + who + " isn't approved. Unlock with the Zemer PIN (Zemer tab) to play it, or press next.")
            EventLog.log("Zemer", "Paused a song by an artist that isn't approved")
        }
    }

    // ------------------------------------------------------------ controls (main thread). Each returns a message when it can't, else null.

    private fun shabbosMessage(): String? =
        ShabbosGuard.blockedNow()?.let { "Music is locked for Shabbos / Yom Tov until " + whenText(it.end) + "." }

    private fun notConnected(): String {
        app?.let { ensureConnected(it) }
        return "Not connected to Zemer yet. Connecting now: try again in a moment."
    }

    /**
     * Pressing next, previous or a song of Up next without the PIN in ends what the PIN allowed: every song is checked again from here.
     * It also ends any borrowing of the queue to read albums (the person has taken over) and counts as asking for a song.
     */
    private fun navigated() {
        if (!ZemerLock.isUnlocked()) authorized = false
        skips = 0
        startedHere = true
        probing = false
        markRequest("next, previous or a song of Up next")
    }

    /**
     * Starts the song or folder [mediaId]. Zemer queues what belongs with it (the album, the artist's songs, the playlist) and starts
     * at that song. [shuffle] and [repeat] are set first so they apply to this queue. [keepAuth] carries on what the PIN allowed (the
     * next album of a Play all that the PIN holder started); otherwise the start is allowed only while the PIN is in. [allowed], when
     * given, are the songs that may stay in the queue: once Zemer has built it, the others are removed (see [trim]).
     * Any Play all that was running ends here; [advanceChain] puts it back for the next album of the same Play all.
     */
    fun play(
        mediaId: String, shuffle: Boolean = false, repeat: Int = Player.REPEAT_MODE_OFF, keepAuth: Boolean = false,
        allowed: Set<String>? = null,
    ): String? {
        shabbosMessage()?.let { return it }
        val b = browser ?: return notConnected()
        probing = false
        authorized = if (keepAuth) authorized else ZemerLock.isUnlocked()
        startedHere = true
        markRequest("play")
        skips = 0
        clearChain()
        _state.update { it.copy(notice = "") }
        b.shuffleModeEnabled = shuffle
        b.repeatMode = repeat
        b.setMediaItem(MediaItem.Builder().setMediaId(mediaId).build())
        b.prepare()
        b.play()
        scheduleTrim(allowed)
        return null
    }

    /**
     * Plays [ids] one after the other: Zemer plays the first, and the next starts when it ends (Play all across albums). With
     * [repeat] = Repeat All and more than one album, the whole list loops; Zemer's own repeat is kept off so it doesn't loop only
     * the first album.
     */
    fun playChain(ids: List<String>, shuffle: Boolean, repeat: Int, allowed: Map<String, Set<String>> = emptyMap()): String? {
        if (ids.isEmpty()) return "There is nothing to play."
        val loop = repeat == Player.REPEAT_MODE_ALL && ids.size > 1
        val msg = play(
            ids.first(), shuffle, if (loop) Player.REPEAT_MODE_OFF else repeat,
            allowed = allowed[ZemerPlan.container(ids.first())],
        )
        if (msg == null) {
            chain = ids.drop(1)
            chainAll = ids
            chainRepeat = loop
            chainHops = 0
            chainAllowed = allowed
            publish()
        }
        return msg
    }

    /** The album that was playing ended by itself. */
    private fun nextInChain() {
        if (!chainPending()) return
        advanceChain(hop = false)
    }

    /**
     * Starts the next album of the Play all (back to the first one with Repeat All). [hop] is true when it is started because nothing
     * left in the current album could play. Returns true when one was started.
     */
    private fun advanceChain(hop: Boolean): Boolean {
        if (!startedHere) {
            clearChain()
            return false
        }
        val b = browser ?: return false
        val list = if (chain.isEmpty() && chainRepeat && chainAll.size > 1) chainAll else chain
        val next = list.firstOrNull() ?: run {
            clearChain()
            return false
        }
        val rest = list.drop(1)
        val all = chainAll
        val loop = chainRepeat
        val allowedMap = chainAllowed
        val hops = if (hop) chainHops + 1 else 0
        val msg = play(
            next, b.shuffleModeEnabled, if (loop) Player.REPEAT_MODE_OFF else b.repeatMode, keepAuth = true,
            allowed = allowedMap[ZemerPlan.container(next)],
        )
        if (msg == null) {
            chain = rest
            chainAll = all
            chainRepeat = loop
            chainHops = hops
            chainAllowed = allowedMap
            if (!chainPending()) chainAllowed = emptyMap()
        }
        return msg == null
    }

    fun toggle(): String? {
        val b = browser ?: return notConnected()
        if (isActive(b)) {
            b.pause()
            return null
        }
        shabbosMessage()?.let { return it }
        val s = _state.value
        val cfg = ZemerPrefs.current()
        if (s.title.isNotBlank() && !ZemerRules.mayPlay(s.artist, cfg.approvedNames, ZemerLock.isUnlocked(), authorized, true)) {
            return "The current song is by an artist that isn't approved. Unlock with the Zemer PIN, or pick something else."
        }
        probing = false
        startedHere = true
        markRequest("play / pause")
        _state.update { it.copy(notice = "") }
        if (b.playbackState == Player.STATE_ENDED) b.seekToDefaultPosition(0)
        if (b.playbackState == Player.STATE_IDLE) b.prepare()
        b.play()
        return null
    }

    /** Pauses without any checks (used when CamDeck's own player takes over). */
    fun pause() {
        try { browser?.pause() } catch (_: Exception) {}
    }

    /** Next song; on the last song of an album during a Play all, the next album. */
    fun next(): String? {
        shabbosMessage()?.let { return it }
        val b = browser ?: return notConnected()
        navigated()
        if (!b.hasNextMediaItem() && chainPending()) {
            advanceChain(hop = false)
            return null
        }
        b.seekToNextMediaItem()
        return null
    }

    fun previous(): String? {
        shabbosMessage()?.let { return it }
        val b = browser ?: return notConnected()
        navigated()
        b.seekToPrevious()
        return null
    }

    fun seekTo(ms: Long): String? {
        shabbosMessage()?.let { return it }
        val b = browser ?: return notConnected()
        b.seekTo(ms.coerceAtLeast(0L))
        return null
    }

    fun setShuffle(on: Boolean) {
        try { browser?.shuffleModeEnabled = on } catch (_: Exception) {}
    }

    /** During a Play all of several albums, Repeat All loops the albums (CamDeck), and Zemer's own repeat stays off. */
    fun setRepeat(mode: Int) {
        try {
            if (chainAll.size > 1 && chainPending() || chainRepeat) {
                chainRepeat = mode == Player.REPEAT_MODE_ALL
                browser?.repeatMode = if (mode == Player.REPEAT_MODE_ALL) Player.REPEAT_MODE_OFF else mode
                publish()
            } else {
                browser?.repeatMode = mode
            }
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------ the queue

    private fun itemOf(i: MediaItem): ZemerItem {
        val m = i.mediaMetadata
        return ZemerItem(
            id = i.mediaId,
            title = (m.title ?: m.displayTitle)?.toString().orEmpty(),
            subtitle = (m.artist ?: m.subtitle)?.toString().orEmpty(),
            iconUri = m.artworkUri?.toString().orEmpty(),
            browsable = m.isBrowsable == true,
            playable = m.isPlayable == true,
            album = m.albumTitle?.toString().orEmpty(),
        )
    }

    /** How many songs are in the queue Zemer is playing. */
    fun queueSize(): Int = try { browser?.mediaItemCount ?: 0 } catch (_: Exception) { 0 }

    /** What plays after the current song, in play order (shuffle included), each with its place in the queue. */
    fun queueAhead(max: Int): List<Pair<Int, ZemerItem>> {
        val b = browser ?: return emptyList()
        return try {
            val tl = b.currentTimeline
            if (tl.isEmpty) return emptyList()
            val out = ArrayList<Pair<Int, ZemerItem>>()
            val seen = HashSet<Int>()
            var i = b.currentMediaItemIndex
            while (out.size < max) {
                i = tl.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, b.shuffleModeEnabled)
                if (i == C.INDEX_UNSET || !seen.add(i)) break
                out += i to itemOf(b.getMediaItemAt(i))
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Plays the song at [index] of the queue (from the Up next list). */
    fun jumpTo(index: Int): String? {
        shabbosMessage()?.let { return it }
        val b = browser ?: return notConnected()
        if (index < 0 || index >= b.mediaItemCount) return null
        navigated()
        b.seekToDefaultPosition(index)
        b.play()
        return null
    }

    // ------------------------------------------------------------ albums, and playing only the album that was picked

    /**
     * Remembers the album of every song in Zemer's current queue. Zemer's browse lists and its search give no album for a song, but the
     * queue it builds for a song to play does, so this is how the Library learns which songs belong together. The first time it sees a
     * queue of several songs it also logs how many carry a track number.
     */
    private fun harvest() {
        val b = browser ?: return
        try {
            val n = b.mediaItemCount.coerceAtMost(800)
            if (n == 0) return
            val found = ArrayList<Pair<String, String>>(n)
            var numbered = 0
            for (i in 0 until n) {
                val item = b.getMediaItemAt(i)
                val md = item.mediaMetadata
                val album = md.albumTitle?.toString().orEmpty()
                if (album.isNotBlank() && item.mediaId.isNotBlank()) found += ZemerPlan.songId(item.mediaId) to album
                if (md.trackNumber != null) numbered++
            }
            if (!trackNumbersLogged && found.size >= 2) {
                trackNumbersLogged = true
                EventLog.log("Zemer", "Zemer's queue: " + found.size + " of " + n + " songs have an album, " + numbered + " have a track number")
            }
            if (found.isNotEmpty()) ZemerAlbums.learnAll(found)
        } catch (_: Exception) {
        }
    }

    private val harvestStep = Runnable {
        harvestPending = false
        harvest()
    }

    /**
     * Reads the albums of the queue soon, and at most once a second. Zemer fills a queue in a song at a time and every step is an event, so
     * reading all of it (up to 800 songs, on the main thread, with the list of learned albums touched for each) at every event was
     * quadratic work in the very seconds a song is starting. The read that runs sees the queue as it is then, so nothing is missed:
     * an event after it schedules the next one.
     */
    private fun scheduleHarvest() {
        if (harvestPending) return
        harvestPending = true
        main.postDelayed(harvestStep, HARVEST_EVERY_MS)
    }

    private val retrimStep = Runnable {
        retrimPending = false
        retrim()
    }

    /**
     * Trims the queue to the album soon, and at most twice a second. Zemer adds the container behind a tapped song a song at a time, and every
     * addition is an event; trimming at every event meant removing each song as it arrived (hundreds of calls to Zemer's player while it was
     * still starting the song). The trim that runs sees the queue as it is then, so nothing is missed. Only scheduled while there is something
     * to keep the queue to.
     */
    private fun scheduleRetrim() {
        if (retrimPending || keepAllowed == null) return
        retrimPending = true
        main.postDelayed(retrimStep, RETRIM_EVERY_MS)
    }

    private val trimStep = Runnable {
        try {
            trim()
        } catch (e: Exception) {
            trimAllowed = null
            EventLog.log("Zemer", "Couldn't trim the queue: " + e.javaClass.simpleName)
        }
    }

    /** After a start: once Zemer has built the queue, keep only [allowed] in it, so an album plays as that album. */
    private fun scheduleTrim(allowed: Set<String>?) {
        main.removeCallbacks(trimStep)
        trimAllowed = allowed?.takeIf { it.isNotEmpty() }
        keepAllowed = null
        trimTries = 0
        if (trimAllowed != null) main.postDelayed(trimStep, 600L)
    }

    /**
     * Removes every song of the queue that isn't in [allowed], except the one playing. Returns how many were removed. The songs to remove
     * are found first and removed as a few ranges, highest first ([QueueRuns]): one call per range, not one per song.
     */
    private fun removeOutside(b: MediaBrowser, allowed: Set<String>): Int {
        val keep = b.currentMediaItemIndex
        val runs = QueueRuns.toRemove(b.mediaItemCount, keep) { i -> ZemerPlan.songId(b.getMediaItemAt(i).mediaId) in allowed }
        var removed = 0
        for (r in runs) {
            b.removeMediaItems(r.first, r.last + 1)
            removed += r.last - r.first + 1
        }
        return removed
    }

    private fun trim() {
        val allowed = trimAllowed ?: return
        val b = browser
        if (b == null) {
            trimAllowed = null
            return
        }
        trimTries++
        val md = b.currentMediaItem?.mediaMetadata
        val resolved = ((md?.title ?: md?.displayTitle)?.toString().orEmpty()).isNotBlank()
        val n = b.mediaItemCount
        // Until Zemer has answered, the queue is the one bare item that was sent. A single song needs no trimming yet, but songs
        // Zemer adds later are still checked (see [retrim]).
        if (!resolved || n <= 1) {
            if (trimTries < 24) main.postDelayed(trimStep, 500L) else {
                trimAllowed = null
                keepAllowed = allowed
            }
            return
        }
        trimAllowed = null
        keepAllowed = allowed
        try {
            val removed = removeOutside(b, allowed)
            if (removed > 0) EventLog.log("Zemer", "Kept " + (n - removed) + " of " + n + " songs of the queue")
        } catch (e: Exception) {
            EventLog.log("Zemer", "Couldn't trim the queue: " + e.javaClass.simpleName)
        }
    }

    /**
     * The queue changed after the first trim (Zemer added songs, or loaded more of the container): remove what doesn't belong to the
     * album that was picked. If the playing song itself isn't part of it, somebody started something else (in the Zemer app, for
     * example), and that queue is left alone. The queue is also left alone until Zemer has answered for the song that was tapped (it has
     * a title): before, the trim ran while the song was still being found, which is when the queue is full of songs that are not even
     * described yet.
     */
    private fun retrim() {
        val allowed = keepAllowed ?: return
        if (probing || trimAllowed != null || !startedHere) return
        val b = browser ?: return
        try {
            val md = b.currentMediaItem?.mediaMetadata
            if (((md?.title ?: md?.displayTitle)?.toString().orEmpty()).isBlank()) return
            val current = b.currentMediaItem?.mediaId?.let { ZemerPlan.songId(it) }
            if (current == null || current !in allowed) {
                keepAllowed = null
                return
            }
            if (b.mediaItemCount <= 1) return
            val removed = removeOutside(b, allowed)
            if (removed > 0) EventLog.log("Zemer", "Removed " + removed + " song(s) Zemer added from other albums")
        } catch (e: Exception) {
            EventLog.log("Zemer", "Couldn't check the queue: " + e.javaClass.simpleName)
        }
    }

    /**
     * True when nothing is playing, no song is being started and nothing is queued that somebody might want back, so the queue can be
     * borrowed to read albums. A song that was asked for in the last minute, or whose data Zemer is waiting for, is being started: borrowing
     * the queue then replaced the song that was about to play with the borrowed one, left not playing. Main thread only.
     */
    private fun canProbeHere(): Boolean = try {
        val b = browser
        if (b == null || !b.isConnected || probing || chainPending()) {
            false
        } else if (isActive(b)) {
            false
        } else if (ZemerQuiet.starting(bufferingNow(b), sinceRequest())) {
            DebugLog.d(DebugArea.ZEMER) { "An album read was refused: a song is starting" }
            false
        } else {
            b.mediaItemCount == 0 || b.playbackState == Player.STATE_IDLE || b.playbackState == Player.STATE_ENDED
        }
    } catch (_: IllegalStateException) {
        false
    }

    /**
     * The same question from any thread. Media3 controllers may only be touched on the thread they were built on (the main thread) and
     * throw IllegalStateException anywhere else, so the question is asked there. The sync runs on a background thread.
     */
    suspend fun canProbe(): Boolean = withContext(Dispatchers.Main.immediate) { canProbeHere() }

    /**
     * Has Zemer build the queue for [mediaId] without playing it, and learns the albums of its songs. Only when [canProbe]; the queue is
     * put away afterwards (also when the sync is cancelled part-way). If somebody starts something meanwhile, their playback is left
     * alone. Returns true when albums were read.
     *
     * Zemer answers with the one song first and then adds the rest of the queue a little at a time, so this waits until the queue has
     * stopped growing (the same size on three checks in a row, at most 12 s in all) before reading it. Reading after a fixed 0.4 s
     * caught only part of an album and left the rest of its songs in "Other songs".
     */
    suspend fun learnFrom(mediaId: String): Boolean = withContext(Dispatchers.Main.immediate) {
        val b = browser
        if (b == null || !canProbeHere()) return@withContext false
        probing = true
        keepAllowed = null
        try {
            b.playWhenReady = false
            b.setMediaItem(MediaItem.Builder().setMediaId(mediaId).build())
            b.prepare()
            var waited = 0
            while (probing && waited < 12_000) {
                val md = b.currentMediaItem?.mediaMetadata
                if (((md?.title ?: md?.displayTitle)?.toString().orEmpty()).isNotBlank()) break
                delay(300)
                waited += 300
            }
            if (!probing) return@withContext false
            val sizes = ArrayList<Int>()
            while (probing && waited < 12_000) {
                sizes += b.mediaItemCount
                if (QueueSettle.settled(sizes, 3)) break
                delay(300)
                waited += 300
            }
            if (!probing) return@withContext false
            harvest()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EventLog.log("Zemer", "Couldn't read albums: " + e.javaClass.simpleName)
            false
        } finally {
            if (probing) {
                try {
                    if (!isActive(b)) {
                        b.stop()
                        b.clearMediaItems()
                    }
                } catch (_: Exception) {
                }
            }
            probing = false
        }
    }

    // ------------------------------------------------------------ browsing

    private suspend fun <T> awaitFuture(f: ListenableFuture<T>): T = suspendCancellableCoroutine { cont ->
        f.addListener({
            try {
                cont.resume(f.get())
            } catch (e: ExecutionException) {
                cont.resumeWithException(e.cause ?: e)
            } catch (e: Exception) {
                cont.resumeWithException(e)
            }
        }, Executor { it.run() })
        cont.invokeOnCancellation { f.cancel(false) }
    }

    /** What is inside the folder [parentId] (use [ROOT], [ARTISTS], [ALBUMS], [PLAYLISTS] or an id from an earlier answer). */
    suspend fun children(parentId: String): Result<List<ZemerItem>> = withContext(Dispatchers.Main.immediate) {
        val b = browser
        if (b == null || !b.isConnected) {
            Result.failure<List<ZemerItem>>(IOException("Not connected to Zemer."))
        } else try {
            // Zemer answers with everything at once whatever the page size, so ask for one page that can hold it all.
            val r = withTimeout(30_000L) { awaitFuture(b.getChildren(parentId, 0, Int.MAX_VALUE, null)) }
            if (r.resultCode == OK) Result.success(r.value?.map { itemOf(it) } ?: emptyList())
            else Result.failure<List<ZemerItem>>(IOException("Zemer couldn't list this (code " + r.resultCode + ")."))
        } catch (e: TimeoutCancellationException) {
            Result.failure<List<ZemerItem>>(IOException("Zemer took too long to answer. Open the Zemer app once so it can sync, then try again."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure<List<ZemerItem>>(e)
        }
    }

    /**
     * Zemer's own search (its library and its online results). Zemer builds a song's id as "search/<query>/<song>" and splits ids at
     * every "/", so a "/" in the query is replaced by a space: left in, it would cut the id in the wrong place and the song wouldn't play.
     */
    suspend fun search(query: String): Result<List<ZemerItem>> = withContext(Dispatchers.Main.immediate) {
        val q = query.replace('/', ' ').trim()
        val b = browser
        if (q.isEmpty()) {
            Result.success(emptyList<ZemerItem>())
        } else if (b == null || !b.isConnected) {
            Result.failure<List<ZemerItem>>(IOException("Not connected to Zemer."))
        } else try {
            val r = withTimeout(60_000L) {
                awaitFuture(b.search(q, null))
                awaitFuture(b.getSearchResult(q, 0, Int.MAX_VALUE, null))
            }
            if (r.resultCode == OK) Result.success(r.value?.map { itemOf(it) } ?: emptyList())
            else Result.failure<List<ZemerItem>>(IOException("Zemer couldn't search (code " + r.resultCode + ")."))
        } catch (e: TimeoutCancellationException) {
            Result.failure<List<ZemerItem>>(IOException("Zemer took too long to answer."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure<List<ZemerItem>>(e)
        }
    }
}
