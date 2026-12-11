package app.camdeck.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.music.MusicPlayer

/**
 * The Up next tab: the track playing, then what follows in play order (shuffle included). Tap one to jump to it. Its menu (tablet and
 * network songs) moves it to play next or last ([MusicPlayer.moveInQueue]) or removes it ([MusicPlayer.removeFromQueue]). While Zemer
 * plays it shows Zemer's own queue as it is, without the menu (Zemer's queue can't be edited from here).
 */
@Composable
internal fun MpQueue(modifier: Modifier) {
    val st by MusicPlayer.state.collectAsState()
    val cs = MaterialTheme.colorScheme
    val locked = st.lockUntil != null
    val next = remember(st.current, st.shuffle, st.repeat, st.queueSize, st.queueVersion) { MusicPlayer.upNext(200) }
    val editable = remember(st.current, st.queueVersion) { MusicPlayer.queueEditable }
    Column(modifier) {
        val cur = st.current
        if (cur == null) {
            Text("Nothing is playing. Pick something in the Library tab.", color = cs.onSurfaceVariant, fontSize = 14.sp, modifier = Modifier.padding(8.dp))
            return@Column
        }
        Text("Now playing", color = cs.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp, top = 4.dp))
        MpTrackRow(cur, true, enabled = true, playing = st.playing, menu = false) {}
        Text(
            when {
                next.isNotEmpty() -> "Up next \u00B7 ${next.size}${if (next.size >= 200) "+" else ""} " + if (next.size == 1) "track" else "tracks"
                st.repeat == MusicPlayer.Repeat.ALL -> "Up next: the queue starts again"
                else -> "Nothing after this track"
            },
            color = cs.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp)
        )
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            itemsIndexed(next, key = { i, (qi, _) -> "q${qi}_$i" }) { i, (qi, t) ->
                MpTrackRow(
                    t, false, enabled = !locked, playing = false, menu = false,
                    onRemove = if (editable) ({ MusicPlayer.removeFromQueue(qi) }) else null,
                    // "Move to play next" is pointless for the song that is already next.
                    onMove = if (editable) ({ toNext -> if (!(toNext && i == 0)) MusicPlayer.moveInQueue(qi, toNext) }) else null,
                ) { MusicPlayer.jumpTo(qi) }
            }
        }
    }
}
