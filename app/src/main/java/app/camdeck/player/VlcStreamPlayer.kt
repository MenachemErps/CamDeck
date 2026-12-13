package app.camdeck.player

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.view.View
import app.camdeck.data.CameraConfig
import app.camdeck.data.ScaleMode
import app.camdeck.util.NetUtil
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * One libVLC engine for the whole app. Starting libVLC loads all of its plugins, which takes
 * noticeable time and memory; before, every camera started its own, on the main thread while the
 * screen was being drawn, and again every time the screen came back on or a setting changed.
 * Each camera still gets its own player; the per-camera choices (TCP, audio, buffer) are set on
 * each stream, not on the engine.
 *
 * Ghosting: moving things used to leave smeared, see-through trails. Two causes are handled here:
 *  - VLC's "hurry up" decoding (--skip-frames and the software decoder's hurry-up mode): when a frame runs late it
 *    skips part of the decoding work (loop filter, IDCT, whole reference frames), and every following frame is built
 *    on that damaged picture until the next keyframe. Now every frame is decoded fully; a frame that is too late to
 *    show is dropped whole (--drop-late-frames), which at worst looks like a brief stutter, never like a ghost.
 *  - Truncated frames. The RTSP reader keeps each incoming frame in a fixed buffer; a frame bigger than it is cut
 *    off, and the missing part smears across the picture until the next keyframe. Frames are biggest exactly when
 *    something moves (and at every keyframe of a 4K stream), so the buffer is now 4 MB, well above what a UniFi
 *    camera sends. It costs that much memory per stream only while the stream plays.
 * Smearing that still appears on movement after this usually means data is lost before it reaches the tablet (the
 * stream's bitrate is more than the Wi-Fi delivers when the picture is busy). The fix for that is outside the player:
 * use the camera's medium-quality RTSP link as the stream address.
 */
internal object VlcEngine {
    @Volatile private var instance: LibVLC? = null

    fun get(context: Context): LibVLC = instance ?: synchronized(this) {
        instance ?: LibVLC(
            context.applicationContext,
            arrayListOf(
                "--drop-late-frames",
                "--no-skip-frames",
                "--no-avcodec-hurry-up",
                "--avcodec-skip-frame=0",
                "--avcodec-skip-idct=0",
                // Never skip the deblocking filter in software decoding (skipping it leaves blocky edges on movement).
                "--avcodec-skiploopfilter=0",
                // UniFi/4K keyframes and busy motion frames can be larger than a small buffer; a frame that doesn't fit
                // is cut off and smears until the next keyframe.
                "--rtsp-frame-buffer-size=4000000",
                // Live cameras: don't let VLC's clock smoothing hold pictures back. When a camera's
                // timestamps jump, the default clock can decide every frame is "too late" and drop all
                // of them: data keeps flowing but the picture freezes. The price is that the picture
                // can slowly drift behind live; CameraSession watches [behindLiveMs] and catches up.
                "--clock-jitter=0",
                "--clock-synchro=0",
            )
        ).also { instance = it }
    }
}

/**
 * libVLC engine: the same decoder the Raspberry Pi script used through cvlc.
 *
 * Threading rules:
 *  - libVLC's stop() and release() wait for the RTSP teardown. On a stalled network that can take
 *    seconds, so all start/stop/release calls run in order on one private "vlc-ctl" thread.
 *  - attachViews/detachViews touch Android views, so they stay on the main thread.
 *  - The Media object and the native player are shared between the control thread (which replaces
 *    and frees them) and the main thread (which reads statistics and the play time). Every such
 *    read goes through [lock] and checks [alive], so it can never touch something just freed
 *    (that would be a native crash, not an exception).
 *
 * Play numbers:
 *  - Every play() and stop() takes a new number ([wantedGen]). A start still waiting for the video
 *    view, or still queued on the control thread, only runs if nothing newer came in after it.
 *  - The control thread records which play number is actually running ([activeGen]). Playing /
 *    error / end events only count while that is the one the session asked for, so a late error
 *    from the old connection can't fail the new attempt.
 *
 * Failures while starting (attaching the video surface on the main thread, or building the media on the control
 * thread) are reported to the session as an error for that play number, so it retries. Before, the main-thread part
 * could throw straight into the camera session and crash the app, and a control-thread failure was swallowed, which
 * left the camera on "Connecting" until the 20 s timeout.
 *
 * Main-thread cost: the session asks for frames, bytes and the progress marker twice a second per
 * camera. They share one native statistics read, refreshed at most every 300 ms.
 *
 * [overlay]: this player is drawn on top of another camera (the small second camera). The main cameras use a
 * SurfaceView (cheapest), but two SurfaceViews in one window have no defined order, so the small one could be hidden
 * behind the big one, and a SurfaceView also ignores the rounded corners. An overlay draws into a TextureView instead,
 * which is part of the normal view drawing: always above the main camera and clipped like any other view.
 */
class VlcStreamPlayer(context: Context, private val cfg: CameraConfig, private val overlay: Boolean = false) : StreamPlayer {
    private val libVlc: LibVLC = VlcEngine.get(context)
    private val mediaPlayer: MediaPlayer
    private val layout = VLCVideoLayout(context)
    private val ctl: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "vlc-ctl-${cfg.name}").apply { isDaemon = true }
    }
    private val lock = Any()

    private var currentMedia: Media? = null      // guarded by lock
    private var alive = true                      // guarded by lock: false once the native player is being freed
    @Volatile private var eventCounter = 0L
    @Volatile private var released = false
    private var viewsAttached = false             // main thread only

    /** Bumped on the main thread by every play() and stop(). */
    @Volatile private var wantedGen = 0L
    /** The play number whose media is running on the control thread; -1 when none. */
    @Volatile private var activeGen = -1L

    // A start waiting for the video view to be attached (main thread only). Only the newest is kept.
    private var pendingUrl: String? = null
    private var pendingHw = true
    private var attachListener: View.OnAttachStateChangeListener? = null

    // One statistics read shared by framesRendered / bytesReceived / progressMarker (main thread only).
    private var statsAt = 0L
    private var statFrames = -1L
    private var statBytes = -1L

    // "Behind live" baseline: wall time minus play time when this connection started playing, and when it was set.
    private var lagGen = -1L
    private var lagBase = 0L
    private var lagBaseAt = 0L
    // The previous reading, to spot timestamp jumps.
    private var lagLastT = -1L
    private var lagLastGap = 0L

    override var listener: StreamPlayer.Listener? = null
    override val view: View get() = layout

    init {
        mediaPlayer = MediaPlayer(libVlc)
        mediaPlayer.setEventListener(object : MediaPlayer.EventListener {
            override fun onEvent(event: MediaPlayer.Event) {
                handleEvent(event)
            }
        })
    }

    private fun handleEvent(event: MediaPlayer.Event) {
        if (released) return
        val current = activeGen == wantedGen
        when (event.type) {
            MediaPlayer.Event.Playing -> if (current) listener?.onPlaying()
            MediaPlayer.Event.TimeChanged, MediaPlayer.Event.PositionChanged -> eventCounter++
            MediaPlayer.Event.Vout -> if (event.voutCount > 0) {
                eventCounter++
                if (current) listener?.onFirstFrame()
            }
            MediaPlayer.Event.EncounteredError -> if (current) listener?.onError("VLC could not open or decode the stream")
            MediaPlayer.Event.EndReached -> if (current) listener?.onEnded()
            else -> {}
        }
    }

    private fun runCtl(block: () -> Unit) {
        try {
            ctl.execute {
                try { block() } catch (_: Throwable) {}
            }
        } catch (_: Exception) {
            // executor already shut down (released)
        }
    }

    /** Reports a failed start, but only while [gen] is still the start the session is waiting for. */
    private fun startFailed(gen: Long, e: Throwable) {
        if (released || gen != wantedGen) return
        listener?.onError("VLC couldn't start the stream: ${e.javaClass.simpleName} ${e.message.orEmpty()}".trim())
    }

    override fun play(url: String, hwDecode: Boolean) {
        if (released) return
        wantedGen++
        pendingUrl = url
        pendingHw = hwDecode
        if (layout.isAttachedToWindow) {
            startPending()
            return
        }
        // Not on screen yet: wait for the view. One listener at most; it starts whatever is newest.
        if (attachListener == null) {
            val l = object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    v.removeOnAttachStateChangeListener(this)
                    attachListener = null
                    startPending()
                }

                override fun onViewDetachedFromWindow(v: View) {}
            }
            attachListener = l
            layout.addOnAttachStateChangeListener(l)
        }
    }

    /** Main thread. Starts the newest requested stream, if it is still wanted. */
    private fun startPending() {
        if (released) return
        val url = pendingUrl ?: return
        val hw = pendingHw
        pendingUrl = null
        val gen = wantedGen
        statsAt = 0L
        statFrames = -1L
        statBytes = -1L
        try {
            if (!viewsAttached) {
                // Last argument: TextureView for an overlay (see the class notes), SurfaceView otherwise.
                mediaPlayer.attachViews(layout, null, false, overlay)
                viewsAttached = true
            }
            mediaPlayer.setVideoScale(
                if (cfg.scale == ScaleMode.FILL) MediaPlayer.ScaleType.SURFACE_FILL
                else MediaPlayer.ScaleType.SURFACE_BEST_FIT
            )
        } catch (e: Exception) {
            startFailed(gen, e)
            return
        }
        runCtl {
            if (released || gen != wantedGen) return@runCtl
            try { mediaPlayer.stop() } catch (_: Exception) {}
            activeGen = -1L
            if (released || gen != wantedGen) return@runCtl
            try {
                val media = Media(libVlc, Uri.parse(NetUtil.withCredentials(url, cfg.username, cfg.password)))
                media.setHWDecoderEnabled(hw, false)
                media.addOption(":network-caching=${cfg.latencyMs}")
                if (cfg.tcp) media.addOption(":rtsp-tcp")
                if (!cfg.audio) media.addOption(":no-audio")
                val old: Media?
                synchronized(lock) {
                    old = currentMedia
                    currentMedia = media
                }
                mediaPlayer.setMedia(media)
                try { old?.release() } catch (_: Exception) {}
                if (!released) {
                    activeGen = gen
                    mediaPlayer.play()
                }
            } catch (e: Throwable) {
                // The session re-posts listener calls to the main thread, so calling it from here is safe.
                startFailed(gen, e)
            }
        }
    }

    override fun stop() {
        if (released) return
        wantedGen++
        pendingUrl = null
        runCtl {
            if (!released) {
                try { mediaPlayer.stop() } catch (_: Exception) {}
            }
            activeGen = -1L
        }
    }

    override fun release() {
        if (released) return
        released = true
        listener = null
        pendingUrl = null
        attachListener?.let { try { layout.removeOnAttachStateChangeListener(it) } catch (_: Exception) {} }
        attachListener = null
        try { mediaPlayer.setEventListener(null) } catch (_: Exception) {}
        try { if (viewsAttached) mediaPlayer.detachViews() } catch (_: Exception) {}
        viewsAttached = false
        runCtl {
            try { mediaPlayer.stop() } catch (_: Exception) {}
            val m: Media?
            synchronized(lock) {
                alive = false
                m = currentMedia
                currentMedia = null
            }
            try { mediaPlayer.release() } catch (_: Exception) {}
            try { m?.release() } catch (_: Exception) {}
            // The shared engine (VlcEngine) stays: the next camera player reuses it.
        }
        ctl.shutdown()
    }

    private fun refreshStats() {
        val now = SystemClock.elapsedRealtime()
        if (now - statsAt < 300) return
        statsAt = now
        synchronized(lock) {
            try {
                val st = if (alive) currentMedia?.stats else null
                statFrames = st?.displayedPictures?.toLong() ?: -1L
                statBytes = st?.readBytes?.toLong() ?: -1L
            } catch (_: Throwable) {
                statFrames = -1L
                statBytes = -1L
            }
        }
    }

    override fun progressMarker(): Long {
        if (released) return eventCounter
        refreshStats()
        return eventCounter + statBytes.coerceAtLeast(0) + statFrames.coerceAtLeast(0)
    }

    override fun framesRendered(): Long {
        if (released) return -1
        refreshStats()
        return statFrames
    }

    override fun bytesReceived(): Long {
        if (released) return -1
        refreshStats()
        return statBytes
    }

    /**
     * For a live stream VLC's play time should advance exactly as fast as the wall clock. When it
     * advances slower, the picture is falling behind (a buffer growing inside VLC). The first
     * reading of a connection sets the baseline; if VLC later jumps ahead (drops late frames),
     * the baseline follows, so this only ever measures the extra delay.
     *
     * Clock drift: the camera's clock and the tablet's never run at exactly the same speed (typically a few hundredths
     * of a millisecond per second apart). Over a day that alone added up to several seconds, which looked like falling
     * behind and made the session reconnect for nothing: one of the "random" restarts. The baseline now creeps by up to
     * 0.2 ms per second ([DRIFT_ALLOWANCE], 0.72 s an hour), far more than real clock drift and far less than a
     * buffer that is really growing (seconds per minute), so real delay is still caught.
     *
     * Timestamp jumps (Dec 13, owner's log: "Picture fell 89478s behind live; reconnecting" every two minutes): the
     * play time comes from the stream's RTP timestamps. When one wraps (a 32-bit counter: on a 48 kHz audio clock
     * 2^32 / 48000 = 89478 s) or the camera resets it, the play time leaps backwards and the gap leaps by a day in a
     * single reading. A real growing buffer adds at most seconds per minute, so a play time that goes backwards, or
     * a gap that grows by more than [MAX_STEP_MS] between two readings, only resets the baseline.
     */
    override fun behindLiveMs(): Long {
        if (released) return -1
        val gen = activeGen
        if (gen < 0 || gen != wantedGen) return -1
        val t: Long
        synchronized(lock) {
            if (!alive) return -1
            t = try { mediaPlayer.time } catch (_: Throwable) { -1L }
        }
        if (t <= 0) return -1
        val now = SystemClock.elapsedRealtime()
        val gap = now - t
        val jumped = lagGen == gen && (t < lagLastT || gap - lagLastGap > MAX_STEP_MS)
        lagLastT = t
        lagLastGap = gap
        if (lagGen != gen || jumped) {
            lagGen = gen
            lagBase = gap
            lagBaseAt = now
            return 0
        }
        val allowed = lagBase + ((now - lagBaseAt) * DRIFT_ALLOWANCE).toLong()
        if (gap <= allowed) {
            // On time (or ahead): this reading becomes the new baseline.
            lagBase = gap
            lagBaseAt = now
            return 0
        }
        return gap - allowed
    }

    private companion object {
        /** How much the camera's clock may run slow against the tablet's before it counts as delay (200 ppm). */
        const val DRIFT_ALLOWANCE = 0.0002
        /** More extra delay than this between two readings (about half a second apart) is a timestamp jump, not lag. */
        const val MAX_STEP_MS = 15_000L
    }
}
