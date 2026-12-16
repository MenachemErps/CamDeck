package app.camdeck.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.camdeck.music.MusicPlayer

/** One subfolder in the music browser: its name, full path, the songs anywhere inside it, and how many folders are directly in it. */
data class MusicFolder(val name: String, val path: String, val tracks: Int, val subfolders: Int = 0)

/** What a folder holds: its subfolders and its own tracks. */
data class FolderView(val folders: List<MusicFolder>, val tracks: List<MusicPlayer.Track>)

// Keep the marker in stored paths and sorting; remove it only when displaying a name.
private const val NETWORK_MARKER = "\uD83C\uDF10"
private fun displayFolder(name: String): String = name.removePrefix("$NETWORK_MARKER ")

fun pathSegments(path: String): List<String> = path.split('/').filter { it.isNotEmpty() }

private fun startsWithPath(folder: List<String>, segs: List<String>): Boolean {
    if (folder.size < segs.size) return false
    for (i in segs.indices) if (folder[i] != segs[i]) return false
    return true
}

/**
 * Compares names the way people read them, as good music players and file managers do: "Track 2" comes before
 * "Track 10", "Disc 1" before "Disc 2", and upper or lower case doesn't matter.
 */
object NaturalOrder : Comparator<String> {
    private fun isDigit(c: Char) = c in '0'..'9'

    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (isDigit(ca) && isDigit(cb)) {
                var ei = i
                while (ei < a.length && isDigit(a[ei])) ei++
                var ej = j
                while (ej < b.length && isDigit(b[ej])) ej++
                val na = a.substring(i, ei).trimStart('0')
                val nb = b.substring(j, ej).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val c = na.compareTo(nb)
                if (c != 0) return c
                i = ei
                j = ej
            } else {
                val c = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (c != 0) return c
                i++
                j++
            }
        }
        return (a.length - i) - (b.length - j)
    }
}

/** "1-03 Name.flac" (disc 1, track 3), "03 - Name.mp3", "03. Name", "03_Name", "03 Name". A year like "1999 - x" is not a track. */
private val FILE_NO = Regex("^(?:(\\d{1,2})[-.](\\d{1,3})(?=[\\s._)\\-])|(\\d{1,3})(?=[\\s._)\\-]))")

/** Titles taken from a file name with no tags: "01 - Name", "01. Name", "01_Name" (a title like "7 Nights" is left alone). */
private val TITLE_NO = Regex("^(\\d{1,3})\\s*[-._)]")

/**
 * The name of a song's file as it is on disk ("03 - Name.mp3"), as a PC shows it. Tablet songs: the name Android's media library
 * gives; network songs: the last part of the address. Zemer songs have no file the app can see, so their title.
 */
fun fileNameOf(t: MusicPlayer.Track): String = when {
    t.file.isNotBlank() -> t.file
    t.isNetwork -> Uri.decode(t.remote.substringAfterLast('/'))
    else -> t.title
}

/**
 * The number in a track's file name or untagged title, as disc times 1000 plus track (so discs stay in order), or 0.
 * Zemer songs never use it (they have their own album order).
 */
fun nameTrackNo(t: MusicPlayer.Track): Int {
    if (t.isZemer) return 0
    if (t.isNetwork || t.file.isNotBlank()) {
        val name = fileNameOf(t)
        FILE_NO.find(name)?.let { m ->
            val disc = m.groupValues[1].toIntOrNull()
            val inDisc = m.groupValues[2].toIntOrNull()
            if (disc != null && inDisc != null && disc > 0 && inDisc > 0) return disc * 1000 + inDisc
            m.groupValues[3].toIntOrNull()?.let { if (it > 0) return it }
        }
    }
    TITLE_NO.find(t.title)?.groupValues?.get(1)?.toIntOrNull()?.let { if (it > 0) return it }
    return 0
}

/**
 * A song's place on its album: the album's own number (Zemer albums, and tags where known), else the number in its file
 * name or title, else none (ordered by title, in natural order).
 */
fun trackOrder(t: MusicPlayer.Track): Int = when {
    t.trackNo > 0 -> t.trackNo
    else -> nameTrackNo(t).let { if (it > 0) it else Int.MAX_VALUE }
}

/** Songs in album order, then by title in natural order. The order of each song is worked out once (not on every comparison). */
fun albumSorted(tracks: List<MusicPlayer.Track>, byFolderFirst: Boolean = false): List<MusicPlayer.Track> {
    val keyed = tracks.map { Triple(it, trackOrder(it), it.title) }
    val cmp = compareBy<Triple<MusicPlayer.Track, Int, String>> { 0 }
        .let { base -> if (byFolderFirst) base.thenComparator { a, b -> NaturalOrder.compare(a.first.folder, b.first.folder) } else base }
        .thenBy { it.second }
        .thenComparator { a, b -> NaturalOrder.compare(a.third, b.third) }
    return keyed.sortedWith(cmp).map { it.first }
}

/**
 * Songs the way a PC lists files: by file name in natural order ("2" before "10"). Zemer songs, which have no files, keep their
 * album order.
 */
fun fileSorted(tracks: List<MusicPlayer.Track>, byFolderFirst: Boolean = false): List<MusicPlayer.Track> {
    val keyed = tracks.map { Triple(it, if (it.isZemer) trackOrder(it) else 0, fileNameOf(it)) }
    val cmp = compareBy<Triple<MusicPlayer.Track, Int, String>> { 0 }
        .let { base -> if (byFolderFirst) base.thenComparator { a, b -> NaturalOrder.compare(a.first.folder, b.first.folder) } else base }
        .thenBy { it.second }
        .thenComparator { a, b -> NaturalOrder.compare(a.third, b.third) }
    return keyed.sortedWith(cmp).map { it.first }
}

/**
 * One folder of the tree: its subfolders (folders first, in natural order, like a PC) and its own songs, by file name ([byFile]) or
 * in track-number order.
 */
fun folderView(lib: List<MusicPlayer.Track>, path: String, byFile: Boolean = true): FolderView {
    val segs = pathSegments(path)
    val sub = LinkedHashMap<String, Int>()
    // Per subfolder: the names of the folders directly inside it.
    val inner = HashMap<String, HashSet<String>>()
    val here = ArrayList<MusicPlayer.Track>()
    for (t in lib) {
        val fs = pathSegments(t.folder.ifBlank { MusicPlayer.TABLET_ROOT })
        if (!startsWithPath(fs, segs)) continue
        if (fs.size == segs.size) here += t
        else {
            val n = fs[segs.size]
            sub[n] = (sub[n] ?: 0) + 1
            if (fs.size > segs.size + 1) inner.getOrPut(n) { HashSet() }.add(fs[segs.size + 1])
        }
    }
    val folders = sub.map { (n, c) -> MusicFolder(n, (segs + n).joinToString("/"), c, inner[n]?.size ?: 0) }
        .sortedWith(compareBy<MusicFolder> { it.name.startsWith(NETWORK_MARKER) }.thenComparator { a, b -> NaturalOrder.compare(a.name, b.name) })
    return FolderView(folders, if (byFile) fileSorted(here) else albumSorted(here))
}

/** Every song in a folder and the folders below it, folder by folder, each folder by file name ([byFile]) or track order. */
fun tracksUnder(lib: List<MusicPlayer.Track>, path: String, byFile: Boolean = false): List<MusicPlayer.Track> {
    val segs = pathSegments(path)
    val under = lib.filter { startsWithPath(pathSegments(it.folder.ifBlank { MusicPlayer.TABLET_ROOT }), segs) }
    return if (byFile) fileSorted(under, byFolderFirst = true) else albumSorted(under, byFolderFirst = true)
}

@Composable
fun MusicBreadcrumb(path: String, onGo: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val segs = pathSegments(path)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        Crumb("All music", segs.isEmpty()) { onGo("") }
        segs.forEachIndexed { i, segment ->
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
            Crumb(displayFolder(segment), i == segs.lastIndex) { onGo(segs.take(i + 1).joinToString("/")) }
        }
    }
}

@Composable
private fun Crumb(label: String, current: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val interaction = if (current) Modifier.background(colors.secondaryContainer) else Modifier.clickable(role = Role.Button, onClick = onClick)
    Box(Modifier.clip(shape).then(interaction).heightIn(min = 48.dp).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        Text(Bidi.ltrLine(label), color = if (current) colors.onSecondaryContainer else colors.primary,
            style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/** "2 folders \u00B7 14 songs": what is inside a folder, as a file manager shows it. */
internal fun folderContents(f: MusicFolder): String {
    val parts = ArrayList<String>()
    if (f.subfolders > 0) parts += "${f.subfolders} " + if (f.subfolders == 1) "folder" else "folders"
    parts += "${f.tracks} " + if (f.tracks == 1) "song" else "songs"
    return parts.joinToString(" \u00B7 ")
}

/**
 * A folder row, like a PC's file manager: a folder icon (the places at the top keep their own: a house for This tablet, a globe for
 * a network share), the folder's name, and what is inside it. Material 3 pass (Dec 16): the folder is a Material Symbol in the
 * theme's colours (it was an emoji), and a share has the globe (it had the Share icon, which means "send to").
 */
@Composable
fun MusicFolderRow(f: MusicFolder, onOpen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    val icon = when {
        f.path.contains('/') -> MusicIcons.Folder
        f.name.startsWith(NETWORK_MARKER) -> MusicIcons.Public
        f.name == MusicPlayer.TABLET_ROOT -> Icons.Filled.Home
        else -> MusicIcons.Folder
    }
    Row(Modifier.fillMaxWidth().clip(shape).clickable(role = Role.Button, onClickLabel = "Open folder", onClick = onOpen)
        .padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(shape).background(colors.secondaryContainer), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(22.dp), tint = colors.onSecondaryContainer)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(Bidi.ltrLine(displayFolder(f.name)), color = colors.onSurface, style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(folderContents(f), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.padding(horizontal = 8.dp).size(24.dp), tint = colors.onSurfaceVariant)
    }
}

@Composable
fun MusicUpRow(onUp: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(role = Role.Button, onClick = onUp)
        .heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.KeyboardArrowUp, null, tint = colors.primary)
        }
        Text("Up one folder", color = colors.primary, style = MaterialTheme.typography.labelLarge)
    }
}
