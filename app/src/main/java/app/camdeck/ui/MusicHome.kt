package app.camdeck.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.music.MusicPins
import app.camdeck.music.MusicPlayer
import app.camdeck.zemer.ZemerNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The first page of the music library: every album from every source (this tablet, the network shares and Zemer) as one scrolling grid
 * of cover tiles. [albums] is one list of songs per album, already in album order and sorted by album name, with copies of one album
 * in several places merged ([AlbumMerge]; [merged] maps a hidden copy to the album shown and counts the copies). [recent] are the
 * albums opened or played most recently (newest first); they are shown as a row on top. Tap a tile to open the album and pick a
 * song; the Play button on a tile plays the album from its first song.
 *
 * Pinned albums ([MusicPins]), like pinning in Spotify or Apple Music: long-press a tile and choose Pin to top. Pinned albums come
 * first (the newest pin first) and stay after a restart; long-press again and choose Unpin. A pinned album isn't repeated in
 * All albums. A pin whose album is missing right now (a network share that is off) is kept and shows again when the album is back.
 * A pin made on any copy of a merged album pins the album shown, and Unpin removes the pins of all its copies.
 *
 * Continue listening: long-press a tile there and choose Remove from Continue listening ([onForget]), or tap Clear ([onClearRecent])
 * to empty the row.
 */
@Composable
internal fun MpAlbumHome(
    albums: List<List<MusicPlayer.Track>>,
    merged: AlbumMerge.Result<List<MusicPlayer.Track>>,
    recent: List<List<MusicPlayer.Track>>,
    canPlay: Boolean,
    modifier: Modifier,
    onOpen: (Long) -> Unit,
    onPlay: (List<MusicPlayer.Track>) -> Unit,
    onForget: (Long) -> Unit,
    onClearRecent: () -> Unit,
) {
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { MusicPins.load() } }
    val pinIds by MusicPins.pins.collectAsState()
    // The pins as albums shown here: a pin on a hidden copy counts for the album that is shown.
    val shownPins = remember(pinIds, merged) { pinIds.map { merged.resolve(it) }.distinct() }
    val pinned = remember(shownPins, albums) { MusicPins.pick(shownPins, albums) { it.first().albumId } }
    val rest = remember(pinned, albums) {
        if (pinned.isEmpty()) albums else {
            val ids = pinned.map { it.first().albumId }.toHashSet()
            albums.filter { it.first().albumId !in ids }
        }
    }
    // Pin the album shown, or unpin it by removing the pins of every copy of it.
    val onPin: (Long) -> Unit = { id ->
        val stored = pinIds.filter { merged.resolve(it) == id }
        if (stored.isEmpty()) MusicPins.toggle(id) else stored.forEach { MusicPins.toggle(it) }
    }
    val copiesOf: (List<MusicPlayer.Track>) -> Int = { merged.copies[it.first().albumId] ?: 1 }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(150.dp),
        modifier = modifier,
        contentPadding = PaddingValues(4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (pinned.isNotEmpty()) {
            item(key = "pinned_label", span = { GridItemSpan(maxLineSpan) }) { MpHomeLabel("\uD83D\uDCCC Pinned \u00B7 ${pinned.size}") }
            items(pinned, key = { "pin_" + it.first().albumId }) { group ->
                val id = group.first().albumId
                MpAlbumTile(group, canPlay, true, { onOpen(id) }, { onPlay(group) }, { onPin(id) }, copies = copiesOf(group))
            }
        }
        if (recent.isNotEmpty()) {
            item(key = "recent", span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MpHomeLabel("Continue listening")
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = onClearRecent) { Text("Clear") }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(recent, key = { it.first().albumId }) { group ->
                            val id = group.first().albumId
                            MpAlbumTile(
                                group, canPlay, id in shownPins,
                                onOpen = { onOpen(id) }, onPlay = { onPlay(group) }, onPin = { onPin(id) },
                                onForget = { onForget(id) }, copies = copiesOf(group), modifier = Modifier.width(140.dp),
                            )
                        }
                    }
                }
            }
        }
        if (pinned.isNotEmpty() || recent.isNotEmpty()) {
            item(key = "all_label", span = { GridItemSpan(maxLineSpan) }) {
                MpHomeLabel("All albums \u00B7 ${rest.size}" + if (pinned.isEmpty()) "  (long-press an album to pin it)" else "")
            }
        }
        items(rest, key = { it.first().albumId }) { group ->
            val id = group.first().albumId
            MpAlbumTile(group, canPlay, false, { onOpen(id) }, { onPlay(group) }, { onPin(id) }, copies = copiesOf(group))
        }
    }
}

@Composable
private fun MpHomeLabel(text: String) {
    Text(
        text, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 6.dp),
    )
}

/** The name shown for an album: songs whose album isn't known yet (Zemer's "Other songs") are the artist's singles. */
internal fun albumTileName(album: String): String {
    val a = album.trim()
    return when {
        a.isEmpty() -> "Unknown album"
        a.equals(ZemerNames.OTHER, ignoreCase = true) -> "Singles"
        else -> a
    }
}

/** Where an album's songs are: Zemer, a network share, or this tablet. */
internal fun albumTileSource(first: MusicPlayer.Track): String = when {
    first.isZemer -> "Zemer"
    first.isNetwork -> "Network"
    else -> "Tablet"
}

/**
 * One album tile. Long-press: Pin to top / Unpin, Play, Play next and Add to queue (the whole album, in its own order; not for
 * Zemer albums), and (in Continue listening, when [onForget] is given) Remove from it.
 * [copies] above 1: the album is also in other places ("Tablet +1"); the copy shown is the one that plays.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MpAlbumTile(
    tracks: List<MusicPlayer.Track>,
    canPlay: Boolean,
    pinned: Boolean,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    onPin: () -> Unit,
    onForget: (() -> Unit)? = null,
    copies: Int = 1,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val first = tracks.first()
    // The album artist ("Various Artists" for a compilation), like the Albums list; else up to two of its songs' artists.
    val artist = remember(tracks) { albumArtistLine(tracks) }
    val source = albumTileSource(first) + if (copies > 1) " +${copies - 1}" else ""
    val canQueue = canPlay && MusicPlayer.canEnqueueAny(tracks)
    var menu by remember { mutableStateOf(false) }
    Box(modifier) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).combinedClickable(
                onClick = onOpen,
                onLongClick = { menu = true },
                onLongClickLabel = "More",
            )
        ) {
            // The cover is as wide as the tile and square.
            BoxWithConstraints(Modifier.fillMaxWidth()) { MpArt(first, maxWidth) }
            Spacer(Modifier.height(6.dp))
            Text(
                Bidi.ltrLine(albumTileName(first.album)), color = cs.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Text(
                Bidi.ltrLine(artist.ifBlank { source }), color = cs.onSurfaceVariant, fontSize = 12.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    (if (pinned) "\uD83D\uDCCC " else "") + source + " \u00B7 " + tracks.size + if (tracks.size == 1) " track" else " tracks",
                    color = cs.onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onPlay, enabled = canPlay) { Text("Play") }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(if (pinned) "Unpin" else "Pin to top") },
                onClick = {
                    menu = false
                    onPin()
                },
            )
            DropdownMenuItem(
                text = { Text("Play") },
                enabled = canPlay,
                onClick = {
                    menu = false
                    onPlay()
                },
            )
            if (canQueue) {
                DropdownMenuItem(
                    text = { Text("Play next") },
                    onClick = {
                        menu = false
                        MusicPlayer.enqueueAll(tracks, next = true)
                    },
                )
                DropdownMenuItem(
                    text = { Text("Add to queue") },
                    onClick = {
                        menu = false
                        MusicPlayer.enqueueAll(tracks, next = false)
                    },
                )
            }
            if (onForget != null) {
                DropdownMenuItem(
                    text = { Text("Remove from Continue listening") },
                    onClick = {
                        menu = false
                        onForget()
                    },
                )
            }
        }
    }
}
