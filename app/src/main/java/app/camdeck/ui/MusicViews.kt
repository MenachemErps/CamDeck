@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.camdeck.AppState
import app.camdeck.data.ExtraPrefs
import app.camdeck.data.Placement
import app.camdeck.data.Prefs
import app.camdeck.music.ArtDiskCache
import app.camdeck.music.BluetoothAudio
import app.camdeck.music.MusicPlayer
import app.camdeck.music.ShabbosGuard
import app.camdeck.zemer.ZemerLock
import app.camdeck.zemer.ZemerNames
import app.camdeck.zemer.ZemerPrefs
import app.camdeck.zemer.ZemerRemote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import androidx.compose.ui.geometry.Size as GSize

// ------------------------------------------------------------------ small helpers

/** Media symbols drawn directly, so no extra icon library is needed. */
private enum class MpGlyph { PLAY, PAUSE, NEXT, PREV, BT, NOTE }

@Composable
private fun MpIcon(g: MpGlyph, color: Color, modifier: Modifier = Modifier.size(24.dp)) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        fun tri(x0: Float, x1: Float, pointsRight: Boolean) = Path().apply {
            if (pointsRight) {
                moveTo(x0, h * 0.2f); lineTo(x1, h * 0.5f); lineTo(x0, h * 0.8f)
            } else {
                moveTo(x1, h * 0.2f); lineTo(x0, h * 0.5f); lineTo(x1, h * 0.8f)
            }
            close()
        }
        when (g) {
            MpGlyph.PLAY -> drawPath(tri(w * 0.3f, w * 0.8f, true), color)
            MpGlyph.PAUSE -> {
                drawRoundRect(color, Offset(w * 0.26f, h * 0.2f), GSize(w * 0.16f, h * 0.6f), CornerRadius(w * 0.04f))
                drawRoundRect(color, Offset(w * 0.58f, h * 0.2f), GSize(w * 0.16f, h * 0.6f), CornerRadius(w * 0.04f))
            }
            MpGlyph.NEXT -> {
                drawPath(tri(w * 0.2f, w * 0.66f, true), color)
                drawRoundRect(color, Offset(w * 0.68f, h * 0.2f), GSize(w * 0.11f, h * 0.6f), CornerRadius(w * 0.03f))
            }
            MpGlyph.PREV -> {
                drawPath(tri(w * 0.34f, w * 0.8f, false), color)
                drawRoundRect(color, Offset(w * 0.21f, h * 0.2f), GSize(w * 0.11f, h * 0.6f), CornerRadius(w * 0.03f))
            }
            MpGlyph.BT -> drawPath(
                Path().apply {
                    moveTo(w * 0.3f, h * 0.32f); lineTo(w * 0.7f, h * 0.68f); lineTo(w * 0.5f, h * 0.86f)
                    lineTo(w * 0.5f, h * 0.14f); lineTo(w * 0.7f, h * 0.32f); lineTo(w * 0.3f, h * 0.68f)
                },
                color, style = Stroke(width = w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            MpGlyph.NOTE -> {
                drawCircle(color, radius = w * 0.14f, center = Offset(w * 0.36f, h * 0.72f))
                drawRect(color, Offset(w * 0.44f, h * 0.18f), GSize(w * 0.08f, h * 0.54f))
                drawPath(Path().apply {
                    moveTo(w * 0.44f, h * 0.18f); lineTo(w * 0.78f, h * 0.28f); lineTo(w * 0.78f, h * 0.4f); lineTo(w * 0.52f, h * 0.32f); close()
                }, color)
            }
        }
    }
}

@Composable
internal fun MpArt(track: MusicPlayer.Track?, size: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val px = with(LocalDensity.current) { size.roundToPx() }.coerceIn(64, 640)
    val artV by MusicPlayer.artVersion.collectAsState()
    val bmp by produceState<Bitmap?>(null, track?.id, px, artV) {
        value = if (track == null) null else coverBitmap(context, track, px)
    }
    val cs = MaterialTheme.colorScheme
    Box(
        modifier.size(size).clip(RoundedCornerShape(if (size > 100.dp) 24.dp else 12.dp)).background(cs.primaryContainer),
        contentAlignment = Alignment.Center
    ) {
        val b = bmp
        if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else MpIcon(MpGlyph.NOTE, cs.onPrimaryContainer, Modifier.size(size * 0.5f))
    }
}

/**
 * The cover of [track] at about [px] pixels. For Zemer and network music (which need a connection) the cover is read from the tablet's
 * own copy first ([ArtDiskCache]); when there is none yet it is fetched once at the largest saved size, saved, and scaled down for this
 * request. So covers survive a restart and still show with no internet. Music on the tablet itself is read as before.
 */
private suspend fun coverBitmap(context: Context, track: MusicPlayer.Track, px: Int): Bitmap? {
    val cacheable = (track.isZemer || track.isNetwork) && track.albumId != 0L
    if (!cacheable) return MusicPlayer.art(context, track, px)
    withContext(Dispatchers.IO) { ArtDiskCache.load(context, track.albumId, px) }?.let { return it }
    val fresh = MusicPlayer.art(context, track, ArtDiskCache.MAX_PX) ?: return null
    withContext(Dispatchers.IO) { ArtDiskCache.save(context, track.albumId, fresh) }
    return withContext(Dispatchers.IO) { ArtDiskCache.fitTo(fresh, px) }
}

@Composable
private fun mpTick(periodMs: Long): Long {
    val t by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(periodMs)
            value = System.currentTimeMillis()
        }
    }
    return t
}

/** Starts the player's lock watcher the first time a music screen is drawn, before anything is shown. */
@Composable
private fun rememberMusicReady() {
    val context = LocalContext.current
    remember { MusicPlayer.init(context); true }
}

private fun mpTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
    else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}

private fun mpFrac(pos: Long, dur: Long): Float =
    if (dur <= 0) 0f else (pos.toFloat() / dur).let { if (it.isNaN()) 0f else it.coerceIn(0f, 1f) }

private fun mpWhen(t: LocalDateTime): String {
    val time = t.format(DateTimeFormatter.ofPattern(if (Prefs.current.use24h) "HH:mm" else "h:mm a", Locale.US))
    val today = LocalDate.now()
    return when (t.toLocalDate()) {
        today -> time
        today.plusDays(1) -> "tomorrow $time"
        else -> t.format(DateTimeFormatter.ofPattern("EEE ", Locale.US)) + time
    }
}

private fun openBluetoothSettings(context: Context) {
    AppState.suppressAutoReturn(3 * 60_000L)
    try {
        context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
    }
}

@Composable
private fun LockBanner(until: LocalDateTime, modifier: Modifier = Modifier) {
    Text(
        "\uD83D\uDD6F\uFE0F Music is locked for Shabbos / Yom Tov until " + mpWhen(until),
        color = Palette.Warn, fontSize = 14.sp, fontWeight = FontWeight.Medium,
        modifier = modifier.clip(RoundedCornerShape(12.dp))
            .background(Palette.Warn.copy(alpha = 0.12f)).padding(horizontal = 12.dp, vertical = 8.dp)
    )
}

/** "Artist \u00B7 Album", with a globe in front for tracks on a network share. */
private fun trackSub(t: MusicPlayer.Track): String =
    (if (t.isNetwork) "\uD83C\uDF10 " else "") + listOf(t.artist, t.album).filter { it.isNotBlank() }.distinct().joinToString(" \u00B7 ")

// ------------------------------------------------------------------ the tile

/**
 * Music tile for the side panel or above/below the camera: art, title, progress and
 * previous / play / next. During the Shabbos / Yom Tov lock all three buttons are disabled
 * (playback is stopped by the player itself). Tap anywhere else for the big player.
 * While music plays only [MpTileProgress] redraws (once a second); the rest only when the track,
 * play/pause or the lock changes.
 */
@Composable
fun MusicCard(compact: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    rememberMusicReady()
    val st by MusicPlayer.state.collectAsState()
    val tick = mpTick(15_000)
    val lockUntil = st.lockUntil
    val locked = lockUntil != null
    val output = remember(tick, st.playing) { BluetoothAudio.outputName(context) }
    var open by remember { mutableStateOf(false) }
    if (open) MusicDialog { open = false }
    val cs = MaterialTheme.colorScheme
    PanelCard(modifier.clip(RoundedCornerShape(20.dp)).clickable { open = true }, padding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MpArt(st.current, if (compact) 44.dp else 56.dp, Modifier.alpha(if (locked) 0.5f else 1f))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    Bidi.ltrLine(st.current?.title ?: "Music"), color = cs.onSurface, fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                val cur = st.current
                val sub = when {
                    lockUntil != null -> "\uD83D\uDD6F\uFE0F Locked for Shabbos until " + mpWhen(lockUntil)
                    st.message.isNotBlank() -> st.message
                    cur != null -> trackSub(cur)
                    else -> "Tap to pick music"
                }
                Text(
                    Bidi.ltrLine(sub), color = if (locked || st.message.isNotBlank()) Palette.Warn else cs.onSurfaceVariant,
                    fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            if (output != null) {
                Box(
                    Modifier.padding(start = 6.dp).size(28.dp).clip(CircleShape).background(cs.primaryContainer),
                    contentAlignment = Alignment.Center
                ) { MpIcon(MpGlyph.BT, cs.onPrimaryContainer, Modifier.size(18.dp)) }
            }
        }
        if (st.durationMs > 0 && !locked) MpTileProgress(st.durationMs, st.sleepText, compact)
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { MusicPlayer.previous() }, enabled = !locked && st.current != null) {
                MpIcon(MpGlyph.PREV, LocalContentColor.current)
            }
            FilledIconButton(
                onClick = { if (st.current == null) open = true else MusicPlayer.toggle() },
                enabled = !locked,
                modifier = Modifier.size(52.dp)
            ) {
                MpIcon(if (st.playing) MpGlyph.PAUSE else MpGlyph.PLAY, LocalContentColor.current, Modifier.size(28.dp))
            }
            IconButton(onClick = { MusicPlayer.next() }, enabled = !locked && st.current != null) {
                MpIcon(MpGlyph.NEXT, LocalContentColor.current)
            }
        }
    }
}

/** The tile's progress bar and times: the only part of the tile that follows the playing position. */
@Composable
private fun MpTileProgress(durationMs: Long, sleepText: String, compact: Boolean) {
    val pos by MusicPlayer.position.collectAsState()
    val cs = MaterialTheme.colorScheme
    val frac = mpFrac(pos, durationMs)
    LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
    if (!compact) {
        Row(Modifier.fillMaxWidth().padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(mpTime(pos), color = cs.onSurfaceVariant, fontSize = 11.sp)
            Spacer(Modifier.weight(1f))
            if (sleepText.isNotBlank()) Text("\uD83C\uDF19 " + sleepText, color = cs.primary, fontSize = 11.sp, maxLines = 1)
            Spacer(Modifier.weight(1f))
            Text("-" + mpTime(durationMs - pos), color = cs.onSurfaceVariant, fontSize = 11.sp)
        }
    }
}

// ------------------------------------------------------------------ the big player

/**
 * Full-screen player. Landscape: now playing on the left, Library / Up next / Zemer / Rip CDs / Bluetooth on the right. Portrait: a compact
 * now-playing strip above the tabs. The settings of the music player, Zemer and the ripper are in Settings (behind the Settings PIN), not here.
 * Closing it (or a few minutes without a touch) locks the PIN-protected Zemer tab again.
 */
@Composable
fun MusicDialog(onDismiss: () -> Unit) {
    rememberMusicReady()
    ReturnWhenIdle(Prefs.current.homeReturnSec, minSeconds = 300) { onDismiss() }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val nowSt by MusicPlayer.state.collectAsState()
    val tint = rememberArtTint(nowSt.current)
    val zemerUnlocked by ZemerLock.unlocked.collectAsState()
    LaunchedEffect(zemerUnlocked) {
        while (zemerUnlocked) {
            delay(2_000)
            if (AppState.idleMs() > ZemerPrefs.current().relockMinutes * 60_000L) {
                ZemerLock.lock()
                ZemerRemote.enforce()
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            ZemerLock.lock()
            ZemerRemote.enforce()
        }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(
            Modifier
                .trackTouches()
                .fillMaxWidth(0.96f)
                .fillMaxHeight(0.94f)
                .clip(RoundedCornerShape(28.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
        ) {
            val w = maxWidth
            val h = maxHeight
            if (w >= 720.dp) {
                val pane = w * 0.36f
                val art = minOf(pane - 72.dp, h * 0.34f)
                Row(Modifier.fillMaxSize().padding(20.dp)) {
                    MpNowPlaying(
                        true, art,
                        Modifier.width(pane).fillMaxHeight().clip(RoundedCornerShape(24.dp))
                            .background(Brush.verticalGradient(listOf(tint, Color.Transparent)))
                            .padding(horizontal = 12.dp, vertical = 8.dp).verticalScroll(rememberScrollState())
                    )
                    Spacer(Modifier.width(20.dp))
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        MpHeader(tab, { tab = it }, onDismiss)
                        Spacer(Modifier.height(8.dp))
                        MpTabBody(tab, Modifier.weight(1f).fillMaxWidth())
                    }
                }
            } else {
                Column(Modifier.fillMaxSize().padding(16.dp)) {
                    MpHeader(tab, { tab = it }, onDismiss)
                    MpNowPlaying(false, 64.dp, Modifier.fillMaxWidth().padding(vertical = 8.dp))
                    MpTabBody(tab, Modifier.weight(1f).fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun MpHeader(tab: Int, onTab: (Int) -> Unit, onClose: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TabRow(selectedTabIndex = tab.coerceIn(0, 4), modifier = Modifier.weight(1f), containerColor = Color.Transparent) {
            listOf("Library", "Up next", "Zemer", "Rip CDs", "Bluetooth").forEachIndexed { i, label ->
                Tab(selected = tab == i, onClick = { onTab(i) }, text = { Text(label) })
            }
        }
        IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Close") }
    }
}

@Composable
private fun MpTabBody(tab: Int, modifier: Modifier) {
    when (tab) {
        0 -> MpLibrary(modifier)
        1 -> MpQueue(modifier)
        2 -> ZemerBrowser(modifier)
        3 -> RipPanel(modifier)
        else -> MpBluetooth(modifier)
    }
}

@Composable
private fun MpNowPlaying(big: Boolean, artSize: Dp, modifier: Modifier) {
    val context = LocalContext.current
    val st by MusicPlayer.state.collectAsState()
    val tick = mpTick(10_000)
    val lockUntil = st.lockUntil
    val locked = lockUntil != null
    val output = remember(tick, st.playing) { BluetoothAudio.outputName(context) }
    val cs = MaterialTheme.colorScheme
    val cur = st.current
    val title = cur?.title ?: "Nothing playing"
    val sub = cur?.let { trackSub(it) } ?: "Pick something from the library"
    Column(modifier, horizontalAlignment = if (big) Alignment.CenterHorizontally else Alignment.Start) {
        if (big) {
            MpArt(cur, artSize, Modifier.alpha(if (locked) 0.5f else 1f))
            Spacer(Modifier.height(16.dp))
            Text(
                Bidi.ltrLine(title), color = cs.onSurface, fontSize = 22.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center
            )
            Text(Bidi.ltrLine(sub), color = cs.onSurfaceVariant, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MpArt(cur, artSize, Modifier.alpha(if (locked) 0.5f else 1f))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(Bidi.ltrLine(title), color = cs.onSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(Bidi.ltrLine(sub), color = cs.onSurfaceVariant, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (lockUntil != null) {
            LockBanner(lockUntil, Modifier.padding(top = 10.dp))
        } else if (st.message.isNotBlank()) {
            Text(st.message, color = Palette.Warn, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
        }
        MpSeekBar(st.durationMs, locked)
        Row(
            Modifier.fillMaxWidth().padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { MusicPlayer.previous() }, enabled = !locked && cur != null, modifier = Modifier.size(56.dp)) {
                MpIcon(MpGlyph.PREV, LocalContentColor.current, Modifier.size(32.dp))
            }
            FilledIconButton(
                onClick = {
                    if (cur == null) {
                        val lib = MusicPlayer.library.value
                        if (lib.isNotEmpty()) MusicPlayer.playQueue(lib, 0, whole = true)
                    } else MusicPlayer.toggle()
                },
                enabled = !locked,
                modifier = Modifier.size(if (big) 76.dp else 64.dp)
            ) {
                MpIcon(if (st.playing) MpGlyph.PAUSE else MpGlyph.PLAY, LocalContentColor.current, Modifier.size(if (big) 40.dp else 34.dp))
            }
            IconButton(onClick = { MusicPlayer.next() }, enabled = !locked && cur != null, modifier = Modifier.size(56.dp)) {
                MpIcon(MpGlyph.NEXT, LocalContentColor.current, Modifier.size(32.dp))
            }
        }
        // Shuffle and repeat work for every source: for a Zemer song they are set on Zemer's own queue.
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selected = st.shuffle, onClick = { MusicPlayer.setShuffle(!st.shuffle) }, label = { Text("Shuffle") }, enabled = !locked)
            FilterChip(selected = st.repeat != MusicPlayer.Repeat.OFF, onClick = { MusicPlayer.cycleRepeat() }, label = { Text(st.repeat.label) }, enabled = !locked)
            FilterChip(
                selected = st.sleepText.isNotBlank(), onClick = { MusicPlayer.cycleSleep() },
                label = { Text(if (st.sleepText.isBlank()) "\uD83C\uDF19 Sleep timer" else "\uD83C\uDF19 " + st.sleepText) },
                enabled = cur != null
            )
        }
        MpVolume()
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
            MpIcon(MpGlyph.BT, if (output != null) cs.primary else cs.onSurfaceVariant, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                Bidi.ltrLine(output?.let { "Plays on $it" } ?: "Plays on the tablet's speaker"),
                color = cs.onSurfaceVariant, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** The seek bar and times of the big player: the only part of it that follows the playing position. */
@Composable
private fun MpSeekBar(durationMs: Long, locked: Boolean) {
    val pos by MusicPlayer.position.collectAsState()
    val cs = MaterialTheme.colorScheme
    var dragging by remember { mutableStateOf<Float?>(null) }
    val frac = mpFrac(pos, durationMs)
    Slider(
        value = (dragging ?: frac).coerceIn(0f, 1f),
        onValueChange = { dragging = it },
        onValueChangeFinished = {
            dragging?.let { MusicPlayer.seekTo((it * durationMs).toLong()) }
            dragging = null
        },
        enabled = !locked && durationMs > 0,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
    )
    Row(Modifier.fillMaxWidth()) {
        Text(mpTime(((dragging ?: frac) * durationMs).toLong()), color = cs.onSurfaceVariant, fontSize = 12.sp)
        Spacer(Modifier.weight(1f))
        Text(mpTime(durationMs), color = cs.onSurfaceVariant, fontSize = 12.sp)
    }
}

@Composable
private fun MpVolume() {
    val context = LocalContext.current
    val am = remember { context.getSystemService(AudioManager::class.java) } ?: return
    val max = remember { am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    var vol by remember { mutableIntStateOf(am.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, max)) }
    // Follow the tablet's volume buttons too.
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_500)
            vol = am.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, max)
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text("Volume", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.width(64.dp))
        Slider(
            value = vol.toFloat(),
            onValueChange = { v ->
                vol = v.roundToInt().coerceIn(0, max)
                try { am.setStreamVolume(AudioManager.STREAM_MUSIC, vol, 0) } catch (_: Exception) {}
            },
            valueRange = 0f..max.toFloat(),
            steps = (max - 1).coerceAtLeast(0),
            modifier = Modifier.weight(1f)
        )
    }
}

// ------------------------------------------------------------------ library

private enum class LibMode(val label: String) { HOME("Home"), FOLDERS("Folders"), ARTISTS("Artists"), SONGS("Songs"), ALBUMS("Albums") }

/** The name an artist is listed under in the Artists view (and the key of the artist that is opened). */
private fun artistKey(t: MusicPlayer.Track): String = t.artist.trim().ifBlank { "Unknown artist" }

/** Songs inside one album: the album's own order, then title in natural order (2 before 10). */
private val inAlbumOrder: Comparator<MusicPlayer.Track> =
    compareBy<MusicPlayer.Track> { trackOrder(it) }.thenComparator { a, b -> NaturalOrder.compare(a.title, b.title) }

/**
 * An artist's songs the way music players play an artist: album by album (albums in natural order), each album in its own track order.
 * Before, an artist's songs were in title order, so Play artist jumped between albums.
 */
private val artistOrder: Comparator<MusicPlayer.Track> =
    Comparator<MusicPlayer.Track> { a, b -> NaturalOrder.compare(a.album, b.album) }
        .thenBy { it.albumId }
        .then(inAlbumOrder)

/** An artist's songs split into real albums and singles (see [MusicDrill]). */
private fun drillSplit(tracks: List<MusicPlayer.Track>): MusicDrill.Split<MusicPlayer.Track> =
    MusicDrill.split(
        tracks, albumId = { it.albumId }, albumName = { it.album }, title = { it.title }, otherName = ZemerNames.OTHER,
        inAlbum = inAlbumOrder,
    )

/**
 * Music saved on the tablet, on the network shares set up in Settings \u2192 Music, and the songs of the artists approved in Zemer.
 * Opens on Home: every album from every source as one scrolling grid of cover tiles, with the albums opened or played most recently as a
 * row on top (tap one to open the album and pick a song). Folders is the folder browser: "This tablet", "Zemer" and each network share at
 * the top, then their folders, the way they're organised on disk. Artists, Songs and Albums are flat lists, except that tapping an artist
 * opens its albums and singles, and tapping an album opens its songs; a tapped song plays on through the list it was tapped in. The Play
 * button on a row or tile, and Play all / Shuffle (which become Play artist / Play album inside one), play the whole list from its
 * beginning. Typing in Search always shows matching songs from everywhere. The menu on a song row (tablet and network songs) has
 * Play next and Add to queue.
 */
@Composable
private fun MpLibrary(modifier: Modifier) {
    val context = LocalContext.current
    var permTick by remember { mutableIntStateOf(0) }
    var reload by remember { mutableIntStateOf(0) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permTick++; reload++ }
    val granted = remember(permTick) { MusicPlayer.hasAudioPermission(context) }
    val lib by MusicPlayer.library.collectAsState()
    val libStatus by MusicPlayer.libraryStatus.collectAsState()
    val loading by MusicPlayer.loading.collectAsState()
    val st by MusicPlayer.state.collectAsState()
    val locked = st.lockUntil != null
    val currentId = st.current?.id
    val playingNow = st.playing
    LaunchedEffect(reload) {
        if (!MusicPlayer.libraryLoaded || reload > 0) MusicPlayer.loadLibrary(context, force = reload > 0)
    }
    var query by rememberSaveable { mutableStateOf("") }
    var modeName by rememberSaveable { mutableStateOf(LibMode.HOME.name) }
    val mode = LibMode.entries.firstOrNull { it.name == modeName } ?: LibMode.HOME
    var path by rememberSaveable { mutableStateOf("") }
    // Drill-down: tap an artist to see its albums and singles, tap an album to see its songs, tap a song to play it.
    var openArtist by rememberSaveable { mutableStateOf<String?>(null) }
    var openAlbum by rememberSaveable { mutableStateOf<Long?>(null) }
    // The albums opened or played most recently (newest first), kept on the tablet. Written off the main thread.
    var recentIds by remember { mutableStateOf(RecentAlbums.fromCsv(Prefs.getCache("music_recent").orEmpty())) }
    val saveScope = rememberCoroutineScope()
    val noteAlbum: (Long) -> Unit = { id ->
        val updated = RecentAlbums.touch(recentIds, id)
        recentIds = updated
        saveScope.launch(Dispatchers.IO) {
            try { Prefs.putCache("music_recent", RecentAlbums.toCsv(updated)) } catch (_: Exception) {}
        }
    }
    val cs = MaterialTheme.colorScheme

    val searching = query.isNotBlank()
    // Lower-cased once per library, not once per track on every key press.
    val searchText = remember(lib) { lib.map { "${it.title}\n${it.artist}\n${it.album}\n${it.folder}".lowercase() } }
    val filtered = remember(lib, searchText, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) lib else lib.filterIndexed { i, _ -> q in searchText[i] }
    }
    // A folder that no longer exists (after Refresh or removing a share): back to the top.
    val view = remember(lib, path) { folderView(lib, path) }
    LaunchedEffect(view, path) { if (path.isNotEmpty() && view.folders.isEmpty() && view.tracks.isEmpty() && lib.isNotEmpty()) path = "" }
    // Albums in natural name order ("Vol. 2" before "Vol. 10"), each album in its own track order.
    val albums = remember(filtered) {
        filtered.groupBy { it.albumId }.values
            .map { g -> albumSorted(g) }
            .sortedWith { a, b -> NaturalOrder.compare(a.first().album, b.first().album) }
    }
    // The recent albums that still exist, newest first.
    val recentAlbums = remember(albums, recentIds) {
        val byId = albums.associateBy { it.first().albumId }
        recentIds.mapNotNull { byId[it] }
    }
    val artists = remember(filtered) {
        filtered.groupBy { artistKey(it) }.values
            .map { g -> g.sortedWith(artistOrder) }
            .sortedWith { a, b -> NaturalOrder.compare(artistKey(a.first()), artistKey(b.first())) }
    }
    // The open artist (its songs), its albums and singles, and the open album (its songs). Null when nothing is open.
    val openArtistName = openArtist
    val openAlbumId = openAlbum
    val artistTracks: List<MusicPlayer.Track>? = remember(artists, openArtistName, mode) {
        if (mode != LibMode.ARTISTS || openArtistName == null) null
        else artists.firstOrNull { artistKey(it.first()) == openArtistName }
    }
    val artistSplit = remember(artistTracks) { artistTracks?.let { drillSplit(it) } }
    val openAlbumTracks: List<MusicPlayer.Track>? = remember(albums, artistSplit, openAlbumId, mode) {
        when {
            openAlbumId == null -> null
            mode == LibMode.ARTISTS -> artistSplit?.albums?.firstOrNull { it.first().albumId == openAlbumId }
            mode == LibMode.ALBUMS || mode == LibMode.HOME -> albums.firstOrNull { it.first().albumId == openAlbumId }
            else -> null
        }
    }
    // A choice that no longer exists (after Refresh): back to the list.
    LaunchedEffect(artistTracks, openAlbumTracks, openArtistName, openAlbumId, lib.size) {
        if (lib.isNotEmpty()) {
            if (openAlbumId != null && openAlbumTracks == null) openAlbum = null
            if (openArtistName != null && artistTracks == null && mode == LibMode.ARTISTS) openArtist = null
        }
    }
    // What "Play all" / "Shuffle" play: the open album or artist, the open folder (and everything below it), or the list shown.
    val playable = remember(lib, filtered, mode, path, searching, openAlbumTracks, artistTracks) {
        when {
            searching -> filtered
            openAlbumTracks != null -> openAlbumTracks
            artistTracks != null -> artistTracks
            mode == LibMode.FOLDERS -> tracksUnder(lib, path)
            else -> filtered
        }
    }

    Column(modifier) {
        if (!granted) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(12.dp)).background(cs.secondaryContainer)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Allow CamDeck to see music saved on this tablet.", color = cs.onSecondaryContainer, fontSize = 14.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { launcher.launch(MusicPlayer.audioPermission()) }) { Text("Allow") }
            }
        }
        // The search box has the whole row; the five modes are one row of chips under it that scrolls sideways when they don't fit.
        OutlinedTextField(
            query, { query = it; AppState.touch() }, label = { Text("Search everything") }, singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            LibMode.entries.forEach { m ->
                FilterChip(
                    selected = mode == m && !searching,
                    onClick = { modeName = m.name; query = ""; openArtist = null; openAlbum = null },
                    label = { Text(m.label) }
                )
            }
        }
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val folderMode = mode == LibMode.FOLDERS && !searching
            val playLabel = when {
                !searching && openAlbumTracks != null -> "Play album"
                !searching && artistTracks != null -> "Play artist"
                folderMode && path.isNotEmpty() -> "Play folder"
                else -> "Play all"
            }
            Button(
                onClick = { MusicPlayer.setShuffle(false); MusicPlayer.playQueue(playable, 0, whole = true) },
                enabled = !locked && playable.isNotEmpty()
            ) { Text(playLabel) }
            OutlinedButton(
                onClick = { MusicPlayer.setShuffle(true); MusicPlayer.playQueue(playable, playable.indices.random(), whole = true) },
                enabled = !locked && playable.isNotEmpty()
            ) { Text("Shuffle") }
            TextButton(onClick = { reload++ }, enabled = !loading) { Text(if (loading) "Loading\u2026" else "Refresh") }
            Text("${playable.size} tracks", color = cs.onSurfaceVariant, fontSize = 12.sp)
        }
        if (locked) Hint("Locked for Shabbos / Yom Tov: you can look through the library, but nothing can be played until it ends.")
        if (libStatus.isNotBlank() && libStatus != "Loading\u2026") Text(libStatus, color = Palette.Warn, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp))
        if (lib.isEmpty() && !loading) {
            Text(
                "No music yet. Copy audio files into the tablet's Music folder (USB cable, Google Drive or My Files), " +
                    "or add a network share in Settings \u2192 Music, then tap Refresh.",
                color = cs.onSurfaceVariant, fontSize = 14.sp, modifier = Modifier.padding(8.dp)
            )
        }
        if (mode == LibMode.FOLDERS && !searching && lib.isNotEmpty()) {
            MusicBreadcrumb(path) { path = it; AppState.touch() }
        }
        if (mode == LibMode.HOME && !searching && openAlbumTracks == null && lib.isNotEmpty()) {
            // The first page: every album from every source as a grid of covers. Tap a tile to open it.
            MpAlbumHome(
                albums, recent = recentAlbums, canPlay = !locked, modifier = Modifier.weight(1f).fillMaxWidth(),
                onOpen = { id -> noteAlbum(id); openAlbum = id; AppState.touch() },
                onPlay = { g -> noteAlbum(g.first().albumId); MusicPlayer.setShuffle(false); MusicPlayer.playQueue(g, 0, whole = true) },
            )
        } else LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            when {
                searching || mode == LibMode.SONGS -> {
                    itemsIndexed(filtered, key = { i, t -> "s${t.id}_$i" }) { i, t ->
                        val cur = currentId == t.id
                        MpTrackRow(t, cur, enabled = !locked, playing = cur && playingNow) { MusicPlayer.playQueue(filtered, i) }
                    }
                }
                mode == LibMode.ARTISTS -> {
                    val split = artistSplit
                    val openAl = openAlbumTracks
                    if (artistTracks == null || split == null) {
                        // The artists. Tap one to open it; the Play button plays all its songs, album by album.
                        itemsIndexed(artists, key = { i, g -> "r${g.first().artist}_$i" }) { _, g ->
                            MpArtistRow(
                                g, canPlay = !locked,
                                onOpen = { openArtist = artistKey(g.first()); openAlbum = null; AppState.touch() },
                                onPlay = { MusicPlayer.setShuffle(false); MusicPlayer.playQueue(g, 0, whole = true) }
                            )
                        }
                    } else if (openAl == null) {
                        // One artist: its albums, then its singles and other songs, song by song.
                        item(key = "back") {
                            MpBackRow("Artists", artistKey(artistTracks.first())) { openArtist = null; openAlbum = null; AppState.touch() }
                        }
                        itemsIndexed(split.albums, key = { i, g -> "da${g.first().albumId}_$i" }) { _, g ->
                            MpAlbumRow(
                                g, canPlay = !locked,
                                onOpen = { noteAlbum(g.first().albumId); openAlbum = g.first().albumId; AppState.touch() },
                                onPlay = { noteAlbum(g.first().albumId); MusicPlayer.setShuffle(false); MusicPlayer.playQueue(g, 0, whole = true) }
                            )
                        }
                        if (split.singles.isNotEmpty()) {
                            item(key = "singles") { MpSectionLabel("Singles and other songs \u00B7 ${split.singles.size}") }
                            itemsIndexed(split.singles, key = { i, t -> "ds${t.id}_$i" }) { i, t ->
                                val cur = currentId == t.id
                                MpTrackRow(t, cur, enabled = !locked, playing = cur && playingNow) { MusicPlayer.playQueue(split.singles, i) }
                            }
                        }
                    } else {
                        // One album of the artist: its songs. Tap one to play it (and the rest of the album after it).
                        item(key = "back") {
                            MpBackRow(artistKey(artistTracks.first()), openAl.first().album.ifBlank { "Album" }) { openAlbum = null; AppState.touch() }
                        }
                        itemsIndexed(openAl, key = { i, t -> "dt${t.id}_$i" }) { i, t ->
                            val cur = currentId == t.id
                            MpTrackRow(t, cur, enabled = !locked, playing = cur && playingNow) { MusicPlayer.playQueue(openAl, i) }
                        }
                    }
                }
                mode == LibMode.ALBUMS -> {
                    val openAl = openAlbumTracks
                    if (openAl == null) {
                        itemsIndexed(albums, key = { i, g -> "a${g.first().albumId}_$i" }) { _, g ->
                            MpAlbumRow(
                                g, canPlay = !locked,
                                onOpen = { noteAlbum(g.first().albumId); openAlbum = g.first().albumId; AppState.touch() },
                                onPlay = { noteAlbum(g.first().albumId); MusicPlayer.setShuffle(false); MusicPlayer.playQueue(g, 0, whole = true) }
                            )
                        }
                    } else {
                        item(key = "back") {
                            MpBackRow("Albums", openAl.first().album.ifBlank { "Album" }) { openAlbum = null; AppState.touch() }
                        }
                        itemsIndexed(openAl, key = { i, t -> "dt${t.id}_$i" }) { i, t ->
                            val cur = currentId == t.id
                            MpTrackRow(t, cur, enabled = !locked, playing = cur && playingNow) { MusicPlayer.playQueue(openAl, i) }
                        }
                    }
                }
                mode == LibMode.HOME -> {
                    // An album opened from the Home grid (the grid itself is drawn above, outside this list): its songs.
                    val openAl = openAlbumTracks
                    if (openAl != null) {
                        item(key = "back") {
                            MpBackRow("Home", albumTileName(openAl.first().album)) { openAlbum = null; AppState.touch() }
                        }
                        itemsIndexed(openAl, key = { i, t -> "ht${t.id}_$i" }) { i, t ->
                            val cur = currentId == t.id
                            MpTrackRow(t, cur, enabled = !locked, playing = cur && playingNow) { MusicPlayer.playQueue(openAl, i) }
                        }
                    }
                }
                else -> {
                    if (path.isNotEmpty()) {
                        item(key = "up") {
                            MusicUpRow { path = pathSegments(path).dropLast(1).joinToString("/"); AppState.touch() }
                        }
                    }
                    items(view.folders, key = { "f" + it.path }) { f ->
                        MusicFolderRow(f) { path = f.path; AppState.touch() }
                    }
                    itemsIndexed(view.tracks, key = { i, t -> "t${t.id}_$i" }) { i, t ->
                        val cur = currentId == t.id
                        MpTrackRow(t, cur, enabled = !locked, playing = cur && playingNow) { MusicPlayer.playQueue(view.tracks, i) }
                    }
                }
            }
        }
    }
}

/**
 * One track in a list. Everything it shows comes in as parameters, so a row only redraws when
 * its own track becomes (or stops being) the one playing. Before, every row also listened to
 * the player and redrew twice a second while music played.
 * The menu button (tablet and network songs) has Play next and Add to queue, like other music players; in Up next it can also
 * remove the song ([onRemove]). [menu] = false hides Play next / Add to queue.
 */
@Composable
private fun MpTrackRow(
    t: MusicPlayer.Track, current: Boolean, enabled: Boolean, playing: Boolean,
    menu: Boolean = true, onRemove: (() -> Unit)? = null, onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (current) cs.secondaryContainer else Color.Transparent)
            .clickable(enabled = enabled) { onClick() }
            .alpha(if (enabled) 1f else 0.5f)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MpArt(t, 44.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                Bidi.ltrLine(t.title), color = if (current) cs.onSecondaryContainer else cs.onSurface, fontSize = 15.sp,
                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(
                Bidi.ltrLine(trackSub(t)),
                color = cs.onSurfaceVariant, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        if (current && playing) EqBars(cs.primary)
        else if (t.durationMs > 0) Text(mpTime(t.durationMs), color = cs.onSurfaceVariant, fontSize = 12.sp)
        val canAdd = menu && enabled && MusicPlayer.canEnqueue(t)
        val canRemove = onRemove != null && enabled
        if (canAdd || canRemove) {
            Box {
                var menuOpen by remember { mutableStateOf(false) }
                IconButton(onClick = { menuOpen = true; AppState.touch() }) {
                    Text("\u22EE", color = cs.onSurfaceVariant, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (canAdd) {
                        DropdownMenuItem(text = { Text("Play next") }, onClick = { menuOpen = false; MusicPlayer.enqueue(t, next = true) })
                        DropdownMenuItem(text = { Text("Add to queue") }, onClick = { menuOpen = false; MusicPlayer.enqueue(t, next = false) })
                    }
                    if (canRemove) {
                        DropdownMenuItem(text = { Text("Remove from Up next") }, onClick = { menuOpen = false; onRemove?.invoke() })
                    }
                }
            }
        }
    }
}

/** An album with its tracks. Tap the row to open it and choose a song; the Play button plays it from the start. Opening works during the lock too. */
@Composable
private fun MpAlbumRow(tracks: List<MusicPlayer.Track>, canPlay: Boolean, onOpen: () -> Unit, onPlay: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val first = tracks.first()
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onOpen() }.padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MpArt(first, 56.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(Bidi.ltrLine(first.album.ifBlank { "Unknown album" }), color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val artist = tracks.map { it.artist }.filter { it.isNotBlank() }.distinct().take(2).joinToString(", ")
            Text(
                Bidi.ltrLine((if (first.isNetwork) "\uD83C\uDF10 " else "") + "${tracks.size} ${if (tracks.size == 1) "track" else "tracks"}" + if (artist.isNotBlank()) " \u00B7 $artist" else ""),
                color = cs.onSurfaceVariant, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        TextButton(onClick = onPlay, enabled = canPlay) { Text("Play") }
        Text("\u203A", color = cs.onSurfaceVariant, fontSize = 22.sp, modifier = Modifier.padding(start = 2.dp, end = 6.dp))
    }
}

/** An artist with all of their tracks (from the tablet, the shares and Zemer together). Tap to open their albums and singles; Play plays everything. */
@Composable
private fun MpArtistRow(tracks: List<MusicPlayer.Track>, canPlay: Boolean, onOpen: () -> Unit, onPlay: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val first = tracks.first()
    val albumCount = tracks.map { it.albumId }.distinct().size
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onOpen() }.padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MpArt(first, 56.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(Bidi.ltrLine(artistKey(first)), color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "$albumCount ${if (albumCount == 1) "album" else "albums"} \u00B7 ${tracks.size} ${if (tracks.size == 1) "track" else "tracks"}",
                color = cs.onSurfaceVariant, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        TextButton(onClick = onPlay, enabled = canPlay) { Text("Play") }
        Text("\u203A", color = cs.onSurfaceVariant, fontSize = 22.sp, modifier = Modifier.padding(start = 2.dp, end = 6.dp))
    }
}

/** The row at the top of an opened artist or album: tap it to go back one level. */
@Composable
private fun MpBackRow(backLabel: String, title: String, onBack: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onBack() }.padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("\u2039 " + backLabel, color = cs.primary, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(12.dp))
        Text(
            Bidi.ltrLine(title), color = cs.onSurface, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun MpSectionLabel(text: String) {
    Text(
        text, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp)
    )
}

// ------------------------------------------------------------------ Bluetooth

@Composable
private fun MpBluetooth(modifier: Modifier) {
    val context = LocalContext.current
    var permTick by remember { mutableIntStateOf(0) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permTick++ }
    val enableLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { BluetoothAudio.refresh(context) }
    val granted = remember(permTick) { BluetoothAudio.hasPermissions(context) }
    val hasAdapter = remember { BluetoothAudio.adapter(context) != null }
    DisposableEffect(granted) {
        if (granted) BluetoothAudio.start(context)
        onDispose { BluetoothAudio.stop(context) }
    }
    val on by BluetoothAudio.on.collectAsState()
    val devices by BluetoothAudio.devices.collectAsState()
    val found by BluetoothAudio.found.collectAsState()
    val scanning by BluetoothAudio.scanning.collectAsState()
    val status by BluetoothAudio.status.collectAsState()
    val busy by BluetoothAudio.busy.collectAsState()
    val tick = mpTick(5_000)
    val output = remember(tick, devices) { BluetoothAudio.outputName(context) }
    val cs = MaterialTheme.colorScheme
    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            !hasAdapter -> Text("This tablet has no Bluetooth.", color = cs.onSurface, fontSize = 16.sp)
            !granted -> {
                Text("Allow CamDeck to use Bluetooth to list, pair and switch speakers here.", color = cs.onSurface, fontSize = 16.sp)
                Button(onClick = { permLauncher.launch(BluetoothAudio.permissions()) }) { Text("Allow Bluetooth") }
            }
            !on -> {
                Text("Bluetooth is off.", color = cs.onSurface, fontSize = 16.sp)
                Button(onClick = {
                    try {
                        enableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                    } catch (_: Exception) {
                        openBluetoothSettings(context)
                    }
                }) { Text("Turn on Bluetooth") }
                Hint("Android asks to confirm with a small box; you stay in CamDeck.")
            }
            else -> {
                Text(
                    Bidi.ltrLine("Sound goes to: " + (output ?: "the tablet's speaker")),
                    color = cs.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Medium
                )
                Text("Paired", color = cs.primary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                if (devices.isEmpty()) Hint("Nothing paired yet. Tap Find new speakers.")
                devices.forEach { d ->
                    MpDeviceRow(d, if (d.connected) "Disconnect" else "Connect", busy == d.address) {
                        if (d.connected) BluetoothAudio.disconnect(context, d.address) else BluetoothAudio.connect(context, d.address)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                    Button(onClick = { BluetoothAudio.scan(context) }, enabled = !scanning) {
                        Text(if (scanning) "Looking\u2026" else "Find new speakers")
                    }
                    TextButton(onClick = { openBluetoothSettings(context) }) { Text("Bluetooth settings") }
                }
                if (found.isNotEmpty()) {
                    Text("Found nearby", color = cs.primary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                    found.forEach { d -> MpDeviceRow(d, "Pair", busy == d.address) { BluetoothAudio.pair(context, d.address) } }
                }
                if (status.isNotBlank()) Text(status, color = cs.onSurfaceVariant, fontSize = 13.sp)
                Hint(
                    "Paired speakers normally reconnect by themselves when switched on. Some tablets don't let apps connect " +
                        "a speaker directly; CamDeck says so if that happens. \"Bluetooth settings\" leaves CamDeck for 3 minutes."
                )
            }
        }
    }
}

@Composable
private fun MpDeviceRow(d: BluetoothAudio.Dev, action: String, busy: Boolean, onAction: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(36.dp).clip(CircleShape).background(if (d.connected) cs.primary else cs.surfaceContainerHighest),
            contentAlignment = Alignment.Center
        ) { MpIcon(MpGlyph.BT, if (d.connected) cs.onPrimary else cs.onSurfaceVariant, Modifier.size(20.dp)) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(Bidi.ltrLine(d.name), color = cs.onSurface, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                when {
                    d.connected -> "Connected"
                    d.bonded -> "Paired"
                    d.audio -> "Speaker or headphones"
                    else -> "Other device"
                },
                color = if (d.connected) cs.primary else cs.onSurfaceVariant, fontSize = 12.sp
            )
        }
        if (busy) CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
        else FilledTonalButton(onClick = onAction) { Text(action) }
    }
}

// ------------------------------------------------------------------ settings

/** Settings \u2192 Music: the music tile, the Shabbos and Yom Tov lock, the network music cache and shares, and Zemer. */
@Composable
fun MusicSettings() {
    rememberMusicReady()
    val x = ExtraPrefs.current
    val tick = mpTick(20_000)
    val st by MusicPlayer.state.collectAsState()
    val block = st.lockUntil
    val next = remember(tick, x) { try { ShabbosGuard.nextWindow() } catch (_: Exception) { null } }
    SectionHeader("Music player", "A tile for music on this tablet or a network share. Tap it for the big player, the library and Bluetooth speakers.")
    SettingsCard {
        ChoiceRow("Music tile", Placement.entries.map { it to it.label }, x.musicPlacement) { v ->
            ExtraPrefs.update { it.copy(musicPlacement = v) }
        }
        Hint("Its size is set in Screen layout \u2192 Card sizes.")
    }
    SectionHeader("Shabbos & Yom Tov lock", "Music stops by itself when it begins, and nothing can be played until it ends.")
    SettingsCard {
        if (block != null) {
            Text(
                "\uD83D\uDD6F\uFE0F Locked now until ${mpWhen(block)}. These settings can't be changed until then.",
                color = Palette.Warn, fontSize = 15.sp, modifier = Modifier.padding(vertical = 6.dp)
            )
        } else {
            SwitchRow(
                "Lock music on Shabbos and Yom Tov",
                "Recommended. Stops playback when it begins and disables every play button until it ends.",
                x.musicShabbosBlock
            ) { v -> ExtraPrefs.update { it.copy(musicShabbosBlock = v) } }
            if (x.musicShabbosBlock) {
                SliderRow("Start the lock before candle lighting", x.musicBlockBeforeMin, 0..60, 5, { "$it min" }) { v ->
                    ExtraPrefs.update { it.copy(musicBlockBeforeMin = v) }
                }
                SliderRow("Keep it locked after Shabbos ends", x.musicBlockAfterMin, 0..60, 5, { "$it min" }) { v ->
                    ExtraPrefs.update { it.copy(musicBlockAfterMin = v) }
                }
                next?.let { w ->
                    Hint("Next lock: ${mpWhen(w.start)} until ${mpWhen(w.end)}" + if (w.estimated) " (worked out on the tablet)" else "")
                }
            }
        }
        Hint(
            "Uses Hebcal's candle lighting and havdalah for the location in Settings \u2192 Weather, so Yom Tov is included. " +
                "As a safety net, every Shabbos is also locked using times worked out on the tablet, even with no internet. " +
                "With no location set, CamDeck can't know Yom Tov and locks Friday noon through Saturday midnight. " +
                "The lock covers network music and Zemer too."
        )
    }
    MusicCacheSettings()
    NetShareSettings()
}

// ------------------------------------------------------------------ up next, now-playing touches

/**
 * The Up next tab: the track playing, then what follows in play order (shuffle included). Tap one to jump to it; its menu removes it
 * (tablet and network songs). Zemer songs too: it is Zemer's own queue, shown as it is.
 */
@Composable
private fun MpQueue(modifier: Modifier) {
    val st by MusicPlayer.state.collectAsState()
    val cs = MaterialTheme.colorScheme
    val locked = st.lockUntil != null
    val next = remember(st.current, st.shuffle, st.repeat, st.queueSize, st.queueVersion) { MusicPlayer.upNext(200) }
    val editable = !MusicPlayer.zemerIsSource
    Column(modifier) {
        val cur = st.current
        if (cur == null) {
            Text("Nothing is playing. Pick something in the Library tab.", color = cs.onSurfaceVariant, fontSize = 14.sp, modifier = Modifier.padding(8.dp))
            return@Column
        }
        Text("Now playing", color = cs.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp, top = 4.dp))
        MpTrackRow(cur, true, enabled = true, playing = st.playing, menu = false) {}
        Text(
            when {
                next.isNotEmpty() -> "Up next \u00B7 ${next.size}${if (next.size >= 200) "+" else ""} " + if (next.size == 1) "track" else "tracks"
                st.repeat == MusicPlayer.Repeat.ALL -> "Up next: the queue starts again"
                else -> "Nothing after this track"
            },
            color = cs.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp)
        )
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            itemsIndexed(next, key = { i, (qi, _) -> "q${qi}_$i" }) { _, (qi, t) ->
                MpTrackRow(
                    t, false, enabled = !locked, playing = false, menu = false,
                    onRemove = if (editable) ({ MusicPlayer.removeFromQueue(qi) }) else null,
                ) { MusicPlayer.jumpTo(qi) }
            }
        }
    }
}

/** Three bouncing bars, like other players show on the track that is playing. Drawn by the app, so it looks the same on every Android version. */
@Composable
private fun EqBars(color: Color) {
    val tr = rememberInfiniteTransition(label = "eq")
    val a by tr.animateFloat(0.3f, 1f, infiniteRepeatable(tween(420, easing = LinearEasing), RepeatMode.Reverse), label = "a")
    val b by tr.animateFloat(1f, 0.35f, infiniteRepeatable(tween(520, easing = LinearEasing), RepeatMode.Reverse), label = "b")
    val c by tr.animateFloat(0.5f, 0.9f, infiniteRepeatable(tween(360, easing = LinearEasing), RepeatMode.Reverse), label = "c")
    Canvas(Modifier.size(18.dp)) {
        val bw = size.width / 5f
        listOf(a, b, c).forEachIndexed { i, f ->
            val h = size.height * f
            drawRoundRect(color, Offset(bw * (i * 2), size.height - h), GSize(bw, h), CornerRadius(bw / 2))
        }
    }
}

/**
 * A soft colour taken from the album art (its average colour), used behind the now-playing pane,
 * the way Apple Music and YouTube Music tint the player. Fades when the track changes. No blur
 * effect is used, so it looks the same on every Android version. Tracks without art: no tint.
 */
@Composable
private fun rememberArtTint(track: MusicPlayer.Track?): Color {
    val context = LocalContext.current
    val artV by MusicPlayer.artVersion.collectAsState()
    val target by produceState(Color.Transparent, track?.id, artV) {
        value = try {
            val b = if (track == null) null else MusicPlayer.art(context, track, 128)
            if (b == null) Color.Transparent else {
                val soft = if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b
                Color(Bitmap.createScaledBitmap(soft, 1, 1, true).getPixel(0, 0)).copy(alpha = 0.42f)
            }
        } catch (_: Throwable) {
            Color.Transparent
        }
    }
    val c by animateColorAsState(target, tween(600), label = "artTint")
    return c
}
