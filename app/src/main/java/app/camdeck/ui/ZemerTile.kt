package app.camdeck.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.camdeck.music.ShabbosGuard
import app.camdeck.zemer.ZemerPrefs
import app.camdeck.zemer.ZemerRemote
import kotlinx.coroutines.delay

/** The home-screen tile for Zemer: what is playing, a play/pause button, and a tap to open the Zemer screen (approved artists, or everything behind the PIN). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZemerTile(modifier: Modifier) {
    val context = LocalContext.current
    remember { ZemerPrefs.load(); true }
    val cfg by ZemerPrefs.config.collectAsState()
    val st by ZemerRemote.state.collectAsState()
    val shabbos by produceState<ShabbosGuard.Window?>(null) {
        while (true) {
            value = ShabbosGuard.blockedNow()
            delay(15_000)
        }
    }
    var open by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    LaunchedEffect(cfg.enabled) {
        while (true) {
            ZemerRemote.ensureConnected(context)
            delay(15_000)
        }
    }
    val cs = MaterialTheme.colorScheme
    val line = when {
        !cfg.enabled -> "Switched off. Settings \u2192 Music \u2192 Zemer."
        st.link != ZemerRemote.Link.CONNECTED -> st.message.ifBlank { "Connecting\u2026" }
        shabbos != null -> "\uD83D\uDD6F\uFE0F Locked until " + ZemerRemote.whenText(shabbos!!.end)
        note.isNotBlank() -> note
        st.notice.isNotBlank() -> st.notice
        st.title.isNotBlank() -> st.title + if (st.artist.isNotBlank()) " \u00B7 " + st.artist else ""
        else -> "Tap to pick music"
    }
    PanelCard(modifier.clickable(onClickLabel = "Open Zemer") { open = true }, padding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Zemer", color = cs.onSurface, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    Bidi.ltrLine(line), color = if (shabbos != null || st.notice.isNotBlank() || note.isNotBlank()) Palette.Warn else Palette.TextDim,
                    style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp)
                )
            }
            if (cfg.enabled && st.link == ZemerRemote.Link.CONNECTED && st.title.isNotBlank()) {
                FilledIconButton(onClick = { note = ZemerRemote.toggle().orEmpty() }, enabled = shabbos == null || st.playing, modifier = Modifier.size(44.dp)) {
                    ZemerGlyph(if (st.playing) ZemerGlyphKind.PAUSE else ZemerGlyphKind.PLAY, LocalContentColor.current, Modifier.size(22.dp))
                }
            }
        }
    }
    if (open) ZemerDialog { open = false }
}
