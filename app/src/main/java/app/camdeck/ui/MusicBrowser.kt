package app.camdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Share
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

/** One subfolder in the music browser. */
data class MusicFolder(val name: String, val path: String, val tracks: Int)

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

/** A song's place on its album when it has one (Zemer albums); everything else has none and is ordered by title. */
fun trackOrder(t: MusicPlayer.Track): Int = if (t.trackNo > 0) t.trackNo else Int.MAX_VALUE

fun folderView(lib: List<MusicPlayer.Track>, path: String): FolderView {
    val segs = pathSegments(path)
    val sub = LinkedHashMap<String, Int>()
    val here = ArrayList<MusicPlayer.Track>()
    for (t in lib) {
        val fs = pathSegments(t.folder.ifBlank { MusicPlayer.TABLET_ROOT })
        if (!startsWithPath(fs, segs)) continue
        if (fs.size == segs.size) here += t
        else {
            val n = fs[segs.size]
            sub[n] = (sub[n] ?: 0) + 1
        }
    }
    val folders = sub.map { (n, c) -> MusicFolder(n, (segs + n).joinToString("/"), c) }
        .sortedWith(compareBy<MusicFolder> { it.name.startsWith(NETWORK_MARKER) }.thenBy { it.name.lowercase() })
    return FolderView(folders, here.sortedWith(compareBy<MusicPlayer.Track> { trackOrder(it) }.thenBy { it.title.lowercase() }))
}

fun tracksUnder(lib: List<MusicPlayer.Track>, path: String): List<MusicPlayer.Track> {
    val segs = pathSegments(path)
    return lib.filter { startsWithPath(pathSegments(it.folder.ifBlank { MusicPlayer.TABLET_ROOT }), segs) }
        .sortedWith(compareBy<MusicPlayer.Track> { it.folder.lowercase() }.thenBy { trackOrder(it) }.thenBy { it.title.lowercase() })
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

@Composable
fun MusicFolderRow(f: MusicFolder, onOpen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    val icon = when {
        f.name.startsWith(NETWORK_MARKER) -> Icons.Filled.Share
        f.name == MusicPlayer.TABLET_ROOT -> Icons.Filled.Home
        else -> Icons.Filled.List
    }
    Row(Modifier.fillMaxWidth().clip(shape).clickable(role = Role.Button, onClickLabel = "Open folder", onClick = onOpen)
        .padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(shape).background(colors.secondaryContainer), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(22.dp), tint = colors.onSecondaryContainer)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(Bidi.ltrLine(displayFolder(f.name)), color = colors.onSurface, style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${f.tracks} ${if (f.tracks == 1) "track" else "tracks"}", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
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
