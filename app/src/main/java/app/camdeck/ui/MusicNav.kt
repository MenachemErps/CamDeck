package app.camdeck.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.camdeck.AppState
import app.camdeck.music.MusicPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * "Go to album / artist / folder" requests from outside the Library tab (the now-playing pane of the big player), like the
 * now-playing menu of other music players.
 *
 * The Library keeps its own navigation state (mode, open artist, open album, folder path) inside its composable, so other screens
 * don't reach into it: they post a [Request] here, the big player switches to the Library tab when one is pending, and the Library
 * applies it and calls [consume]. A request is consumed once; asking for the same place twice in a row works because requests are
 * compared by identity, not by value.
 */
internal object MusicNav {
    sealed interface Target {
        data class Album(val albumId: Long) : Target

        /** An artist as the Artists view lists it: by the album's album artist, else [artist] (see [ArtistGroups]). */
        data class Artist(val albumId: Long, val artist: String) : Target

        data class Folder(val path: String) : Target
    }

    class Request(val target: Target)

    private val pending = MutableStateFlow<Request?>(null)
    val request: StateFlow<Request?> = pending.asStateFlow()

    fun go(target: Target) {
        pending.value = Request(target)
    }

    /** Called by the Library once it has opened the place; a newer request is left alone. */
    fun consume(r: Request) {
        pending.compareAndSet(r, null)
    }

    /** Where Go to album / artist / folder lead for [t]; null when there is no such place (a Zemer song with no album or folder). */
    fun albumOf(t: MusicPlayer.Track): Target? = if (t.albumId != ArtistGroups.NO_ALBUM) Target.Album(t.albumId) else null

    fun artistOf(t: MusicPlayer.Track): Target = Target.Artist(t.albumId, t.artist)

    fun folderOf(t: MusicPlayer.Track): Target? =
        if (t.folder.isNotBlank() || !t.isZemer) Target.Folder(t.folder.ifBlank { MusicPlayer.TABLET_ROOT }) else null
}

/**
 * "Go to: Album \u00B7 Artist \u00B7 Folder" under the song in the now-playing pane. [center] in the big (landscape) pane.
 * Material 3 pass (Dec 16): the links keep the 48 dp touch area of a text button (they were squeezed to 32 dp).
 */
@Composable
internal fun MpGoToLinks(t: MusicPlayer.Track, center: Boolean, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val album = MusicNav.albumOf(t)
    val folder = MusicNav.folderOf(t)
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = if (center) Arrangement.Center else Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Go to", color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
        MpGoLink("Album", album)
        MpGoLink("Artist", MusicNav.artistOf(t))
        MpGoLink("Folder", folder)
    }
}

@Composable
private fun MpGoLink(label: String, target: MusicNav.Target?) {
    TextButton(
        onClick = { if (target != null) { AppState.touch(); MusicNav.go(target) } },
        enabled = target != null,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
    ) { Text(label, style = MaterialTheme.typography.labelLarge) }
}
