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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
            .clip(RoundedCornerShape(12.dp))
            .background(if (current) cs.secondaryContainer else Color.Transparent)
            .clickable(enabled = enabled) { onClick() }
            .alpha(if (enabled) 1f else 0.5f)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (asFile) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(cs.surfaceContainerHigh), contentAlignment = Alignment.Center) {
                Text("\u266B", color = cs.onSurfaceVariant, fontSize = 20.sp)
            }
        } else {
            MpArt(t, 44.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                Bidi.ltrLine(if (asFile) fileNameOf(t) else t.title), color = if (current) cs.onSecondaryContainer else cs.onSurface, fontSize = 15.sp,
                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            val sub = if (asFile) listOf(t.title, t.artist).map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(" \u00B7 ") else trackSub(t)
            if (sub.isNotBlank()) Text(
                Bidi.ltrLine(sub),
                color = cs.onSurfaceVariant, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        if (current && playing) EqBars(cs.primary)
        else if (t.durationMs > 0) Text(mpTime(t.durationMs), color = cs.onSurfaceVariant, fontSize = 12.sp)
        val canAdd = menu && enabled && MusicPlayer.canEnqueue(t)
        val canMove = onMove != null && enabled
        val canRemove = onRemove != null && enabled
        if (canAdd || canMove || canRemove) {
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
            Text("\u22EE", color = cs.onSurfaceVariant, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Play next") }, onClick = { open = false; MusicPlayer.enqueueAll(tracks, next = true) })
            DropdownMenuItem(text = { Text("Add to queue") }, onClick = { open = false; MusicPlayer.enqueueAll(tracks, next = false) })
        }
    }
}

/**
 * An album with its tracks. Tap the row to open it and choose a song; the Play button plays it from the start; the \u22EE menu has
 * Play next and Add to queue for the whole album. Opening works during the lock too.
 */
@Composable
internal fun MpAlbumRow(tracks: List<MusicPlayer.Track>, canPlay: Boolean, onOpen: () -> Unit, onPlay: () -> Unit) {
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
            val artist = albumArtistLine(tracks)
            Text(
                Bidi.ltrLine((if (first.isNetwork) "\uD83C\uDF10 " else "") + "${tracks.size} ${if (tracks.size == 1) "track" else "tracks"}" + if (artist.isNotBlank()) " \u00B7 $artist" else ""),
                color = cs.onSurfaceVariant, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        TextButton(onClick = onPlay, enabled = canPlay) { Text("Play") }
        MpEnqueueMenu(tracks, enabled = canPlay)
        Text("\u203A", color = cs.onSurfaceVariant, fontSize = 22.sp, modifier = Modifier.padding(start = 2.dp, end = 6.dp))
    }
}

/**
 * The artist shown for an album: its album artist when the songs have one ("Various Artists" for a compilation), else up to two of
 * its songs' artists.
 */
internal fun albumArtistLine(tracks: List<MusicPlayer.Track>): String =
    tracks.firstOrNull { it.albumArtist.isNotBlank() }?.albumArtist?.trim()
        ?: tracks.map { it.artist.trim() }.filter { it.isNotBlank() }.distinct().take(2).joinToString(", ")

/** An artist with all of their tracks (from the tablet, the shares and Zemer together). Tap to open their albums and singles; Play plays everything. */
@Composable
internal fun MpArtistRow(name: String, tracks: List<MusicPlayer.Track>, canPlay: Boolean, onOpen: () -> Unit, onPlay: () -> Unit) {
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
            Text(Bidi.ltrLine(name), color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
internal fun MpBackRow(backLabel: String, title: String, onBack: () -> Unit) {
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
internal fun MpSectionLabel(text: String) {
    Text(
        text, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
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
                Text(l, color = cs.primary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, textAlign = TextAlign.Center)
            }
        }
    }
}
