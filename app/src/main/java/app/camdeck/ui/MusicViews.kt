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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Tab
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.camdeck.AppState
import app.camdeck.data.ExtraPrefs
import app.camdeck.data.Placement
import app.camdeck.data.Prefs
import app.camdeck.music.AlbumCopies
import app.camdeck.music.ArtDiskCache
import app.camdeck.music.BluetoothAudio
import app.camdeck.music.MusicPlayer
import app.camdeck.music.ShabbosGuard
import app.camdeck.spotify.SpotifyPrefs
import app.camdeck.zemer.ZemerLock
import app.camdeck.zemer.ZemerPrefs
import app.camdeck.zemer.ZemerRemote
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

// The music tile, the big player, Bluetooth and settings. Elsewhere: the Library tab in MusicLibrary.kt, its rows in MusicRows.kt,
// Up next in MusicQueue.kt, the Home grid in MusicHome.kt, the folder browser in MusicBrowser.kt and MusicFolders.kt,
// Go to album / artist / folder in MusicNav.kt, and the parts the tile, the strip and the player share in MusicUi.kt.
//
// Material 3 (Dec 14): previous and next are tonal icon buttons around the filled play button; the Bluetooth devices are rounded list
// items; the title is the title-large role; the tile has the same 28 dp corner as the other tiles.
//
// Fits the screen (Dec 14): in the wide layout the now-playing pane works out how much height it has and gives the cover whatever is left after
// the controls ([PANE_FIXED]), so the cover, title, seek bar, buttons, volume and "Plays on" all show at once.
//
// Material 3 pass (Dec 16): the media buttons are Material Symbols with spoken labels (they were drawn shapes TalkBack read as just
// "button"); shuffle and repeat are icon toggle buttons beside previous / play / next, like other players; every control keeps its
// 48 dp touch area (the dense pane used to drop it for the chips); the volume has - and + buttons and no tick marks; the lock is shown
// as a lock banner in the tertiary colours, not in the warning colour; the tabs scroll when they don't fit; the cover's colour tints
// the now-playing pane and its buttons (MusicArtSeed); and in portrait a one-row mini player sits above the tabs and opens into the
// full controls, so the library keeps most of the screen.

/** The height, in dp, of everything in the dense now-playing pane except the cover: what is left of the pane's height is the cover. */
private const val PANE_FIXED = 316

/** The smallest the cover is made, in dp, when the pane is very short (the pane scrolls then, as before). */
private const val ART_MIN = 56

// ------------------------------------------------------------------ small helpers

@Composable
internal fun MpArt(track: MusicPlayer.Track?, size: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val px = with(LocalDensity.current) { size.roundToPx() }.coerceIn(64, 640)
    val artV by MusicPlayer.artVersion.collectAsState()
    // When the library finds which albums are copies of which, covers missing before can come from another copy.
    val copiesV by AlbumCopies.version.collectAsState()
    val bmp by produceState<Bitmap?>(null, track?.id, px, artV, copiesV) {
        value = if (track == null) null else coverBitmap(context, track, px)
    }
    val cs = MaterialTheme.colorScheme
    val shape = if (size > 100.dp) MaterialTheme.shapes.large else MaterialTheme.shapes.small
    Box(
        modifier.size(size).clip(shape).background(cs.primaryContainer),
        contentAlignment = Alignment.Center
    ) {
        val b = bmp
        if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(MusicIcons.Note, contentDescription = null, tint = cs.onPrimaryContainer, modifier = Modifier.size(size * 0.5f))
    }
}

/** Where a tablet album's borrowed cover is saved in [ArtDiskCache]: apart from the keys Zemer and network albums use. */
private fun borrowedKey(albumId: Long): Long = albumId xor 0x7461626C6574L

/**
 * The cover of [track] at about [px] pixels: its own ([ownCover]); when it has none (songs Zemer downloaded to the tablet carry no
 * picture), the cover of another copy of the same album (in Zemer or on a share, [AlbumCopies]), saved on the tablet for next time.
 */
private suspend fun coverBitmap(context: Context, track: MusicPlayer.Track, px: Int): Bitmap? {
    ownCover(context, track, px)?.let { return it }
    val local = !track.isZemer && !track.isNetwork && track.albumId != 0L
    if (local) withContext(Dispatchers.IO) { ArtDiskCache.load(context, borrowedKey(track.albumId), px) }?.let { return it }
    for (c in AlbumCopies.of(track.albumId)) {
        var b: Bitmap? = null
        try {
            b = ownCover(context, c, ArtDiskCache.MAX_PX)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }
        val got: Bitmap = b ?: continue
        if (local) withContext(Dispatchers.IO) { ArtDiskCache.save(context, borrowedKey(track.albumId), got) }
        return withContext(Dispatchers.IO) { ArtDiskCache.fitTo(got, px) }
    }
    return null
}

/**
 * The cover in or next to [track] itself. For Zemer and network music (which need a connection) the cover is read from the tablet's
 * own copy first ([ArtDiskCache]); when there is none yet it is fetched once at the largest saved size, saved, and scaled down for this
 * request. So covers survive a restart and still show with no internet. Music on the tablet itself is read as before.
 */
private suspend fun ownCover(context: Context, track: MusicPlayer.Track, px: Int): Bitmap? {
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

internal fun mpTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
    else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}

private fun mpFrac(pos: Long, dur: Long): Float =
    if (dur <= 0) 0f else (pos.toFloat() / dur).let { if (it.isNaN()) 0f else it.coerceIn(0f, 1f) }

/** "9:42 PM", "tomorrow 9:42 PM" or "Sat 9:42 PM", in the clock format set in Settings. */
internal fun mpWhen(t: LocalDateTime): String {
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

/** The Shabbos / Yom Tov lock as a Material 3 banner: a lock and the text on the tertiary container (it is not an error). */
@Composable
private fun LockBanner(text: String, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier.clip(MaterialTheme.shapes.medium).background(cs.tertiaryContainer).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Filled.Lock, contentDescription = null, tint = cs.onTertiaryContainer, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, color = cs.onTertiaryContainer, style = MaterialTheme.typography.labelLarge)
    }
}

/** "Artist \u00B7 Album", with a globe in front for tracks on a network share. Used where the line is plain text (the library rows). */
internal fun trackSub(t: MusicPlayer.Track): String =
    (if (t.isNetwork) "\uD83C\uDF10 " else "") + musicSubText(t)

/** Play / pause; with nothing loaded, the whole library from the start. */
private fun playOrToggle(cur: MusicPlayer.Track?) {
    if (cur == null) {
        val lib = MusicPlayer.library.value
        if (lib.isNotEmpty()) MusicPlayer.playQueue(lib, 0, whole = true)
    } else MusicPlayer.toggle()
}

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
    val type = MaterialTheme.typography
    PanelCard(
        modifier.clip(MaterialTheme.shapes.extraLarge).clickable(onClickLabel = "Open the music player") { open = true },
        padding = 12.dp
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MpArt(st.current, if (compact) 44.dp else 56.dp, Modifier.alpha(if (locked) 0.5f else 1f))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    Bidi.ltrLine(st.current?.title ?: "Music"), color = cs.onSurface, style = type.titleMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                val cur = st.current
                when {
                    lockUntil != null -> MusicSubLine("Locked for Shabbos until " + mpWhen(lockUntil), type.bodySmall, locked = true)
                    st.message.isNotBlank() -> MusicSubLine(st.message, type.bodySmall, warn = true)
                    cur != null -> MusicSubLine(musicSubText(cur), type.bodySmall, network = cur.isNetwork)
                    else -> MusicSubLine("Tap to pick music", type.bodySmall)
                }
            }
            if (output != null) {
                Box(
                    Modifier.padding(start = 6.dp).size(28.dp).clip(CircleShape).background(cs.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(MusicIcons.Bluetooth, contentDescription = "Plays on $output", tint = cs.onPrimaryContainer, modifier = Modifier.size(18.dp))
                }
            }
        }
        if (st.durationMs > 0 && !locked) MpTileProgress(st.durationMs, st.sleepText, compact)
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { MusicPlayer.previous() }, enabled = !locked && st.current != null) {
                Icon(MusicIcons.SkipPrevious, contentDescription = "Previous")
            }
            FilledIconButton(
                onClick = { if (st.current == null) open = true else MusicPlayer.toggle() },
                enabled = !locked,
                modifier = Modifier.size(52.dp)
            ) {
                Icon(
                    if (st.playing) MusicIcons.Pause else MusicIcons.Play,
                    contentDescription = if (st.playing) "Pause" else "Play", modifier = Modifier.size(28.dp)
                )
            }
            IconButton(onClick = { MusicPlayer.next() }, enabled = !locked && st.current != null) {
                Icon(MusicIcons.SkipNext, contentDescription = "Next")
            }
        }
    }
}

/** The tile's progress bar and times: the only part of the tile that follows the playing position. */
@Composable
private fun MpTileProgress(durationMs: Long, sleepText: String, compact: Boolean) {
    val pos by MusicPlayer.position.collectAsState()
    val cs = MaterialTheme.colorScheme
    val small = MaterialTheme.typography.labelSmall
    val frac = mpFrac(pos, durationMs)
    LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
    if (!compact) {
        Row(Modifier.fillMaxWidth().padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(mpTime(pos), color = cs.onSurfaceVariant, style = small)
            Spacer(Modifier.weight(1f))
            if (sleepText.isNotBlank()) {
                Icon(MusicIcons.Bedtime, contentDescription = "Sleep timer", tint = cs.primary, modifier = Modifier.size(12.dp))
                Spacer(Modifier.width(3.dp))
                Text(sleepText, color = cs.primary, style = small, maxLines = 1)
            }
            Spacer(Modifier.weight(1f))
            Text("-" + mpTime(durationMs - pos), color = cs.onSurfaceVariant, style = small)
        }
    }
}

// ------------------------------------------------------------------ the big player

/** The tabs of the big player. Rip CDs is shown only while it is switched on in Settings \u2192 Paused features. */
private enum class MpTab(val label: String) {
    LIBRARY("Library"), QUEUE("Up next"), ZEMER("Zemer"), SPOTIFY("Spotify"), RIP("Rip CDs"), BLUETOOTH("Bluetooth")
}

/**
 * Full-screen player. Landscape: now playing on the left, the tabs ([MpTab]) on the right. Portrait: a one-row mini player above
 * the tabs ([MpMiniPlayer]) that opens into the full controls. The settings of the music player, Zemer and the ripper are in
 * Settings (behind the Settings PIN), not here. Closing it (or a few minutes without a touch) locks the PIN-protected Zemer tab again.
 */
@Composable
fun MusicDialog(onDismiss: () -> Unit) {
    rememberMusicReady()
    ReturnWhenIdle(Prefs.current.homeReturnSec, minSeconds = 300) { onDismiss() }
    var tab by rememberSaveable { mutableStateOf(MpTab.LIBRARY) }
    var miniOpen by rememberSaveable { mutableStateOf(false) }
    val ripOn = rememberRipCdsOn()
    val spotifyCfg by SpotifyPrefs.config.collectAsState()
    val spotifyOn = spotifyCfg.enabled
    val tabs = remember(ripOn, spotifyOn) {
        MpTab.entries.filter { (it != MpTab.RIP || ripOn) && (it != MpTab.SPOTIFY || spotifyOn) }
    }
    // A tab that was switched off while it was open falls back to the Library.
    val shown = if (tab in tabs) tab else MpTab.LIBRARY
    val nowSt by MusicPlayer.state.collectAsState()
    val artColors = rememberMusicArtColors(nowSt.current)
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
    // Go to album / artist / folder in the now-playing pane: show the Library, which opens the place (see MusicNav).
    val navRequest by MusicNav.request.collectAsState()
    LaunchedEffect(navRequest) { if (navRequest != null) tab = MpTab.LIBRARY }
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
                .deckEntry(Unit, .88f)
                .fillMaxWidth(0.96f)
                .fillMaxHeight(0.94f)
                .clip(MaterialTheme.shapes.extraLarge)
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
        ) {
            val w = maxWidth
            val h = maxHeight
            if (w >= 720.dp) {
                val pane = w * 0.36f
                // The cover gets what is left of the pane's height after everything else (the window's 20 dp padding top and bottom, the pane's
                // 8 dp, and PANE_FIXED for the text and controls), never more than before and never less than ART_MIN.
                val room = h - 40.dp - 16.dp - PANE_FIXED.dp
                val artSize = room.coerceIn(ART_MIN.dp, maxOf(ART_MIN.dp, minOf(pane - 72.dp, h * 0.34f)))
                Row(Modifier.fillMaxSize().padding(20.dp)) {
                    MaterialTheme(colorScheme = artColors.scheme) {
                        MpNowPlaying(
                            true, artSize,
                            Modifier.width(pane).fillMaxHeight().clip(MaterialTheme.shapes.large)
                                .background(Brush.verticalGradient(listOf(artColors.tint, Color.Transparent)))
                                .padding(horizontal = 12.dp, vertical = 8.dp).verticalScroll(rememberScrollState()),
                            dense = true
                        )
                    }
                    Spacer(Modifier.width(20.dp))
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        MpHeader(tabs, shown, { tab = it }, onDismiss)
                        Spacer(Modifier.height(8.dp))
                        MpTabBody(shown, Modifier.weight(1f).fillMaxWidth())
                    }
                }
            } else {
                Column(Modifier.fillMaxSize().padding(16.dp)) {
                    MpHeader(tabs, shown, { tab = it }, onDismiss)
                    MaterialTheme(colorScheme = artColors.scheme) {
                        if (miniOpen) {
                            MpNowPlaying(false, 64.dp, Modifier.fillMaxWidth().padding(vertical = 8.dp), onCollapse = { miniOpen = false })
                        } else {
                            MpMiniPlayer(artColors.tint, Modifier.fillMaxWidth().padding(vertical = 8.dp)) { miniOpen = true }
                        }
                    }
                    MpTabBody(shown, Modifier.weight(1f).fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun MpHeader(tabs: List<MpTab>, tab: MpTab, onTab: (MpTab) -> Unit, onClose: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        // Scrolls sideways when the labels don't fit (portrait, a narrow window), instead of cutting them short.
        ScrollableTabRow(
            selectedTabIndex = tabs.indexOf(tab).coerceAtLeast(0), modifier = Modifier.weight(1f),
            containerColor = Color.Transparent, edgePadding = 0.dp
        ) {
            tabs.forEach { t ->
                Tab(selected = tab == t, onClick = { onTab(t) }, text = { Text(t.label, maxLines = 1) })
            }
        }
        IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Close") }
    }
}

@Composable
private fun MpTabBody(tab: MpTab, modifier: Modifier) {
    when (tab) {
        MpTab.LIBRARY -> MpLibrary(modifier)
        MpTab.QUEUE -> MpQueue(modifier)
        MpTab.ZEMER -> ZemerBrowser(modifier)
        MpTab.SPOTIFY -> SpotifyBrowser(modifier)
        MpTab.RIP -> RipPanel(modifier)
        MpTab.BLUETOOTH -> MpBluetooth(modifier)
    }
}

/**
 * The portrait player above the tabs, one row like the mini player of other music apps: cover, title, previous / play / next and a
 * thin progress line. Tap it (or the arrow) for the full controls.
 */
@Composable
private fun MpMiniPlayer(tint: Color, modifier: Modifier, onExpand: () -> Unit) {
    val st by MusicPlayer.state.collectAsState()
    val cs = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val cur = st.current
    val lockUntil = st.lockUntil
    val locked = lockUntil != null
    Column(
        modifier.clip(MaterialTheme.shapes.large).background(cs.surfaceContainerHigh)
            .background(Brush.horizontalGradient(listOf(tint, Color.Transparent)))
            .clickable(onClickLabel = "Show the player controls", onClick = onExpand)
    ) {
        Row(Modifier.padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            MpArt(cur, 48.dp, Modifier.alpha(if (locked) 0.5f else 1f))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    Bidi.ltrLine(cur?.title ?: "Nothing playing"), color = cs.onSurface, style = type.titleSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                when {
                    lockUntil != null -> MusicSubLine("Locked until " + mpWhen(lockUntil), type.bodySmall, locked = true)
                    st.message.isNotBlank() -> MusicSubLine(st.message, type.bodySmall, warn = true)
                    cur != null -> MusicSubLine(musicSubText(cur), type.bodySmall, network = cur.isNetwork)
                    else -> MusicSubLine("Pick something from the library", type.bodySmall)
                }
            }
            IconButton(onClick = { MusicPlayer.previous() }, enabled = !locked && cur != null) {
                Icon(MusicIcons.SkipPrevious, contentDescription = "Previous")
            }
            FilledIconButton(onClick = { playOrToggle(cur) }, enabled = !locked) {
                Icon(if (st.playing) MusicIcons.Pause else MusicIcons.Play, contentDescription = if (st.playing) "Pause" else "Play")
            }
            IconButton(onClick = { MusicPlayer.next() }, enabled = !locked && cur != null) {
                Icon(MusicIcons.SkipNext, contentDescription = "Next")
            }
            IconButton(onClick = onExpand) { Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Show the player controls") }
        }
        if (!locked && cur != null && st.durationMs > 0) MpMiniProgress(st.durationMs)
    }
}

/** The mini player's progress line: the only part of it that follows the playing position. */
@Composable
private fun MpMiniProgress(durationMs: Long) {
    val pos by MusicPlayer.position.collectAsState()
    val frac = mpFrac(pos, durationMs)
    LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth().height(3.dp))
}

/**
 * The now-playing pane. [dense] (the wide layout's left pane) makes it fit a short window: a one-line title, the times beside the seek bar instead
 * of under it, smaller buttons and less space between the parts; every control keeps its 48 dp touch area. The cover's size is chosen by
 * the caller from the height it has. [onCollapse] (portrait): an arrow that goes back to the mini player.
 */
@Composable
private fun MpNowPlaying(big: Boolean, artSize: Dp, modifier: Modifier, dense: Boolean = false, onCollapse: (() -> Unit)? = null) {
    val context = LocalContext.current
    val st by MusicPlayer.state.collectAsState()
    val tick = mpTick(10_000)
    val lockUntil = st.lockUntil
    val locked = lockUntil != null
    val output = remember(tick, st.playing) { BluetoothAudio.outputName(context) }
    val cs = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val cur = st.current
    val title = cur?.title ?: "Nothing playing"
    Column(modifier, horizontalAlignment = if (big) Alignment.CenterHorizontally else Alignment.Start) {
        if (big) {
            MpArt(cur, artSize, Modifier.alpha(if (locked) 0.5f else 1f))
            Spacer(Modifier.height(if (dense) 8.dp else 16.dp))
            Text(
                Bidi.ltrLine(title), color = cs.onSurface,
                style = if (dense) type.titleMedium else type.titleLarge,
                maxLines = if (dense) 1 else 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center
            )
            if (cur != null) MusicSubLine(musicSubText(cur), if (dense) type.bodySmall else type.bodyMedium, network = cur.isNetwork)
            else MusicSubLine("Pick something from the library", if (dense) type.bodySmall else type.bodyMedium)
            if (cur != null) MpGoToLinks(cur, center = true)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MpArt(cur, artSize, Modifier.alpha(if (locked) 0.5f else 1f))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(Bidi.ltrLine(title), color = cs.onSurface, style = type.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (cur != null) MusicSubLine(musicSubText(cur), type.bodyMedium, network = cur.isNetwork)
                    else MusicSubLine("Pick something from the library", type.bodyMedium)
                    if (cur != null) MpGoToLinks(cur, center = false)
                }
                if (onCollapse != null) {
                    IconButton(onClick = onCollapse) { Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Show less") }
                }
            }
        }
        if (lockUntil != null) {
            LockBanner("Music is locked for Shabbos / Yom Tov until " + mpWhen(lockUntil), Modifier.padding(top = if (dense) 6.dp else 10.dp))
        } else if (st.message.isNotBlank()) {
            Text(st.message, color = Palette.Warn, style = type.bodySmall, modifier = Modifier.padding(top = if (dense) 4.dp else 8.dp))
        }
        MpSeekBar(st.durationMs, locked, inline = dense)
        MpTransport(st, cur, locked, big, dense)
        MpVolume()
        Row(
            Modifier.fillMaxWidth().padding(top = if (dense) 0.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                if (output != null) MusicIcons.Bluetooth else MusicIcons.VolumeUp, contentDescription = null,
                tint = if (output != null) cs.primary else cs.onSurfaceVariant, modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                Bidi.ltrLine(output?.let { "Plays on $it" } ?: "Plays on the tablet's speaker"),
                color = cs.onSurfaceVariant, style = type.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            FilterChip(
                selected = st.sleepText.isNotBlank(), onClick = { MusicPlayer.cycleSleep() }, enabled = cur != null,
                label = { Text(if (st.sleepText.isBlank()) "Sleep" else st.sleepText, maxLines = 1) },
                leadingIcon = { Icon(MusicIcons.Bedtime, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) }
            )
        }
    }
}

/**
 * Shuffle, previous, play, next and repeat, in one row like other players when the pane is wide enough; on a narrow pane shuffle and
 * repeat go on a row of their own under the three. Shuffle and repeat work for every source: for a Zemer song they are set on
 * Zemer's own queue.
 */
@Composable
private fun MpTransport(st: MusicPlayer.State, cur: MusicPlayer.Track?, locked: Boolean, big: Boolean, dense: Boolean) {
    val side = if (dense) 48.dp else 56.dp
    val sideIcon = if (dense) 28.dp else 32.dp
    val play = if (dense) 64.dp else if (big) 76.dp else 64.dp
    val playIcon = if (dense) 34.dp else if (big) 40.dp else 34.dp
    val gap = if (dense) 8.dp else 16.dp
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = if (dense) 2.dp else 6.dp)) {
        // Shuffle and repeat are 48 dp each with their touch area.
        val oneRow = maxWidth >= side * 2 + play + 48.dp * 2 + gap * 4
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (oneRow) MusicShuffleToggle(st, !locked)
                FilledTonalIconButton(onClick = { MusicPlayer.previous() }, enabled = !locked && cur != null, modifier = Modifier.size(side)) {
                    Icon(MusicIcons.SkipPrevious, contentDescription = "Previous", modifier = Modifier.size(sideIcon))
                }
                FilledIconButton(onClick = { playOrToggle(cur) }, enabled = !locked, modifier = Modifier.size(play)) {
                    Icon(
                        if (st.playing) MusicIcons.Pause else MusicIcons.Play,
                        contentDescription = if (st.playing) "Pause" else "Play", modifier = Modifier.size(playIcon)
                    )
                }
                FilledTonalIconButton(onClick = { MusicPlayer.next() }, enabled = !locked && cur != null, modifier = Modifier.size(side)) {
                    Icon(MusicIcons.SkipNext, contentDescription = "Next", modifier = Modifier.size(sideIcon))
                }
                if (oneRow) MusicRepeatToggle(st, !locked)
            }
            if (!oneRow) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    MusicShuffleToggle(st, !locked)
                    MusicRepeatToggle(st, !locked)
                }
            }
        }
    }
}

/**
 * The seek bar and times of the big player: the only part of it that follows the playing position. [inline] puts the times at the two ends of the
 * bar on one line (the dense pane); otherwise they are under it, as before.
 */
@Composable
private fun MpSeekBar(durationMs: Long, locked: Boolean, inline: Boolean = false) {
    val pos by MusicPlayer.position.collectAsState()
    val cs = MaterialTheme.colorScheme
    val timeStyle = MaterialTheme.typography.labelMedium
    var dragging by remember { mutableStateOf<Float?>(null) }
    val frac = mpFrac(pos, durationMs)
    val slider: @Composable (Modifier) -> Unit = { m ->
        Slider(
            value = (dragging ?: frac).coerceIn(0f, 1f),
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                dragging?.let { MusicPlayer.seekTo((it * durationMs).toLong()) }
                dragging = null
            },
            enabled = !locked && durationMs > 0,
            modifier = m.semantics { contentDescription = "Position in the song" }
        )
    }
    val now = mpTime(((dragging ?: frac) * durationMs).toLong())
    if (inline) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(now, color = cs.onSurfaceVariant, style = timeStyle, maxLines = 1)
            slider(Modifier.weight(1f).padding(horizontal = 6.dp))
            Text(mpTime(durationMs), color = cs.onSurfaceVariant, style = timeStyle, maxLines = 1)
        }
    } else {
        slider(Modifier.fillMaxWidth().padding(top = 8.dp))
        Row(Modifier.fillMaxWidth()) {
            Text(now, color = cs.onSurfaceVariant, style = timeStyle)
            Spacer(Modifier.weight(1f))
            Text(mpTime(durationMs), color = cs.onSurfaceVariant, style = timeStyle)
        }
    }
}

/** The tablet's music volume: - and + buttons around a slider with no tick marks (one tick per step was a row of dots). */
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
    val set: (Int) -> Unit = { v ->
        vol = v.coerceIn(0, max)
        try { am.setStreamVolume(AudioManager.STREAM_MUSIC, vol, 0) } catch (_: Exception) {}
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        IconButton(onClick = { set(vol - 1) }, enabled = vol > 0) { Icon(MusicIcons.VolumeDown, contentDescription = "Volume down") }
        Slider(
            value = vol.toFloat(),
            onValueChange = { v -> if (v.roundToInt() != vol) set(v.roundToInt()) },
            valueRange = 0f..max.toFloat(),
            modifier = Modifier.weight(1f).semantics { contentDescription = "Volume" }
        )
        IconButton(onClick = { set(vol + 1) }, enabled = vol < max) { Icon(MusicIcons.VolumeUp, contentDescription = "Volume up") }
    }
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
    val type = MaterialTheme.typography
    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            !hasAdapter -> Text("This tablet has no Bluetooth.", color = cs.onSurface, style = type.bodyLarge)
            !granted -> {
                Text("Allow CamDeck to use Bluetooth to list, pair and switch speakers here.", color = cs.onSurface, style = type.bodyLarge)
                Button(onClick = { permLauncher.launch(BluetoothAudio.permissions()) }) { Text("Allow Bluetooth") }
            }
            !on -> {
                Text("Bluetooth is off.", color = cs.onSurface, style = type.bodyLarge)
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
                    color = cs.onSurface, style = type.titleMedium
                )
                Text("Paired", color = cs.primary, style = type.titleSmall, modifier = Modifier.padding(top = 6.dp))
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
                    Text("Found nearby", color = cs.primary, style = type.titleSmall, modifier = Modifier.padding(top = 6.dp))
                    found.forEach { d -> MpDeviceRow(d, "Pair", busy == d.address) { BluetoothAudio.pair(context, d.address) } }
                }
                if (status.isNotBlank()) Text(status, color = cs.onSurfaceVariant, style = type.bodySmall)
                Hint(
                    "Paired speakers normally reconnect by themselves when switched on. Some tablets don't let apps connect " +
                        "a speaker directly; CamDeck says so if that happens. \"Bluetooth settings\" leaves CamDeck for 3 minutes."
                )
            }
        }
    }
}

/** A Bluetooth device as a Material 3 list item: a rounded container with the icon, the name, its state and the action. */
@Composable
private fun MpDeviceRow(d: BluetoothAudio.Dev, action: String, busy: Boolean, onAction: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(cs.surfaceContainerHigh).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(36.dp).clip(CircleShape).background(if (d.connected) cs.primary else cs.surfaceContainerHighest),
            contentAlignment = Alignment.Center
        ) {
            Icon(MusicIcons.Bluetooth, contentDescription = null, tint = if (d.connected) cs.onPrimary else cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(Bidi.ltrLine(d.name), color = cs.onSurface, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                when {
                    d.connected -> "Connected"
                    d.bonded -> "Paired"
                    d.audio -> "Speaker or headphones"
                    else -> "Other device"
                },
                color = if (d.connected) cs.primary else cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall
            )
        }
        if (busy) CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
        else FilledTonalButton(onClick = onAction) { Text(action) }
    }
}

// ------------------------------------------------------------------ settings

/** Settings \u2192 Music: the music tile, the Shabbos and Yom Tov lock, the network music cache, Zemer downloads to the NAS, and the shares. */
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
            LockBanner(
                "Locked now until ${mpWhen(block)}. These settings can't be changed until then.",
                Modifier.padding(vertical = 6.dp)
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
    ZemerNasSettings()
    SpotifySettings()
    NetShareSettings()
}
