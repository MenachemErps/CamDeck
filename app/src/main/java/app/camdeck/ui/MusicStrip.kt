package app.camdeck.ui

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.music.BluetoothAudio
import app.camdeck.music.MusicPlayer
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The music tile as a low bar (for a strip under the camera, like the zmanim bar). It always stays
 * one row - album art on the left, controls beside it - and adds more as the tile gets wider:
 *   narrow:  [art]  ⏮ ▶ ⏭
 *   medium:  [art]  title / artist                 ⏮ ▶ ⏭
 *   wide:    [art]  title / artist / next  | progress with times |  ⏮ ▶ ⏭
 *   widest:  ... plus shuffle, repeat, sleep and speaker
 * The background takes a soft tint from the album art. Tap the bar for the big player; the
 * buttons work in place. During the Shabbos / Yom Tov lock every control is disabled and the bar
 * says until when (when there is room for text).
 * Only the progress part follows the playing position (once a second); the rest redraws when the
 * track, play/pause or the lock changes.
 */
@Composable
internal fun MusicStrip(modifier: Modifier) {
    val context = LocalContext.current
    remember { MusicPlayer.init(context); true }
    val st by MusicPlayer.state.collectAsState()
    val tick by produceState(0) {
        while (true) {
            delay(15_000)
            value++
        }
    }
    val output = remember(tick, st.playing) { BluetoothAudio.outputName(context) }
    val next = remember(st.current, st.shuffle, st.repeat, st.queueSize) {
        try { MusicPlayer.upNext(1).firstOrNull()?.second } catch (_: Exception) { null }
    }
    val tint = stripTint(st.current)
    var open by remember { mutableStateOf(false) }
    if (open) MusicDialog { open = false }

    val cs = MaterialTheme.colorScheme
    val cur = st.current
    val lockUntil = st.lockUntil
    val locked = lockUntil != null
    val shape = RoundedCornerShape(24.dp)
    BoxWithConstraints(
        modifier
            .clip(shape)
            .background(Palette.Card)
            .background(Brush.horizontalGradient(listOf(tint, tint.copy(alpha = tint.alpha * 0.25f), Color.Transparent)))
            .border(1.dp, Palette.Stroke.copy(alpha = 0.6f), shape)
            .clickable { open = true }
    ) {
        val artSize = (maxHeight - 18.dp).coerceIn(32.dp, 112.dp)
        val roomy = maxHeight >= 70.dp
        // What fits next to the art and the three buttons (about 170 dp together with the art).
        val free = maxWidth - artSize - 170.dp
        val showText = free >= 150.dp
        val showProgress = free >= 380.dp
        val showModes = free >= 560.dp
        val playSize = (if (roomy) 54.dp else 46.dp).coerceAtMost(maxHeight - 8.dp).coerceAtLeast(36.dp)
        Row(
            Modifier.fillMaxSize().padding(start = 10.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StripArt(cur, artSize, Modifier.alpha(if (locked) 0.5f else 1f))
            Spacer(Modifier.width(12.dp))

            // What's playing.
            if (showText) {
                Column(Modifier.weight(1.25f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (st.playing && !locked) {
                            StripEq(cs.primary)
                            Spacer(Modifier.width(7.dp))
                        }
                        Text(
                            Bidi.ltrLine(cur?.title ?: "Music"), color = Palette.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    val sub = when {
                        lockUntil != null -> "\uD83D\uDD6F\uFE0F Locked until " + stripWhen(lockUntil)
                        st.message.isNotBlank() -> st.message
                        cur != null -> stripSub(cur)
                        else -> "Tap to pick music"
                    }
                    Text(
                        Bidi.ltrLine(sub), color = if (locked || st.message.isNotBlank()) Palette.Warn else Palette.TextDim,
                        fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    if (roomy && !locked && next != null) {
                        Text(
                            Bidi.ltrLine("Next: " + next.title + if (next.artist.isNotBlank()) " \u00B7 " + next.artist else ""),
                            color = Palette.TextDim.copy(alpha = 0.75f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                }
                Spacer(Modifier.width(14.dp))
            }

            // Where in the track.
            if (showProgress) {
                if (!locked && cur != null && st.durationMs > 0) {
                    StripProgress(st.durationMs, Modifier.weight(1f))
                } else {
                    Spacer(Modifier.weight(1f))
                }
                Spacer(Modifier.width(10.dp))
            }

            // Narrow: the controls sit right beside the art, spread over the rest of the tile.
            val controlsMod = if (showText) Modifier else Modifier.weight(1f)
            Row(
                controlsMod,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (showText) Arrangement.Start else Arrangement.SpaceEvenly
            ) {
                IconButton(onClick = { MusicPlayer.previous() }, enabled = !locked && cur != null) {
                    StripIcon(StripGlyph.PREV, LocalContentColor.current)
                }
                FilledIconButton(
                    onClick = { if (cur == null) open = true else MusicPlayer.toggle() },
                    enabled = !locked,
                    modifier = Modifier.size(playSize)
                ) {
                    StripIcon(if (st.playing) StripGlyph.PAUSE else StripGlyph.PLAY, LocalContentColor.current, Modifier.size(playSize * 0.52f))
                }
                IconButton(onClick = { MusicPlayer.next() }, enabled = !locked && cur != null) {
                    StripIcon(StripGlyph.NEXT, LocalContentColor.current)
                }
            }

            // Modes and output, on wide bars.
            if (showModes) {
                Spacer(Modifier.width(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.End) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        StripPill("\u21C4", st.shuffle, !locked) { MusicPlayer.setShuffle(!st.shuffle) }
                        StripPill(
                            if (st.repeat == MusicPlayer.Repeat.OFF) "\u21BB" else "\u21BB " + st.repeat.label,
                            st.repeat != MusicPlayer.Repeat.OFF, !locked
                        ) { MusicPlayer.cycleRepeat() }
                    }
                    val info = listOfNotNull(
                        st.sleepText.takeIf { it.isNotBlank() }?.let { "\uD83C\uDF19 $it" },
                        output?.let { "\uD83D\uDD0A $it" },
                    ).joinToString("  ")
                    if (info.isNotBlank()) {
                        Text(
                            Bidi.ltrLine(info), color = Palette.TextDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.width(150.dp)
                        )
                    }
                }
            }
        }
    }
}

/** The bar's progress line with elapsed and remaining time: the only part that follows the position. */
@Composable
private fun StripProgress(durationMs: Long, modifier: Modifier) {
    val pos by MusicPlayer.position.collectAsState()
    val frac = if (durationMs <= 0) 0f else (pos.toFloat() / durationMs).let { if (it.isNaN()) 0f else it.coerceIn(0f, 1f) }
    Column(modifier) {
        LinearProgressIndicator(
            progress = { frac },
            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50))
        )
        Row(Modifier.fillMaxWidth().padding(top = 5.dp)) {
            Text(stripTime(pos), color = Palette.TextDim, fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            Text("-" + stripTime(durationMs - pos), color = Palette.TextDim, fontSize = 12.sp)
        }
    }
}

/** A small on / off pill (shuffle, repeat). */
@Composable
private fun StripPill(label: String, on: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Text(
        label,
        color = if (on) cs.onPrimaryContainer else Palette.TextDim,
        fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (on) cs.primaryContainer else Palette.CardHi)
            .clickable(enabled = enabled) { onClick() }
            .alpha(if (enabled) 1f else 0.5f)
            .padding(horizontal = 10.dp, vertical = 3.dp)
    )
}

@Composable
private fun StripArt(track: MusicPlayer.Track?, size: Dp, modifier: Modifier) {
    val context = LocalContext.current
    val px = with(LocalDensity.current) { size.roundToPx() }.coerceIn(64, 400)
    val artV by MusicPlayer.artVersion.collectAsState()
    val bmp by produceState<Bitmap?>(null, track?.id, px, artV) {
        value = if (track == null) null else MusicPlayer.art(context, track, px)
    }
    val cs = MaterialTheme.colorScheme
    Box(
        modifier.size(size).clip(RoundedCornerShape(14.dp)).background(cs.primaryContainer),
        contentAlignment = Alignment.Center
    ) {
        val b = bmp
        if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text("\u266A", color = cs.onPrimaryContainer, fontSize = 24.sp)
    }
}

/** The album art's average colour, softened, fading when the track changes. */
@Composable
private fun stripTint(track: MusicPlayer.Track?): Color {
    val context = LocalContext.current
    val artV by MusicPlayer.artVersion.collectAsState()
    val target by produceState(Color.Transparent, track?.id, artV) {
        value = try {
            val b = if (track == null) null else MusicPlayer.art(context, track, 128)
            if (b == null) Color.Transparent else {
                val soft = if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b
                Color(Bitmap.createScaledBitmap(soft, 1, 1, true).getPixel(0, 0)).copy(alpha = 0.38f)
            }
        } catch (_: Throwable) {
            Color.Transparent
        }
    }
    val c by animateColorAsState(target, tween(600), label = "stripTint")
    return c
}

/** Three bouncing bars next to the title while music plays. */
@Composable
private fun StripEq(color: Color) {
    val tr = rememberInfiniteTransition(label = "stripEq")
    val a by tr.animateFloat(0.3f, 1f, infiniteRepeatable(tween(420, easing = LinearEasing), RepeatMode.Reverse), label = "a")
    val b by tr.animateFloat(1f, 0.35f, infiniteRepeatable(tween(520, easing = LinearEasing), RepeatMode.Reverse), label = "b")
    val c by tr.animateFloat(0.5f, 0.9f, infiniteRepeatable(tween(360, easing = LinearEasing), RepeatMode.Reverse), label = "c")
    Canvas(Modifier.size(14.dp)) {
        val bw = size.width / 5f
        listOf(a, b, c).forEachIndexed { i, f ->
            val h = size.height * f
            drawRoundRect(color, Offset(bw * (i * 2), size.height - h), Size(bw, h), CornerRadius(bw / 2))
        }
    }
}

private enum class StripGlyph { PLAY, PAUSE, NEXT, PREV }

@Composable
private fun StripIcon(g: StripGlyph, color: Color, modifier: Modifier = Modifier.size(24.dp)) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        fun tri(x0: Float, x1: Float, right: Boolean) = Path().apply {
            if (right) {
                moveTo(x0, h * 0.2f); lineTo(x1, h * 0.5f); lineTo(x0, h * 0.8f)
            } else {
                moveTo(x1, h * 0.2f); lineTo(x0, h * 0.5f); lineTo(x1, h * 0.8f)
            }
            close()
        }
        when (g) {
            StripGlyph.PLAY -> drawPath(tri(w * 0.3f, w * 0.8f, true), color)
            StripGlyph.PAUSE -> {
                drawRoundRect(color, Offset(w * 0.26f, h * 0.2f), Size(w * 0.16f, h * 0.6f), CornerRadius(w * 0.04f))
                drawRoundRect(color, Offset(w * 0.58f, h * 0.2f), Size(w * 0.16f, h * 0.6f), CornerRadius(w * 0.04f))
            }
            StripGlyph.NEXT -> {
                drawPath(tri(w * 0.2f, w * 0.66f, true), color)
                drawRoundRect(color, Offset(w * 0.68f, h * 0.2f), Size(w * 0.11f, h * 0.6f), CornerRadius(w * 0.03f))
            }
            StripGlyph.PREV -> {
                drawPath(tri(w * 0.34f, w * 0.8f, false), color)
                drawRoundRect(color, Offset(w * 0.21f, h * 0.2f), Size(w * 0.11f, h * 0.6f), CornerRadius(w * 0.03f))
            }
        }
    }
}

private fun stripTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
    else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}

private fun stripSub(t: MusicPlayer.Track): String =
    (if (t.isNetwork) "\uD83C\uDF10 " else "") + listOf(t.artist, t.album).filter { it.isNotBlank() }.distinct().joinToString(" \u00B7 ")

private fun stripWhen(t: LocalDateTime): String {
    val time = t.format(DateTimeFormatter.ofPattern(if (app.camdeck.data.Prefs.current.use24h) "HH:mm" else "h:mm a", Locale.US))
    val today = LocalDate.now()
    return when (t.toLocalDate()) {
        today -> time
        today.plusDays(1) -> "tomorrow $time"
        else -> t.format(DateTimeFormatter.ofPattern("EEE ", Locale.US)) + time
    }
}
