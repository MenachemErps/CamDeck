package app.camdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.music.MusicPlayer

/** One subfolder in the music browser. */
data class MusicFolder(val name: String, val path: String, val tracks: Int)

/** What a folder holds: its subfolders (with how many tracks are inside each) and its own tracks. */
data class FolderView(val folders: List<MusicFolder>, val tracks: List<MusicPlayer.Track>)

fun pathSegments(path: String): List<String> = path.split('/').filter { it.isNotEmpty() }

private fun startsWithPath(folder: List<String>, segs: List<String>): Boolean {
    if (folder.size < segs.size) return false
    for (i in segs.indices) if (folder[i] != segs[i]) return false
    return true
}

/** Contents of [path] ("" = the top: "This tablet" and each network share). */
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
        .sortedWith(compareBy<MusicFolder> { it.name.startsWith("\uD83C\uDF10") }.thenBy { it.name.lowercase() })
    return FolderView(folders, here.sortedBy { it.title.lowercase() })
}

/** Every track in [path] and all folders below it, folder by folder, for "Play folder". */
fun tracksUnder(lib: List<MusicPlayer.Track>, path: String): List<MusicPlayer.Track> {
    val segs = pathSegments(path)
    return lib.filter { startsWithPath(pathSegments(it.folder.ifBlank { MusicPlayer.TABLET_ROOT }), segs) }
        .sortedWith(compareBy<MusicPlayer.Track> { it.folder.lowercase() }.thenBy { it.title.lowercase() })
}

/** "Music › This tablet › Nigunim": every part can be tapped to jump back to it. */
@Composable
fun MusicBreadcrumb(path: String, onGo: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val segs = pathSegments(path)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Crumb("\uD83C\uDFB5 All music", segs.isEmpty()) { onGo("") }
        segs.forEachIndexed { i, s ->
            Text(" \u203A ", color = cs.onSurfaceVariant, fontSize = 15.sp)
            Crumb(s, i == segs.lastIndex) { onGo(segs.take(i + 1).joinToString("/")) }
        }
    }
}

@Composable
private fun Crumb(label: String, current: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Text(
        Bidi.ltrLine(label), color = if (current) cs.onSurface else cs.primary, fontSize = 15.sp,
        fontWeight = if (current) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = !current) { onClick() }
            .padding(horizontal = 6.dp, vertical = 6.dp)
    )
}

@Composable
fun MusicFolderRow(f: MusicFolder, onOpen: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val network = f.name.startsWith("\uD83C\uDF10")
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onOpen() }
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(cs.secondaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Text(if (network) "\uD83C\uDF10" else if (f.name == MusicPlayer.TABLET_ROOT) "\uD83D\uDCF1" else "\uD83D\uDCC1", fontSize = 22.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                Bidi.ltrLine(f.name.removePrefix("\uD83C\uDF10 ")), color = cs.onSurface, fontSize = 16.sp,
                fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text("${f.tracks} ${if (f.tracks == 1) "track" else "tracks"}", color = cs.onSurfaceVariant, fontSize = 12.sp)
        }
        Text("\u203A", color = cs.onSurfaceVariant, fontSize = 26.sp, modifier = Modifier.padding(horizontal = 8.dp))
    }
}

/** "↑ Up" row at the top of a folder. */
@Composable
fun MusicUpRow(onUp: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onUp() }.padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Text("\u2191", color = cs.primary, fontSize = 24.sp) }
        Text("Up one folder", color = cs.primary, fontSize = 15.sp, modifier = Modifier.alpha(0.9f))
    }
}
