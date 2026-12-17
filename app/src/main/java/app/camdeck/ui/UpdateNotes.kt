package app.camdeck.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * "What's new" for an available update: the release's list of changes (one per line, written by the build from the
 * merged changes since the previous release). Shows the first few with a "Show all" button. Nothing when the release has
 * no list (older releases just say "Automated build.").
 * Dec 16: the heading and the lines use the theme's type roles (they were fixed 15 and 13 sp). Each line is cut after two lines with an
 * ellipsis: the lines are commit titles, and some are a full sentence or two, which made the list a wall of text.
 */
@Composable
fun ReleaseNotes(notes: String) {
    val lines = remember(notes) { releaseNoteLines(notes) }
    if (lines.isEmpty()) return
    var all by remember(notes) { mutableStateOf(false) }
    val shown = if (all) lines else lines.take(FIRST)
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text("What's new", color = Palette.Text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        shown.forEach {
            Text("\u2022 " + it, color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (lines.size > FIRST) TextButton(onClick = { all = !all }) { Text(if (all) "Show less" else "Show all ${lines.size}") }
    }
}

private const val FIRST = 8

/** Markdown list lines to plain items; headings and blank lines dropped. */
internal fun releaseNoteLines(notes: String): List<String> =
    notes.lines().map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .map { it.removePrefix("- ").removePrefix("* ").trim() }
        .filter { it.isNotEmpty() }
