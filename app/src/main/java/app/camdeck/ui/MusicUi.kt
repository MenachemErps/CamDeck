package app.camdeck.ui

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.camdeck.music.MusicPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.sin

// Parts shared by the music tile (MusicViews.kt), the strip (MusicStrip.kt), the big player and the library rows, so they all look
// the same (Material 3 pass, Dec 16): the Material Symbols the player uses, the playing bars, the cover's colours, the line under a
// song's title, and the shuffle / repeat toggles.

/**
 * The Material Symbols (filled, 24 dp) the music screens use, as vectors in the app: material-icons-core doesn't have the media
 * symbols, and the full icon library is several megabytes. Each has a spoken label where it is used.
 */
internal object MusicIcons {
    private fun icon(name: String, vararg paths: String): ImageVector {
        val b = ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        for (p in paths) b.addPath(pathData = addPathNodes(p), fill = SolidColor(Color.Black))
        return b.build()
    }

    val Play: ImageVector by lazy { icon("Play", "M8,5v14l11,-7z") }
    val Pause: ImageVector by lazy { icon("Pause", "M6,19h4V5H6v14zM14,5v14h4V5h-4z") }
    val SkipNext: ImageVector by lazy { icon("SkipNext", "M6,18l8.5,-6L6,6v12zM16,6v12h2V6h-2z") }
    val SkipPrevious: ImageVector by lazy { icon("SkipPrevious", "M6,6h2v12H6zM9.5,12l8.5,6V6z") }
    val Shuffle: ImageVector by lazy {
        icon(
            "Shuffle",
            "M10.59,9.17L5.41,4L4,5.41l5.17,5.17l1.42,-1.41zM14.5,4l2.04,2.04L4,18.59L5.41,20L17.96,7.46L20,9.5V4h-5.5z" +
                "M14.83,13.41l-1.41,1.41l3.13,3.13L14.5,20H20v-5.5l-2.04,2.04l-3.13,-3.13z"
        )
    }
    val Repeat: ImageVector by lazy { icon("Repeat", "M7,7h10v3l4,-4l-4,-4v3H5v6h2V7zM17,17H7v-3l-4,4l4,4v-3h12v-6h-2v4z") }
    val RepeatOne: ImageVector by lazy {
        icon("RepeatOne", "M7,7h10v3l4,-4l-4,-4v3H5v6h2V7zM17,17H7v-3l-4,4l4,4v-3h12v-6h-2v4zM13,15V9h-1l-2,1v1h1.5v4H13z")
    }
    val Bluetooth: ImageVector by lazy {
        icon(
            "Bluetooth",
            "M17.71,7.71L12,2h-1v7.59L6.41,5L5,6.41L10.59,12L5,17.59L6.41,19L11,14.41V22h1l5.71,-5.71l-4.3,-4.29l4.3,-4.29z" +
                "M13,5.83l1.88,1.88L13,9.59V5.83zM14.88,16.29L13,18.17v-3.76l1.88,1.88z"
        )
    }
    val VolumeUp: ImageVector by lazy {
        icon(
            "VolumeUp",
            "M3,9v6h4l5,5V4L7,9H3zM16.5,12c0,-1.77 -1.02,-3.29 -2.5,-4.03v8.05c1.48,-0.73 2.5,-2.25 2.5,-4.02z" +
                "M14,3.23v2.06c2.89,0.86 5,3.54 5,6.71s-2.11,5.85 -5,6.71v2.06c4.01,-0.91 7,-4.49 7,-8.77s-2.99,-7.86 -7,-8.77z"
        )
    }
    val VolumeDown: ImageVector by lazy {
        icon("VolumeDown", "M18.5,12c0,-1.77 -1.02,-3.29 -2.5,-4.03v8.05c1.48,-0.73 2.5,-2.25 2.5,-4.02zM5,9v6h4l5,5V4L9,9H5z")
    }
    val Bedtime: ImageVector by lazy {
        icon("Bedtime", "M12.34,2.02C6.59,1.82 2,6.42 2,12c0,5.52 4.48,10 10,10c3.71,0 6.93,-2.02 8.66,-5.02C13.15,16.73 8.57,8.55 12.34,2.02z")
    }
    val Note: ImageVector by lazy {
        icon("MusicNote", "M12,3v10.55c-0.59,-0.34 -1.27,-0.55 -2,-0.55c-2.21,0 -4,1.79 -4,4s1.79,4 4,4s4,-1.79 4,-4V7h4V3h-6z")
    }
    val Folder: ImageVector by lazy {
        icon("Folder", "M10,4H4c-1.1,0 -1.99,0.9 -1.99,2L2,18c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V8c0,-1.1 -0.9,-2 -2,-2h-8l-2,-2z")
    }
    val PushPin: ImageVector by lazy {
        icon(
            "PushPin",
            "M16,9V4h1c0.55,0 1,-0.45 1,-1s-0.45,-1 -1,-1H7C6.45,2 6,2.45 6,3s0.45,1 1,1h1v5c0,1.66 -1.34,3 -3,3v2h5.97v7l1,1l1,-1v-7H19v-2c-1.66,0 -3,-1.34 -3,-3z"
        )
    }
    val Public: ImageVector by lazy {
        icon(
            "Public",
            "M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10s10,-4.48 10,-10S17.52,2 12,2zM11,19.93c-3.95,-0.49 -7,-3.85 -7,-7.93c0,-0.62 0.08,-1.21 0.21,-1.79L9,15v1" +
                "c0,1.1 0.9,2 2,2v1.93zM17.9,17.39c-0.26,-0.81 -1,-1.39 -1.9,-1.39h-1v-3c0,-0.55 -0.45,-1 -1,-1H8v-2h2c0.55,0 1,-0.45 1,-1V7h2" +
                "c1.1,0 2,-0.9 2,-2v-0.41c2.93,1.19 5,4.06 5,7.41c0,2.08 -0.8,3.97 -2.1,5.39z"
        )
    }
}

/**
 * Three bouncing bars, like other players show on the track that is playing. The bars move about nine times a second and only the
 * drawing is redone (nothing is recomposed), so a tablet that plays music all day isn't redrawing the screen every frame for them.
 */
@Composable
internal fun EqBars(color: Color, modifier: Modifier = Modifier.size(18.dp)) {
    val phase = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(110)
            phase.floatValue = (phase.floatValue + 0.11f) % 1000f
        }
    }
    Canvas(modifier) {
        val t = phase.floatValue
        val bw = size.width / 5f
        for (i in 0 until 3) {
            val f = 0.3f + 0.7f * abs(sin(t * EQ_SPEED[i] + i * 1.3f))
            val h = size.height * f
            drawRoundRect(color, Offset(bw * (i * 2), size.height - h), Size(bw, h), CornerRadius(bw / 2))
        }
    }
}

private val EQ_SPEED = floatArrayOf(7.5f, 6.1f, 8.7f)

/** The cover's colours: [tint] for the soft wash behind the player, [scheme] the theme with the cover's hue in its accent colours. */
internal class MusicArtColors(val tint: Color, val scheme: ColorScheme)

/**
 * The colours of [track]'s cover ([MusicArtSeed]), fading when the track changes. A grey cover, no cover, or nothing playing: no
 * wash and the app's own colours.
 */
@Composable
internal fun rememberMusicArtColors(track: MusicPlayer.Track?, tintAlpha: Float = 0.42f): MusicArtColors {
    val context = LocalContext.current
    val base = MaterialTheme.colorScheme
    val dark = base.surface.luminance() < 0.5f
    val artV by MusicPlayer.artVersion.collectAsState()
    val seed by produceState<MusicArtSeed.Seed?>(null, track?.id, artV) {
        value = try {
            val b = if (track == null) null else MusicPlayer.art(context, track, 128)
            if (b == null) null else withContext(Dispatchers.Default) { MusicArtSeed.pick(coverPixels(b)) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }
    val scheme = remember(base, seed, dark) { musicArtScheme(base, seed, dark) }
    val target = if (seed == null) Color.Transparent else scheme.primaryContainer.copy(alpha = tintAlpha)
    val tint by animateColorAsState(target, tween(600), label = "artTint")
    return MusicArtColors(tint, scheme)
}

/** The cover as 32 x 32 pixels. The cover itself is cached by the player, so it is copied, never changed or recycled. */
private fun coverPixels(b: Bitmap): IntArray {
    val soft = if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b
    val small = Bitmap.createScaledBitmap(soft, 32, 32, true)
    val px = IntArray(32 * 32)
    small.getPixels(px, 0, 32, 0, 0, 32, 32)
    return px
}

/** [base] with its primary and secondary-container colours made from [seed] at the tones in [MusicArtSeed]. */
internal fun musicArtScheme(base: ColorScheme, seed: MusicArtSeed.Seed?, dark: Boolean): ColorScheme {
    if (seed == null) return base
    val s = seed.sat.coerceIn(MusicArtSeed.SAT_MIN, MusicArtSeed.SAT_MAX)
    val s2 = s * MusicArtSeed.SECONDARY_SAT
    val t = if (dark) MusicArtSeed.DARK else MusicArtSeed.LIGHT
    fun c(sat: Float, l: Float) = Color(MusicArtSeed.fromHsl(seed.hue, sat, l))
    return base.copy(
        primary = c(s, t.primary),
        onPrimary = if (dark) c(s, t.onPrimary) else Color.White,
        primaryContainer = c(s, t.container),
        onPrimaryContainer = c(s, t.onContainer),
        secondaryContainer = c(s2, t.secondaryContainer),
        onSecondaryContainer = c(s2, t.onSecondaryContainer),
    )
}

/** "Artist · Album" for the line under a song's title (no symbols in the text; [MusicSubLine] shows them as icons). */
internal fun musicSubText(t: MusicPlayer.Track): String =
    listOf(t.artist, t.album).filter { it.isNotBlank() }.distinct().joinToString(" \u00B7 ")

/**
 * The line under a song's title, one line high: a lock while music is locked for Shabbos / Yom Tov, a globe for a song on a
 * network share, and the warning colour for a message from the player.
 */
@Composable
internal fun MusicSubLine(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    locked: Boolean = false,
    warn: Boolean = false,
    network: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val color = when {
        locked -> cs.tertiary
        warn -> Palette.Warn
        else -> cs.onSurfaceVariant
    }
    val icon = when {
        locked -> Icons.Filled.Lock
        network -> MusicIcons.Public
        else -> null
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, contentDescription = if (network && !locked) "Network share" else null, tint = color, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(Bidi.ltrLine(text), color = color, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Shuffle or repeat as a Material 3 icon toggle button: filled while it is on, with a spoken label and on / off state. */
@Composable
internal fun MusicModeToggle(icon: ImageVector, label: String, checked: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    FilledIconToggleButton(checked = checked, onCheckedChange = { onToggle() }, enabled = enabled) {
        Icon(icon, contentDescription = label)
    }
}

@Composable
internal fun MusicShuffleToggle(st: MusicPlayer.State, enabled: Boolean) {
    MusicModeToggle(MusicIcons.Shuffle, "Shuffle", st.shuffle, enabled) { MusicPlayer.setShuffle(!st.shuffle) }
}

@Composable
internal fun MusicRepeatToggle(st: MusicPlayer.State, enabled: Boolean) {
    MusicModeToggle(
        if (st.repeat == MusicPlayer.Repeat.ONE) MusicIcons.RepeatOne else MusicIcons.Repeat,
        st.repeat.label, st.repeat != MusicPlayer.Repeat.OFF, enabled,
    ) { MusicPlayer.cycleRepeat() }
}
