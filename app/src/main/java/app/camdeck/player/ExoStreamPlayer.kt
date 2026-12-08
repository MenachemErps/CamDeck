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

/** Media3 ExoPlayer engine. Player operations must run on its creating (main) thread. */
@OptIn(UnstableApi::class)
class ExoStreamPlayer(context: Context, private val cfg: CameraConfig) : StreamPlayer {
    private val playerView = PlayerView(context)
    private val player: ExoPlayer
    private var firstFrames = 0L
    private var released = false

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
            .setEnableDecoderFallback(true)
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
                firstFrames++
                listener?.onFirstFrame()
            }
        })
    }

    override fun play(url: String, hwDecode: Boolean) {
        if (released) return
        preferSoftware = !hwDecode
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
        } catch (_: Exception) {}
    }

    /**
     * Pictures rendered by the video decoder, or -1 when this device/decoder doesn't report it.
     * -1 (not 0) matters: the interface promises -1 for "can't tell", so the session falls back to
     * the first-frame marker instead of treating a missing counter as "no pictures".
     */
    private fun renderedCount(): Long {
        return try {
            val counters = player.videoDecoderCounters ?: return -1L
            counters.ensureUpdated()
            counters.renderedOutputBufferCount.toLong()
        } catch (_: Throwable) {
            -1L
        }
    }

    /**
     * Only visible-frame evidence belongs in the freshness marker. Buffered duration can
     * change while the decoder is frozen and must never make a stalled picture look LIVE.
     * The first-frame callback remains a fallback for devices without decoder counters.
     */
    override fun progressMarker(): Long =
        if (released) firstFrames else firstFrames + renderedCount().coerceAtLeast(0L)

    override fun framesRendered(): Long = if (released) -1L else renderedCount()

    override fun bytesReceived(): Long = -1L
}
