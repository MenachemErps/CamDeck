package app.camdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.camdeck.music.BluetoothAudio
import app.camdeck.music.MusicPlayer
import kotlinx.coroutines.delay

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
 *
 * Material 3 pass (Dec 16): the same icons, cover, colours, playing bars and shuffle / repeat toggles as the tile and the big player
 * (MusicUi.kt), with spoken labels and 48 dp touch areas; the text uses the theme's type roles; a filled card with no outline.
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
    val tint = rememberMusicArtColors(st.current, tintAlpha = 0.38f).tint
    var open by remember { mutableStateOf(false) }
    if (open) MusicDialog { open = false }

    val cs = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val cur = st.current
    val lockUntil = st.lockUntil
    val locked = lockUntil != null
    val shape = MaterialTheme.shapes.extraLarge
    BoxWithConstraints(
        modifier
            .clip(shape)
            .background(cs.surfaceContainer)
            .background(Brush.horizontalGradient(listOf(tint, tint.copy(alpha = tint.alpha * 0.25f), Color.Transparent)))
            .clickable(onClickLabel = "Open the music player") { open = true }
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
            MpArt(cur, artSize, Modifier.alpha(if (locked) 0.5f else 1f))
            Spacer(Modifier.width(12.dp))

            // What's playing.
            if (showText) {
                Column(Modifier.weight(1.25f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (st.playing && !locked) {
                            EqBars(cs.primary, Modifier.size(14.dp))
                            Spacer(Modifier.width(7.dp))
                        }
                        Text(
                            Bidi.ltrLine(cur?.title ?: "Music"), color = cs.onSurface, style = type.titleMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    when {
                        lockUntil != null -> MusicSubLine("Locked until " + mpWhen(lockUntil), type.bodyMedium, locked = true)
                        st.message.isNotBlank() -> MusicSubLine(st.message, type.bodyMedium, warn = true)
                        cur != null -> MusicSubLine(musicSubText(cur), type.bodyMedium, network = cur.isNetwork)
                        else -> MusicSubLine("Tap to pick music", type.bodyMedium)
                    }
                    if (roomy && !locked && next != null) {
                        Text(
                            Bidi.ltrLine("Next: " + next.title + if (next.artist.isNotBlank()) " \u00B7 " + next.artist else ""),
                            color = cs.onSurfaceVariant.copy(alpha = 0.75f), style = type.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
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
                    Icon(MusicIcons.SkipPrevious, contentDescription = "Previous")
                }
                FilledIconButton(
                    onClick = { if (cur == null) open = true else MusicPlayer.toggle() },
                    enabled = !locked,
                    modifier = Modifier.size(playSize)
                ) {
                    Icon(
                        if (st.playing) MusicIcons.Pause else MusicIcons.Play,
                        contentDescription = if (st.playing) "Pause" else "Play", modifier = Modifier.size(playSize * 0.52f)
                    )
                }
                IconButton(onClick = { MusicPlayer.next() }, enabled = !locked && cur != null) {
                    Icon(MusicIcons.SkipNext, contentDescription = "Next")
                }
            }

            // Modes and output, on wide bars: shuffle and repeat toggles, then the sleep timer and the speaker beside them.
            if (showModes) {
                Spacer(Modifier.width(6.dp))
                MusicShuffleToggle(st, !locked)
                MusicRepeatToggle(st, !locked)
                val sleep = st.sleepText.takeIf { it.isNotBlank() }
                if (sleep != null || output != null) {
                    Spacer(Modifier.width(6.dp))
                    Column(Modifier.width(130.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (sleep != null) StripInfo(MusicIcons.Bedtime, "Sleep timer", sleep)
                        if (output != null) StripInfo(MusicIcons.Bluetooth, "Plays on", output)
                    }
                }
            }
        }
    }
}

/** One small line beside the toggles: an icon and a value (sleep timer, speaker). */
@Composable
private fun StripInfo(icon: ImageVector, label: String, value: String) {
    val cs = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = label, tint = cs.onSurfaceVariant, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(
            Bidi.ltrLine(value), color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelSmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}

/** The bar's progress line with elapsed and remaining time: the only part that follows the position. */
@Composable
private fun StripProgress(durationMs: Long, modifier: Modifier) {
    val pos by MusicPlayer.position.collectAsState()
    val cs = MaterialTheme.colorScheme
    val timeStyle = MaterialTheme.typography.labelMedium
    val frac = if (durationMs <= 0) 0f else (pos.toFloat() / durationMs).let { if (it.isNaN()) 0f else it.coerceIn(0f, 1f) }
    Column(modifier) {
        LinearProgressIndicator(
            progress = { frac },
            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50))
        )
        Row(Modifier.fillMaxWidth().padding(top = 5.dp)) {
            Text(mpTime(pos), color = cs.onSurfaceVariant, style = timeStyle)
            Spacer(Modifier.weight(1f))
            Text("-" + mpTime(durationMs - pos), color = cs.onSurfaceVariant, style = timeStyle)
        }
    }
}
