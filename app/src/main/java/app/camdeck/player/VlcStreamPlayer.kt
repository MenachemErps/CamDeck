package app.camdeck.player

import android.content.Context
import android.net.Uri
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
 * libVLC engine: the same decoder the Raspberry Pi script used through cvlc.
 *
 * Threading rules (the cause of several freezes before 1.1.0):
 *  - libVLC's stop() and release() wait for the RTSP teardown. On a stalled network that can take
 *    seconds, and when it ran on the main thread the whole app (clock, cards, other cameras) froze.
 *    All start/stop/release calls now run in order on one private "vlc-ctl" thread.
 *  - attachViews/detachViews touch Android views, so they stay on the main thread.
 *  - The Media object is shared between the control thread (which replaces and frees it) and the
 *    main thread (which reads its statistics). Every access goes through [lock] so a statistics read
 *    can never touch a Media that was just freed (that would be a native crash, not an exception).
 *
 * Play numbers (fixes for two reconnect bugs):
 *  - Every play() and stop() takes a new number ([wantedGen]). A start that is still waiting for the
 *    video view, or still queued on the control thread, only runs if no newer play()/stop() came in
 *    after it. Before, each play() while the view was off screen added another waiting start; they
 *    all ran when the view came back (a burst of restarts), and a start could even run after stop().
 *  - The control thread records which play number is actually running ([activeGen]). Playing /
 *    error / end events are only passed on while that is the play the session asked for. Before, an
 *    error or "ended" from the old connection, arriving late while VLC was still tearing it down,
 *    looked like a failure of the new attempt and caused an extra retry with a longer wait.
 */
class VlcStreamPlayer(context: Context, private val cfg: CameraConfig) : StreamPlayer {
    private val libVlc: LibVLC
    private val mediaPlayer: MediaPlayer
    private val layout = VLCVideoLayout(context)
    private val ctl: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "vlc-ctl-${cfg.name}").apply { isDaemon = true }
    }
    private val lock = Any()

    private var currentMedia: Media? = null      // guarded by lock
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

    override var listener: StreamPlayer.Listener? = null
    override val view: View get() = layout

    init {
        val options = arrayListOf(
            "--drop-late-frames",
            "--skip-frames",
            // UniFi/4K keyframes are bigger than live555's default buffer ("frame too large" stalls)
            "--rtsp-frame-buffer-size=1000000",
            // Live cameras: don't let VLC's clock smoothing hold pictures back. When a camera's
            // timestamps jump, the default clock can decide every frame is "too late" and drop all
            // of them: data keeps flowing but the picture freezes.
            "--clock-jitter=0",
            "--clock-synchro=0",
        )
        if (cfg.tcp) options += "--rtsp-tcp"
        if (!cfg.audio) options += "--no-audio"
        libVlc = LibVLC(context.applicationContext, options)
        mediaPlayer = MediaPlayer(libVlc)
        mediaPlayer.setEventListener(object : MediaPlayer.EventListener {
            override fun onEvent(event: MediaPlayer.Event) {
                handleEvent(event)
            }
        })
    }

    private fun handleEvent(event: MediaPlayer.Event) {
        if (released) return
        // Events from a connection the session no longer wants (an old one being torn down, or one
        // already stopped) must not count as the current attempt's success or failure.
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
        if (!viewsAttached) {
            mediaPlayer.attachViews(layout, null, false, false)
            viewsAttached = true
        }
        mediaPlayer.setVideoScale(
            if (cfg.scale == ScaleMode.FILL) MediaPlayer.ScaleType.SURFACE_FILL
            else MediaPlayer.ScaleType.SURFACE_BEST_FIT
        )
        runCtl {
            // A newer play() or a stop() came in while this was queued: skip it.
            if (released || gen != wantedGen) return@runCtl
            try { mediaPlayer.stop() } catch (_: Exception) {}
            activeGen = -1L
            if (released || gen != wantedGen) return@runCtl
            // Camera login (Settings -> camera -> Username / Password) goes into the address.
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
        // Views must be detached on the main thread, before the native player goes away.
        try { if (viewsAttached) mediaPlayer.detachViews() } catch (_: Exception) {}
        viewsAttached = false
        runCtl {
            try { mediaPlayer.stop() } catch (_: Exception) {}
            try { mediaPlayer.release() } catch (_: Exception) {}
            val m: Media?
            synchronized(lock) {
                m = currentMedia
                currentMedia = null
            }
            try { m?.release() } catch (_: Exception) {}
            try { libVlc.release() } catch (_: Exception) {}
        }
        ctl.shutdown()
    }

    override fun progressMarker(): Long {
        var marker = eventCounter
        synchronized(lock) {
            try {
                val stats = currentMedia?.stats
                if (stats != null) marker += stats.readBytes.toLong() + stats.displayedPictures.toLong()
            } catch (_: Throwable) {
            }
        }
        return marker
    }

    override fun framesRendered(): Long {
        if (released) return -1
        synchronized(lock) {
            return try {
                currentMedia?.stats?.displayedPictures?.toLong() ?: -1L
            } catch (_: Throwable) {
                -1L
            }
        }
    }

    override fun bytesReceived(): Long {
        if (released) return -1
        synchronized(lock) {
            return try {
                currentMedia?.stats?.readBytes?.toLong() ?: -1L
            } catch (_: Throwable) {
                -1L
            }
        }
    }
}
