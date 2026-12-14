package app.camdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.AppState
import app.camdeck.music.MusicPlayer

// The rows of the music library and Up next lists, and the A-Z letter bar.
//
// Material 3 (Dec 14): these are list items in the Material 3 pattern. The name is the body-large role and the line under it the small variant
// role; the playing one sits on the secondary container with a 16 dp corner; the menu and the chevron are icons (they were text glyphs); the Play
// button of an album or an artist is a tonal icon button (it was a text button on every row); the row that goes back has an arrow.

/**
 * One track in a list. Everything it shows comes in as parameters, so a row only redraws when
 * its own track becomes (or stops being) the one playing. Before, every row also listened to
 * the player and redrew twice a second while music played.
 *
 * [asFile]: shown as a file in the PC-style folder view: a music-file symbol, the file name, and under it the song's title and artist.
 *
 * The menu button:
 *  - in the library ([menu] true; tablet and network songs): Play next and Add to queue, like other music players;
 *  - in Up next: Move to play next / Move to end ([onMove], true = next) and Remove from Up next ([onRemove]). The caller wires
 *    them to [MusicPlayer.moveInQueue] and [MusicPlayer.removeFromQueue] with the song's queue index.
 */
@Composable
internal fun MpTrackRow(
    t: MusicPlayer.Track, current: Boolean, enabled: Boolean, playing: Boolean,
    menu: Boolean = true,
    asFile: Boolean = false,
    onRemove: (() -> Unit)? = null,
    onMove: ((toNext: Boolean) -> Unit)? = null,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (current) cs.secondaryContainer else Color.Transparent)
            .clickable(enabled = enabled) { onClick() }
            .alpha(if (enabled) 1f else 0.5f)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (asFile) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(cs.surfaceContainerHigh), contentAlignment = Alignment.Center) {
                Text("\u266B", color = cs.onSurfaceVariant, fontSize = 20.sp)
            }
        } else {
            MpArt(t, 44.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                Bidi.ltrLine(if (asFile) fileNameOf(t) else t.title), color = if (current) cs.onSecondaryContainer else cs.onSurface,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            val sub = if (asFile) listOf(t.title, t.artist).map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(" \u00B7 ") else trackSub(t)
            if (sub.isNotBlank()) Text(
                Bidi.ltrLine(sub),
                color = if (current) cs.onSecondaryContainer.copy(alpha = 0.75f) else cs.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        if (current && playing) EqBars(cs.primary)
        else if (t.durationMs > 0) Text(mpTime(t.durationMs), color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        val canAdd = menu && enabled && MusicPlayer.canEnqueue(t)
        val canMove = onMove != null && enabled
        val canRemove = onRemove != null && enabled
        if (canAdd || canMove || canRemove) {
            Box {
                var menuOpen by remember { mutableStateOf(false) }
                IconButton(onClick = { menuOpen = true; AppState.touch() }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "More", tint = cs.onSurfaceVariant)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (canAdd) {
                        DropdownMenuItem(text = { Text("Play next") }, onClick = { menuOpen = false; MusicPlayer.enqueue(t, next = true) })
                        DropdownMenuItem(text = { Text("Add to queue") }, onClick = { menuOpen = false; MusicPlayer.enqueue(t, next = false) })
                    }
                    if (canMove) {
                        DropdownMenuItem(text = { Text("Move to play next") }, onClick = { menuOpen = false; onMove?.invoke(true) })
                        DropdownMenuItem(text = { Text("Move to end") }, onClick = { menuOpen = false; onMove?.invoke(false) })
                    }
                    if (canRemove) {
                        DropdownMenuItem(text = { Text("Remove from Up next") }, onClick = { menuOpen = false; onRemove?.invoke() })
                    }
                }
            }
        }
    }
}

/**
 * The \u22EE menu of an album or folder row: Play next and Add to queue for all of its songs, in their own order
 * ([MusicPlayer.enqueueAll]). Not shown when none of its songs can be queued (Zemer albums: Zemer keeps its own queue).
 */
@Composable
internal fun MpEnqueueMenu(tracks: List<MusicPlayer.Track>, enabled: Boolean) {
    if (!MusicPlayer.canEnqueueAny(tracks)) return
    val cs = MaterialTheme.colorScheme
    Box {
        var open by remember { mutableStateOf(false) }
        IconButton(onClick = { open = true; AppState.touch() }, enabled = enabled) {
            Icon(Icons.Filled.MoreVert, contentDescription = "More", tint = cs.onSurfaceVariant)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Play next") }, onClick = { open = false; MusicPlayer.enqueueAll(tracks, next = true) })
            DropdownMenuItem(text = { Text("Add to queue") }, onClick = { open = false; MusicPlayer.enqueueAll(tracks, next = false) })
        }
    }
}

/**
 * An album with its tracks. Tap the row to open it and choose a song; the play button plays it from the start; the \u22EE menu has
 * Play next and Add to queue for the whole album. Opening works during the lock too.
 */
@Composable
internal fun MpAlbumRow(tracks: List<MusicPlayer.Track>, canPlay: Boolean, onOpen: () -> Unit, onPlay: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val first = tracks.first()
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { onOpen() }.padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MpArt(first, 56.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(Bidi.ltrLine(first.album.ifBlank { "Unknown album" }), color = cs.onSurface, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val artist = albumArtistLine(tracks)
            Text(
                Bidi.ltrLine((if (first.isNetwork) "\uD83C\uDF10 " else "") + "${tracks.size} ${if (tracks.size == 1) "track" else "tracks"}" + if (artist.isNotBlank()) " \u00B7 $artist" else ""),
                color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        FilledTonalIconButton(onClick = onPlay, enabled = canPlay) {
            Icon(Icons.Filled.PlayArrow, contentDescription = "Play " + first.album.ifBlank { "album" })
        }
        MpEnqueueMenu(tracks, enabled = canPlay)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.padding(start = 2.dp, end = 4.dp))
    }
}

/**
 * The artist shown for an album: its album artist when the songs have one ("Various Artists" for a compilation), else up to two of
 * its songs' artists.
 */
internal fun albumArtistLine(tracks: List<MusicPlayer.Track>): String =
    tracks.firstOrNull { it.albumArtist.isNotBlank() }?.albumArtist?.trim()
        ?: tracks.map { it.artist.trim() }.filter { it.isNotBlank() }.distinct().take(2).joinToString(", ")

/** An artist with all of their tracks (from the tablet, the shares and Zemer together). Tap to open their albums and singles; the play button plays everything. */
@Composable
internal fun MpArtistRow(name: String, tracks: List<MusicPlayer.Track>, canPlay: Boolean, onOpen: () -> Unit, onPlay: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val first = tracks.first()
    val albumCount = tracks.map { it.albumId }.distinct().size
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { onOpen() }.padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MpArt(first, 56.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(Bidi.ltrLine(name), color = cs.onSurface, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "$albumCount ${if (albumCount == 1) "album" else "albums"} \u00B7 ${tracks.size} ${if (tracks.size == 1) "track" else "tracks"}",
                color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        FilledTonalIconButton(onClick = onPlay, enabled = canPlay) {
            Icon(Icons.Filled.PlayArrow, contentDescription = "Play " + name)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.padding(start = 2.dp, end = 4.dp))
    }
}

/** The row at the top of an opened artist or album: tap it to go back one level. */
@Composable
internal fun MpBackRow(backLabel: String, title: String, onBack: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { onBack() }.padding(horizontal = 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Back", tint = cs.primary)
        Text(backLabel, color = cs.primary, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(12.dp))
        Text(
            Bidi.ltrLine(title), color = cs.onSurface, style = MaterialTheme.typography.titleMedium,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
        )
    }
}

@Composable
internal fun MpSectionLabel(text: String) {
    Text(
        text, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp)
    )
}

// ------------------------------------------------------------------ A-Z letter bar

/** The letter a name is listed under in the letter bar: its first letter (any alphabet, Hebrew too), or "#" for digits and symbols. */
internal fun jumpLetter(name: String): String {
    val c = name.trim().firstOrNull { !it.isWhitespace() } ?: return "#"
    return if (c.isLetter()) c.uppercaseChar().toString() else "#"
}

/** For a list in display order: each letter that occurs, with the position of its first item. [key] null = no letter bar. */
internal fun <T> letterIndex(list: List<T>, key: ((T) -> String)?): List<Pair<String, Int>> {
    if (key == null) return emptyList()
    val out = ArrayList<Pair<String, Int>>()
    val seen = HashSet<String>()
    list.forEachIndexed { i, x -> val l = jumpLetter(key(x)); if (seen.add(l)) out += l to i }
    return out
}

/**
 * The letter bar along the side of a long list, like the fast-scroll bar of Poweramp, Musicolet and the Android contacts app:
 * tap a letter to jump to the first item that starts with it. Only letters that occur are shown; each gets an equal share of the
 * height, so it fits on any screen.
 */
@Composable
internal fun MpLetterBar(letters: List<String>, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier.width(28.dp).clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainerHigh).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        letters.forEach { l ->
            Box(
                Modifier.weight(1f).fillMaxWidth().clickable { AppState.touch(); onPick(l) },
                contentAlignment = Alignment.Center
            ) {
                Text(l, color = cs.primary, style = MaterialTheme.typography.labelSmall, maxLines = 1, textAlign = TextAlign.Center)
            }
        }
    }
}
