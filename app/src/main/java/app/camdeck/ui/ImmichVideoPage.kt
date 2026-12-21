package app.camdeck.ui

import android.content.ContextWrapper
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import app.camdeck.AppState
import app.camdeck.info.ImmichMemories
import app.camdeck.info.VideoRules
import app.camdeck.music.MusicPlayer
import app.camdeck.util.EventLog
import kotlinx.coroutines.delay

private const val IDLE = 0
private const val LOADING = 1
private const val PLAYING = 2

private val DIM = Color(0xB3000000)

/** Material's "volume off" glyph; the app's own icon set ([MusicIcons]) has the speaker but not the muted speaker. */
private val VolumeOffIcon: ImageVector by lazy {
    ImageVector.Builder(name = "VolumeOff", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(
            pathData = addPathNodes(
                "M16.5,12c0,-1.77 -1.02,-3.29 -2.5,-4.03v2.21l2.45,2.45c0.03,-0.2 0.05,-0.41 0.05,-0.63z" +
                    "M19,12c0,0.94 -0.2,1.82 -0.54,2.64l1.51,1.51C20.63,14.91 21,13.5 21,12c0,-4.28 -2.99,-7.86 -7,-8.77v2.06c2.89,0.86 5,3.54 5,6.71z" +
                    "M4.27,3L3,4.27 7.73,9H3v6h4l5,5v-6.73l4.25,4.25c-0.67,0.52 -1.42,0.93 -2.25,1.18v2.06c1.38,-0.31 2.63,-0.95 3.69,-1.81L19.73,21 21,19.73l-9,-9L4.27,3z" +
                    "M12,4L9.91,6.09 12,8.18V4z"
            ),
            fill = SolidColor(Color.Black),
        )
        .build()
}

/**
 * One video page of the photo viewer. It shows the still picture ([still]) with a play button. Tapping play checks that Immich will
 * play the video ([ImmichMemories.openVideoStream], with a Cancel button) and then streams it with sound on, with play / pause, a seek
 * bar, the time and a mute / unmute button. The video is never downloaded or saved: the player reads it from Immich as it plays, so
 * a long or large video starts in a few seconds. Nothing is fetched or played until play is tapped.
 *
 * Only one video plays at a time because only the current page has a player: swiping to another page (or closing the viewer)
 * cancels a running check and releases the player, which closes the connection. A video that can't be played (a format this
 * tablet can't decode, Immich not reachable) goes back to its still with a one-line reason; the viewer never crashes or closes
 * because of it. [onBusy] tells the viewer (id, true) while this page is opening or playing, so the slideshow doesn't move on in the middle.
 */
@Composable
internal fun VideoPage(
    p: ImmichMemories.Photo,
    current: Boolean,
    onTap: () -> Unit,
    onBusy: (String, Boolean) -> Unit,
    still: @Composable () -> Unit,
) {
    var phase by remember(p.id) { mutableIntStateOf(IDLE) }
    var stream by remember(p.id) { mutableStateOf<ImmichMemories.VideoStream?>(null) }
    var note by remember(p.id) { mutableStateOf(ImmichMemories.videoNote(p.id)) }
    // False once the video has played to its end, so the slideshow may go on.
    var active by remember(p.id) { mutableStateOf(true) }
    val busyNow by rememberUpdatedState(onBusy)

    LaunchedEffect(current) {
        if (!current) {
            phase = IDLE
            stream = null
        }
    }
    LaunchedEffect(phase, active) { busyNow(p.id, phase == LOADING || (phase == PLAYING && active)) }
    DisposableEffect(p.id) { onDispose { busyNow(p.id, false) } }

    // Cancel (phase back to IDLE) or swiping away cancels this effect, so a late answer is never used.
    LaunchedEffect(phase, current) {
        if (phase != LOADING || !current) return@LaunchedEffect
        val r = ImmichMemories.openVideoStream(p.id)
        if (r.uri != null) {
            note = ""
            active = true
            stream = r
            phase = PLAYING
        } else {
            note = r.note
            phase = IDLE
        }
    }

    Box(Modifier.fillMaxSize()) {
        val st = stream
        if (phase == PLAYING && st != null) {
            VideoPlayer(
                stream = st,
                onTap = onTap,
                onActive = { active = it },
                onProblem = { msg, permanent ->
                    if (permanent) ImmichMemories.noteVideoProblem(p.id, msg)
                    note = msg
                    stream = null
                    phase = IDLE
                },
                startMuted = false,
            )
        } else {
            still()
            Row(
                Modifier.align(Alignment.TopStart).padding(12.dp).background(DIM, RoundedCornerShape(50))
                    .padding(horizontal = 10.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.PlayArrow, null, Modifier.size(14.dp), tint = Color.White)
                Text(
                    if (p.durSec > 0) "Video \u00B7 " + VideoRules.clock(p.durSec * 1000L) else "Video",
                    color = Color.White, style = MaterialTheme.typography.labelSmall,
                )
            }
            if (phase == LOADING) {
                Column(
                    Modifier.align(Alignment.Center).background(DIM, RoundedCornerShape(16.dp)).padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp, modifier = Modifier.size(40.dp))
                    Text(
                        "Opening the video\u2026",
                        color = Color.White, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp),
                    )
                    TextButton(onClick = { phase = IDLE; AppState.touch() }) { Text("Cancel", color = Color.White) }
                }
            } else {
                Box(
                    Modifier.align(Alignment.Center).size(72.dp).background(DIM, CircleShape)
                        .clickable(onClickLabel = "Play video", role = Role.Button) {
                            note = ""
                            phase = LOADING
                            AppState.touch()
                        },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.PlayArrow, "Play video", Modifier.size(44.dp), tint = Color.White) }
            }
            val msg = note
            if (msg.isNotBlank() && phase != LOADING) {
                Text(
                    msg, color = Color.White, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp).background(DIM, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}

/**
 * The player for one streamed video: Media3 ExoPlayer, created when this appears and released when it leaves (which also closes the
 * connection to Immich). It reads the video over HTTP with the API key header and plays while it loads; seeking uses range
 * requests, so nothing is saved on the tablet. The buffer is small (about 15 s, at most 24 MB) so a big video can't use up memory or
 * the network the cameras need. Starts muted or with sound on depending on [startMuted]. The player is paused when the app is stopped, so a video
 * never keeps running behind another app. Any playback error goes to [onProblem] (the reason, and whether it will be the same next time).
 */
@OptIn(UnstableApi::class)
@Composable
internal fun VideoPlayer(
    stream: ImmichMemories.VideoStream,
    onTap: () -> Unit,
    onActive: (Boolean) -> Unit,
    onProblem: (String, Boolean) -> Unit,
    startMuted: Boolean = true,
) {
    val context = LocalContext.current
    val tapNow by rememberUpdatedState(onTap)
    val activeNow by rememberUpdatedState(onActive)
    val problemNow by rememberUpdatedState(onProblem)
    val key = stream.uri.orEmpty()
    var exo by remember(key) { mutableStateOf<ExoPlayer?>(null) }
    var surface by remember(key) { mutableStateOf<PlayerView?>(null) }
    var wantPlay by remember(key) { mutableStateOf(true) }
    var ended by remember(key) { mutableStateOf(false) }
    var buffering by remember(key) { mutableStateOf(true) }
    var muted by remember(key) { mutableStateOf(startMuted) }
    var pos by remember(key) { mutableLongStateOf(0L) }
    var dur by remember(key) { mutableLongStateOf(0L) }
    var drag by remember(key) { mutableStateOf<Float?>(null) }

    DisposableEffect(key) {
        val pl = try {
            ExoPlayer.Builder(context, DefaultRenderersFactory(context).setEnableDecoderFallback(true))
                // About 15 s ahead and never more than 24 MB, however high the video's bit rate is (a long 4K video must not fill the tablet's memory).
                .setLoadControl(
                    DefaultLoadControl.Builder()
                        .setBufferDurationsMs(3_000, 15_000, 1_000, 2_000)
                        .setTargetBufferBytes(24 * 1024 * 1024)
                        .setPrioritizeTimeOverSizeThresholds(false)
                        .build()
                )
                // No audio focus: starting a muted clip must not pause the music (Zemer) that may be playing.
                // When unmuted, MusicPlayer.pauseForVideoSound() pauses CamDeck's music sources explicitly.
                .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), false)
                .build()
        } catch (e: Exception) {
            null
        }
        if (pl == null) {
            problemNow("This tablet couldn't start its video player, so only the picture is shown.", true)
            return@DisposableEffect onDispose { }
        }
        pl.volume = if (startMuted) 0f else 1f
        pl.repeatMode = Player.REPEAT_MODE_OFF
        pl.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                wantPlay = playWhenReady
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                ended = playbackState == Player.STATE_ENDED
                buffering = playbackState == Player.STATE_BUFFERING
            }

            override fun onPlayerError(error: PlaybackException) {
                // Only the error's name is logged: the address and key are never written to the log.
                EventLog.log("Photos", "A video couldn't be played: " + error.errorCodeName)
                val code = (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
                val network = error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED
                val problem = VideoRules.problem(code, network, error.errorCodeName)
                problemNow(problem.note, problem.remember)
            }
        })
        try {
            // A file: address is a saved UniFi video clip (see docs/clips.md), read from the tablet; anything else is streamed over HTTP.
            val source: DataSource.Factory = if (key.startsWith("file:")) {
                FileDataSource.Factory()
            } else {
                DefaultHttpDataSource.Factory()
                    .setDefaultRequestProperties(stream.headers)
                    .setConnectTimeoutMs(10_000)
                    .setReadTimeoutMs(20_000)
            }
            pl.setMediaSource(ProgressiveMediaSource.Factory(source).createMediaSource(MediaItem.fromUri(key)))
            pl.prepare()
            pl.playWhenReady = true
        } catch (e: Exception) {
            problemNow("This video couldn't be opened, so only its picture is shown.", false)
        }
        // The picture view is made here too, so it is detached from the player before the player is released (as the camera player does).
        val view = PlayerView(context).apply {
            useController = false
            this.player = pl
        }
        surface = view
        exo = pl
        onDispose {
            exo = null
            surface = null
            try { view.player = null } catch (_: Exception) {}
            try { pl.release() } catch (_: Exception) {}
        }
    }

    LaunchedEffect(ended) { activeNow(!ended) }
    LaunchedEffect(exo, muted) {
        exo?.volume = if (muted) 0f else 1f
        // The player takes no audio focus (so a muted clip never stops the music), so when the sound is switched on the music
        // is paused here instead of playing under the video.
        if (!muted && exo != null) MusicPlayer.pauseForVideoSound()
    }

    // A video never keeps playing behind another app or with the screen off.
    val owner = remember(context) {
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }.firstOrNull { it is LifecycleOwner } as? LifecycleOwner
    }
    DisposableEffect(owner, exo) {
        val pl = exo
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) try { pl?.pause() } catch (_: Exception) {}
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }

    // Position and length for the seek bar; while a video plays the viewer counts as in use, so it isn't closed for being idle.
    LaunchedEffect(exo) {
        val pl = exo ?: return@LaunchedEffect
        while (true) {
            var active = false
            try {
                if (drag == null) pos = pl.currentPosition.coerceAtLeast(0L)
                val d = pl.duration
                dur = if (d == C.TIME_UNSET || d < 0L) 0L else d
                // Opening a slow connection counts as use too, so the viewer isn't closed for being idle while the video loads.
                active = pl.isPlaying || pl.playbackState == Player.STATE_BUFFERING
                if (active) AppState.touch()
            } catch (_: Exception) {
            }
            delay(if (active) 250 else 1000)
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val v = surface
        if (v != null) AndroidView(factory = { v }, modifier = Modifier.fillMaxSize())
        if (buffering && !ended) {
            CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp, modifier = Modifier.align(Alignment.Center).size(40.dp))
        }
        // A tap on the picture shows or hides the thumbnail strip, like on a photo.
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onTap = { tapNow() }) })
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                .padding(horizontal = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val showPause = wantPlay && !ended
                IconButton(onClick = {
                    AppState.touch()
                    val p = exo ?: return@IconButton
                    try {
                        if (ended) { p.seekTo(0L); p.play() } else if (wantPlay) p.pause() else p.play()
                    } catch (_: Exception) {}
                }) {
                    Icon(
                        if (showPause) MusicIcons.Pause else MusicIcons.Play,
                        if (ended) "Replay video" else if (showPause) "Pause video" else "Play video",
                        tint = Color.White,
                    )
                }
                Text(
                    VideoRules.clock(if (drag != null && dur > 0L) (dur * drag!!).toLong() else pos),
                    color = Color.White, style = MaterialTheme.typography.labelMedium,
                )
                Slider(
                    value = drag ?: if (dur > 0L) (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f,
                    onValueChange = { drag = it; AppState.touch() },
                    onValueChangeFinished = {
                        val d = drag
                        drag = null
                        if (d != null && dur > 0L) {
                            val ms = (dur * d).toLong().coerceIn(0L, dur)
                            try { exo?.seekTo(ms) } catch (_: Exception) {}
                            pos = ms
                        }
                    },
                    enabled = dur > 0L,
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color(0x66FFFFFF),
                        disabledThumbColor = Color(0x99FFFFFF), disabledActiveTrackColor = Color(0x99FFFFFF), disabledInactiveTrackColor = Color(0x33FFFFFF),
                    ),
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp).semantics { contentDescription = "Video position" },
                )
                Text(VideoRules.clock(dur), color = Color.White, style = MaterialTheme.typography.labelMedium)
                IconButton(onClick = { muted = !muted; AppState.touch() }) {
                    Icon(
                        if (muted) VolumeOffIcon else MusicIcons.VolumeUp,
                        if (muted) "Unmute video" else "Mute video",
                        tint = Color.White,
                    )
                }
            }
        }
    }
}
