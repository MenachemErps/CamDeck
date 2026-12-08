package app.camdeck.player

import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.view.View
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.camdeck.data.CameraConfig
import app.camdeck.data.ScaleMode
import app.camdeck.util.NetUtil

/**
 * Media3 ExoPlayer engine (Google's open-source player) as an alternative to VLC.
 * ExoPlayer must be used from the thread that created it (the main thread); its own calls don't block.
 */
@OptIn(UnstableApi::class)
class ExoStreamPlayer(context: Context, private val cfg: CameraConfig) : StreamPlayer {
    private val playerView = PlayerView(context)
    private val player: ExoPlayer
    private var frames = 0L
    private var released = false

    /** Read by the codec selector each time a decoder is created (on every prepare). */
    @Volatile private var preferSoftware = false

    override var listener: StreamPlayer.Listener? = null
    override val view: View get() = playerView

    init {
        val minBuffer = cfg.latencyMs.coerceAtLeast(500)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(minBuffer, (minBuffer * 4).coerceAtLeast(2000), 250, 500)
            .build()
        val selector = MediaCodecSelector { mimeType, secure, tunneling ->
            val all = MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, secure, tunneling)
            if (preferSoftware) all.sortedBy { if (it.softwareOnly) 0 else 1 } else all
        }
        val renderers = DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)   // try the next decoder if the first one fails to start
            .setMediaCodecSelector(selector)
        player = ExoPlayer.Builder(context, renderers).setLoadControl(loadControl).build()
        player.volume = if (cfg.audio) 1f else 0f
        playerView.useController = false
        playerView.resizeMode = if (cfg.scale == ScaleMode.FILL) {
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        } else {
            AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        playerView.setShutterBackgroundColor(Color.BLACK)
        playerView.setKeepContentOnPlayerReset(true)
        playerView.player = player
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_READY -> listener?.onPlaying()
                    Player.STATE_ENDED -> listener?.onEnded()
                    else -> {}
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                listener?.onError("${error.errorCodeName}: ${error.message ?: "playback error"}")
            }

            override fun onRenderedFirstFrame() {
                frames++
                listener?.onFirstFrame()
            }
        })
    }

    override fun play(url: String, hwDecode: Boolean) {
        if (released) return
        preferSoftware = !hwDecode
        // Camera login (Settings -> camera -> Username / Password) goes into the address.
        val source = RtspMediaSource.Factory()
            .setForceUseRtpTcp(cfg.tcp)
            .setTimeoutMs(8_000)
            .createMediaSource(MediaItem.fromUri(Uri.parse(NetUtil.withCredentials(url, cfg.username, cfg.password))))
        player.setMediaSource(source)
        player.prepare()
        player.playWhenReady = true
    }

    override fun stop() {
        if (released) return
        try { player.stop() } catch (_: Exception) {}
    }

    override fun release() {
        if (released) return
        released = true
        listener = null
        try {
            playerView.player = null
            player.release()
        } catch (_: Exception) {
        }
    }

    private fun renderedCount(): Long {
        return try {
            val counters = player.videoDecoderCounters ?: return 0L
            counters.ensureUpdated()
            counters.renderedOutputBufferCount.toLong()
        } catch (_: Throwable) {
            0L
        }
    }

    override fun progressMarker(): Long {
        if (released) return frames
        var marker = frames
        try {
            marker += player.totalBufferedDuration
            marker += renderedCount()
        } catch (_: Throwable) {
        }
        return marker
    }

    /** Rendered output buffers of the current decoder. Only changes matter, so a reset to 0 is fine. */
    override fun framesRendered(): Long = if (released) -1L else renderedCount()

    override fun bytesReceived(): Long = -1L
}
