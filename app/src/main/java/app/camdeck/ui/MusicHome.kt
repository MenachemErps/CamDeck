package app.camdeck.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.music.MusicPlayer
import app.camdeck.zemer.ZemerNames

/**
 * The first page of the music library: every album from every source (this tablet, the network shares and Zemer) as one scrolling grid
 * of cover tiles. [albums] is one list of songs per album, already in album order and sorted by album name. Tap a tile to open the
 * album and pick a song; the Play button on a tile plays the album from its first song.
 */
@Composable
internal fun MpAlbumHome(
    albums: List<List<MusicPlayer.Track>>,
    canPlay: Boolean,
    modifier: Modifier,
    onOpen: (Long) -> Unit,
    onPlay: (List<MusicPlayer.Track>) -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(150.dp),
        modifier = modifier,
        contentPadding = PaddingValues(4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(albums, key = { it.first().albumId }) { group ->
            MpAlbumTile(group, canPlay, { onOpen(group.first().albumId) }, { onPlay(group) })
        }
    }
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

@Composable
private fun MpAlbumTile(tracks: List<MusicPlayer.Track>, canPlay: Boolean, onOpen: () -> Unit, onPlay: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val first = tracks.first()
    val artist = tracks.map { it.artist }.filter { it.isNotBlank() }.distinct().take(2).joinToString(", ")
    val source = albumTileSource(first)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { onOpen() }) {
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
                source + " \u00B7 " + tracks.size + if (tracks.size == 1) " track" else " tracks",
                color = cs.onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onPlay, enabled = canPlay) { Text("Play") }
        }
    }
}
