package app.camdeck.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.camdeck.music.MusicPlayer

/**
 * The "All folders" view of the Folders tab, like the flat folder list of Musicolet and Poweramp: every folder that holds songs
 * (on the tablet, on each network share, in Zemer), grouped under its source, each with its own songs in album order. This shows the
 * music the way it is organised on disk even when the files' tags are missing or wrong, which the Albums view can't.
 *
 * Pure Kotlin, so it is unit-tested (FolderIndexTest).
 */
internal object FolderIndex {
    /** Shown between the parent folders of a folder ("Artist \u203A Year"). */
    const val SEP = " \u203A "

    /** One folder: its full [path], its own [name], the folders between its source and it ([parent], may be empty), and its songs. */
    data class Folder<T>(val path: String, val name: String, val parent: String, val tracks: List<T>)

    /** A source (the first part of the path: this tablet, a network share, Zemer) and its folders in natural path order. */
    data class Section<T>(val root: String, val folders: List<Folder<T>>)

    /**
     * [items] by folder. [folderOf] is a song's folder path ("/"-separated, starting with its source); songs with no folder are left
     * out. Sections are ordered by [rank] of their songs (lowest first: tablet, then network, then Zemer), then by name. [order] puts
     * one folder's songs in playing order.
     */
    fun <T> sections(
        items: List<T>,
        folderOf: (T) -> String,
        rank: (T) -> Int,
        order: (List<T>) -> List<T>,
    ): List<Section<T>> {
        val byPath = LinkedHashMap<String, MutableList<T>>()
        for (x in items) {
            val segs = folderOf(x).split('/').filter { it.isNotEmpty() }
            if (segs.isEmpty()) continue
            byPath.getOrPut(segs.joinToString("/")) { ArrayList() }.add(x)
        }
        val folders = byPath.map { (p, list) ->
            val segs = p.split('/')
            // The folders between the source (first) and this one (last); none for a source's own top folder.
            Folder(p, segs.last(), segs.drop(1).dropLast(1).joinToString(SEP), order(list))
        }
        return folders.groupBy { it.path.substringBefore('/') }
            .map { (root, fs) -> Section(root, fs.sortedWith { a, b -> NaturalOrder.compare(a.path, b.path) }) }
            .sortedWith(
                compareBy<Section<T>> { s -> s.folders.minOf { f -> f.tracks.minOf { t -> rank(t) } } }
                    .thenComparator { a, b -> NaturalOrder.compare(a.root, b.root) }
            )
    }
}

/**
 * A folder in All folders: its cover, name, track count and where it is. Tap to open it in the folder tree; the play button plays it;
 * the \u22EE menu has Play next and Add to queue for the whole folder. Material 3 pass (Dec 16): laid out like the album rows (a
 * tonal play button and a chevron icon; it had a Play text button and a text arrow), with the theme's type roles and shape.
 */
@Composable
internal fun MpFolderAlbumRow(f: FolderIndex.Folder<MusicPlayer.Track>, canPlay: Boolean, onOpen: () -> Unit, onPlay: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClickLabel = "Open folder") { onOpen() }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MpArt(f.tracks.first(), 56.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                Bidi.ltrLine(f.name), color = cs.onSurface, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            val count = "${f.tracks.size} ${if (f.tracks.size == 1) "track" else "tracks"}"
            Text(
                Bidi.ltrLine(if (f.parent.isBlank()) count else "$count \u00B7 ${f.parent}"),
                color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        FilledTonalIconButton(onClick = onPlay, enabled = canPlay) {
            Icon(MusicIcons.Play, contentDescription = "Play " + f.name)
        }
        MpEnqueueMenu(f.tracks, enabled = canPlay)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.padding(start = 2.dp, end = 4.dp))
    }
}

/** The label above one source in All folders: "<source> \u00B7 N folders". */
internal fun folderSectionLabel(root: String, count: Int): String = "$root \u00B7 $count " + if (count == 1) "folder" else "folders"
