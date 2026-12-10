package app.camdeck.zemer

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.camdeck.data.Prefs
import app.camdeck.music.ShabbosGuard
import app.camdeck.util.EventLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** One entry of Zemer's media library: a folder (artist, album, playlist) or a track. */
data class ZemerItem(
    val id: String,
    val title: String,
    /** For a track the artists ("A, B"); for a folder a short count. */
    val subtitle: String,
    val iconUri: String,
    val browsable: Boolean,
    val playable: Boolean,
)

data class ZemerState(
    val link: ZemerRemote.Link = ZemerRemote.Link.OFF,
    val message: String = "",
    val title: String = "",
    val artist: String = "",
    /** The picture Zemer reports for the playing song (an https address or one of Zemer's own resources). */
    val art: String = "",
    val playing: Boolean = false,
    /** Why something was paused or can't play right now. Cleared when playback starts again. */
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
 * It uses Android's own media-browser interface (the one Android Auto uses): Zemer's player service offers its library (artists,
 * albums, playlists) and takes play commands. Nothing from Zemer's code is in CamDeck, and Zemer keeps doing all the playing,
 * its own sign-in and its own approved-artist list from its servers.
 *
 * What CamDeck adds is a gate in front of it:
 *  - tracks of approved artists play without the PIN; everything else needs the Zemer PIN;
 *  - the gate is enforced on what actually plays (the current track's artist), so an album with a guest artist, or Zemer carrying
 *    on into similar songs, is paused at that track and not just hidden from the list;
 *  - during Shabbos and Yom Tov (the same lock as CamDeck's own music player) it stops playing and refuses to start.
 * The gate covers playback started from CamDeck. Playback started inside the Zemer app is only guarded when "guard everything" is on.
 *
 * The platform MediaBrowser has no search, so CamDeck doesn't offer one: it lists artists, albums and playlists.
 */
object ZemerRemote {
    const val PACKAGE = "com.jtech.zemer"
    private const val SERVICE = "com.jtech.zemer.playback.MusicService"

    // The folder ids of Zemer's library (the constants of its MusicService).
    const val ROOT = "root"
    const val ARTISTS = "artist"
    const val ALBUMS = "album"
    const val PLAYLISTS = "playlist"

    enum class Link { OFF, NOT_INSTALLED, CONNECTING, CONNECTED, FAILED }

    private val _state = MutableStateFlow(ZemerState())
    val state: StateFlow<ZemerState> = _state

    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var browser: MediaBrowser? = null
    private var controller: MediaController? = null
    private var connectStartedAt = 0L
    private var polling = false

    /** True while what plays was started by the PIN holder (or approved by them), until playback stops. */
    @Volatile private var authorized = false

    /** True once CamDeck started the current playback: only then is the gate applied (unless "guard everything" is on). */
    @Volatile private var startedHere = false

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
        if (browser?.isConnected == true && controller != null) return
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
            val b = MediaBrowser(c, ComponentName(PACKAGE, SERVICE), connection, null)
            browser = b
            b.connect()
        } catch (e: Exception) {
            fail("Zemer couldn't be reached: " + (e.message ?: e.javaClass.simpleName))
        }
    }

    private fun release() {
        try { controller?.unregisterCallback(controllerCallback) } catch (_: Exception) {}
        controller = null
        try { browser?.disconnect() } catch (_: Exception) {}
        browser = null
        authorized = false
        startedHere = false
    }

    fun disconnect() {
        release()
        _state.value = ZemerState(Link.OFF, "Zemer is switched off in Settings.")
    }

    private fun fail(message: String) {
        EventLog.log("Zemer", message)
        _state.update { it.copy(link = Link.FAILED, message = message, playing = false) }
    }

    private val connection = object : MediaBrowser.ConnectionCallback() {
        override fun onConnected() {
            val b = browser ?: return
            val c = app ?: return
            try {
                val mc = MediaController(c, b.sessionToken)
                mc.registerCallback(controllerCallback, main)
                controller = mc
                _state.update { it.copy(link = Link.CONNECTED, message = "") }
                EventLog.log("Zemer", "Connected to the Zemer app")
                publish()
                startPolling()
            } catch (e: Exception) {
                fail("Zemer connected but its player couldn't be reached: " + (e.message ?: e.javaClass.simpleName))
            }
        }

        override fun onConnectionSuspended() {
            controller = null
            fail("Zemer closed the connection. Open the Zemer app once, then press Retry.")
        }

        override fun onConnectionFailed() {
            controller = null
            fail("Zemer didn't accept the connection. Open the Zemer app once (so its player is running), then press Retry.")
        }
    }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = publish()
        override fun onMetadataChanged(metadata: MediaMetadata?) = publish()
        override fun onSessionDestroyed() {
            controller = null
            fail("Zemer's player stopped. Open the Zemer app once, then press Retry.")
        }
    }

    private val poll = object : Runnable {
        override fun run() {
            if (controller == null) {
                polling = false
                return
            }
            enforce()
            main.postDelayed(this, 5_000L)
        }
    }

    private fun startPolling() {
        if (polling) return
        polling = true
        main.postDelayed(poll, 5_000L)
    }

    // ------------------------------------------------------------ what is playing, and the gate

    private fun isPlaying(s: Int?): Boolean =
        s == PlaybackState.STATE_PLAYING || s == PlaybackState.STATE_BUFFERING || s == PlaybackState.STATE_CONNECTING

    private fun publish() {
        val c = controller
        val md = c?.metadata
        val title = md?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        val artist = (md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)).orEmpty().trim()
        val art = (md?.getString(MediaMetadata.METADATA_KEY_ART_URI) ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
            ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)).orEmpty()
        val playing = isPlaying(c?.playbackState?.state)
        _state.update { it.copy(title = title, artist = artist, art = art, playing = playing, notice = if (playing && it.title != title) "" else it.notice) }
        enforce()
    }

    /** The length of the playing song in ms, or 0 when Zemer doesn't say. */
    fun durationMs(): Long = try {
        controller?.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L
    } catch (_: Exception) {
        0L
    }

    /** Where the playing song is, in ms, moved on by the time since Zemer last said. */
    fun positionMs(): Long {
        val ps = controller?.playbackState ?: return 0L
        var p = ps.position
        if (ps.state == PlaybackState.STATE_PLAYING) {
            val dt = SystemClock.elapsedRealtime() - ps.lastPositionUpdateTime
            p += (dt * ps.playbackSpeed).toLong()
        }
        return p.coerceAtLeast(0L)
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

    private fun note(text: String) = _state.update { it.copy(notice = text) }

    /** Shows [text] where Zemer's own notices show (the music player does this for messages from its controls). */
    fun setNotice(text: String) = note(text)

    /**
     * Stops what must not play now: anything during Shabbos or Yom Tov, and (when the gate applies) a track whose artist isn't
     * approved while the PIN isn't in. Runs on every change of track or state and every five seconds.
     */
    fun enforce() {
        val c = controller ?: return
        val st = c.playbackState?.state
        if (st == null || st == PlaybackState.STATE_NONE || st == PlaybackState.STATE_STOPPED || st == PlaybackState.STATE_ERROR) {
            authorized = false
            startedHere = false
            return
        }
        if (!isPlaying(st)) return
        val lock = ShabbosGuard.blockedNow()
        if (lock != null) {
            c.transportControls.stop()
            note("Music is locked for Shabbos / Yom Tov until " + whenText(lock.end) + ".")
            EventLog.log("Zemer", "Stopped: Shabbos / Yom Tov lock")
            return
        }
        val cfg = ZemerPrefs.current()
        if (!cfg.enabled) return
        val s = _state.value
        if (s.title.isBlank()) return
        val guard = cfg.guardAll || startedHere
        if (!ZemerRules.mayPlay(s.artist, cfg.approvedNames, ZemerLock.isUnlocked(), authorized, guard)) {
            c.transportControls.pause()
            note("Paused: " + s.artist.ifBlank { "this artist" } + " isn't approved. Unlock with the Zemer PIN (Zemer tab) to play it, or press next.")
            EventLog.log("Zemer", "Paused a track by an artist that isn't approved")
        }
    }

    // ------------------------------------------------------------ controls (main thread). Each returns a message when it can't, else null.

    private fun shabbosMessage(): String? =
        ShabbosGuard.blockedNow()?.let { "Music is locked for Shabbos / Yom Tov until " + whenText(it.end) + "." }

    /** Starts the track or folder [mediaId]. Zemer queues what belongs with it (the artist's songs, the album, the playlist). */
    fun play(mediaId: String): String? {
        shabbosMessage()?.let { return it }
        val c = controller ?: return "Not connected to Zemer yet."
        authorized = ZemerLock.isUnlocked()
        startedHere = true
        _state.update { it.copy(notice = "") }
        c.transportControls.playFromMediaId(mediaId, null)
        return null
    }

    fun toggle(): String? {
        val c = controller ?: return "Not connected to Zemer yet."
        if (isPlaying(c.playbackState?.state)) {
            c.transportControls.pause()
            return null
        }
        shabbosMessage()?.let { return it }
        val s = _state.value
        val cfg = ZemerPrefs.current()
        if (s.title.isNotBlank() && !ZemerRules.mayPlay(s.artist, cfg.approvedNames, ZemerLock.isUnlocked(), authorized, true)) {
            return "The current track is by an artist that isn't approved. Unlock with the Zemer PIN, or pick something else."
        }
        startedHere = true
        _state.update { it.copy(notice = "") }
        c.transportControls.play()
        return null
    }

    /** Pauses without any checks (used when CamDeck's own player takes over). */
    fun pause() {
        try { controller?.transportControls?.pause() } catch (_: Exception) {}
    }

    fun next(): String? {
        shabbosMessage()?.let { return it }
        val c = controller ?: return "Not connected to Zemer yet."
        startedHere = true
        c.transportControls.skipToNext()
        return null
    }

    fun previous(): String? {
        shabbosMessage()?.let { return it }
        val c = controller ?: return "Not connected to Zemer yet."
        startedHere = true
        c.transportControls.skipToPrevious()
        return null
    }

    fun seekTo(ms: Long): String? {
        shabbosMessage()?.let { return it }
        val c = controller ?: return "Not connected to Zemer yet."
        c.transportControls.seekTo(ms.coerceAtLeast(0L))
        return null
    }

    // ------------------------------------------------------------ browsing

    private fun toItem(m: MediaBrowser.MediaItem): ZemerItem {
        val d = m.description
        return ZemerItem(d.mediaId.orEmpty(), d.title?.toString().orEmpty(), d.subtitle?.toString().orEmpty(), d.iconUri?.toString().orEmpty(), m.isBrowsable, m.isPlayable)
    }

    /** What is inside the folder [parentId] (use [ROOT], [ARTISTS], [ALBUMS], [PLAYLISTS] or an id from an earlier answer). */
    suspend fun children(parentId: String): Result<List<ZemerItem>> {
        val b = browser
        if (b == null || !b.isConnected) return Result.failure(IOException("Not connected to Zemer."))
        var cb: MediaBrowser.SubscriptionCallback? = null
        return try {
            Result.success(
                withTimeout(25_000L) {
                    suspendCancellableCoroutine<List<ZemerItem>> { cont ->
                        val callback = object : MediaBrowser.SubscriptionCallback() {
                            override fun onChildrenLoaded(parentId: String, children: MutableList<MediaBrowser.MediaItem>) {
                                if (cont.isActive) cont.resume(children.map { toItem(it) })
                            }

                            override fun onError(parentId: String) {
                                if (cont.isActive) cont.resumeWithException(IOException("Zemer couldn't list this."))
                            }
                        }
                        cb = callback
                        main.post {
                            try {
                                b.subscribe(parentId, callback)
                            } catch (e: Exception) {
                                if (cont.isActive) cont.resumeWithException(e)
                            }
                        }
                    }
                }
            )
        } catch (e: TimeoutCancellationException) {
            Result.failure(IOException("Zemer took too long to answer. Open the Zemer app once so it can sync, then try again."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            cb?.let { callback -> main.post { try { b.unsubscribe(parentId, callback) } catch (_: Exception) {} } }
        }
    }
}
