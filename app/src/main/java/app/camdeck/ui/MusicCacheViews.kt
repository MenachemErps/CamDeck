package app.camdeck.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import app.camdeck.data.ExtraPrefs
import app.camdeck.music.MusicCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/** Settings → Music: how much network music is kept on the tablet. */
@Composable
fun MusicCacheSettings() {
    val x = ExtraPrefs.current
    var tick by remember { mutableIntStateOf(0) }
    val used by produceState(0L, tick, x.musicCacheMb) { value = withContext(Dispatchers.IO) { MusicCache.currentSize() } }
    SectionHeader(
        "Network music on the tablet",
        "Tracks from a network share are saved after they play once, and the next track is fetched ahead, " +
            "so the share isn't read again and again."
    )
    SettingsCard {
        SliderRow("Keep up to", x.musicCacheMb, 0..4096, 256, { if (it == 0) "Off" else if (it >= 1024) String.format(Locale.US, "%.2g GB", it / 1024f) else "$it MB" }) { v ->
            ExtraPrefs.update { it.copy(musicCacheMb = v) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "In use: " + String.format(Locale.US, "%.1f MB", used / 1_048_576f),
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { MusicCache.clear(); tick++ }) { Text("Clear") }
        }
        Hint(
            "Never more than a quarter of the tablet's free space. The oldest-played tracks go first. Album covers for " +
                "network music come from the file itself or a cover.jpg / folder.jpg in its folder, and are saved too."
        )
    }
}
