@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.music.MusicPlayer
import app.camdeck.music.ShabbosGuard
import app.camdeck.zemer.ZemerArt
import app.camdeck.zemer.ZemerArtist
import app.camdeck.zemer.ZemerItem
import app.camdeck.zemer.ZemerLock
import app.camdeck.zemer.ZemerPrefs
import app.camdeck.zemer.ZemerRemote
import app.camdeck.zemer.ZemerState
import kotlinx.coroutines.delay

private class ZemerNode(val id: String, val title: String, val pic: String)

private sealed interface ZemerLoad {
    data object Loading : ZemerLoad
    class Ok(val items: List<ZemerItem>) : ZemerLoad
    class Fail(val message: String) : ZemerLoad
}

private val ZEMER_TABS = listOf("Artists" to ZemerRemote.ARTISTS, "Albums" to ZemerRemote.ALBUMS, "Playlists" to ZemerRemote.PLAYLISTS)

/** "artist/UC123" is an artist's own page; "artist/UC123/songid" is one of its tracks. */
private fun isArtistFolder(id: String): Boolean = id.startsWith(ZemerRemote.ARTISTS + "/") && id.count { it == '/' } == 1

/**
 * The Zemer tab of the music player. The artists you approved are already in the Library like any other music, with no PIN. This
 * tab is the rest of Zemer, behind the Zemer PIN (separate from the Settings PIN): Artists, Albums and Playlists, with an Approve
 * button on each artist to move them into the Library. Whatever plays goes through the music player, so its buttons, progress
 * and now-playing show it.
 * It locks again when the music player is closed or after a few minutes without a touch.
 */
@Composable
fun ZemerBrowser(modifier: Modifier) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    remember { ZemerPrefs.load(); true }
    val cfg by ZemerPrefs.config.collectAsState()
    val st by ZemerRemote.state.collectAsState()
    val unlocked by ZemerLock.unlocked.collectAsState()
    val shabbos by produceState<ShabbosGuard.Window?>(null) {
        while (true) {
            value = ShabbosGuard.blockedNow()
            delay(10_000)
        }
    }
    var askPin by remember { mutableStateOf(false) }
    var tab by remember { mutableIntStateOf(0) }
    var stack by remember { mutableStateOf(listOf<ZemerNode>()) }
    var retry by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }
    LaunchedEffect(unlocked) {
        stack = emptyList()
        tab = 0
    }
    val canPlay = shabbos == null && st.link == ZemerRemote.Link.CONNECTED
    fun act(result: String?) { message = result.orEmpty() }

    Column(modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                Text("Zemer", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (unlocked) "Unlocked: all of Zemer. Locks again after ${cfg.relockMinutes} minutes without a touch, or when you close the player."
                    else "Your approved artists are in the Library like any other music. The rest of Zemer needs the Zemer PIN.",
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
                )
            }
            if (cfg.enabled) {
                if (unlocked) {
                    FilledTonalButton(onClick = { ZemerLock.lock(); ZemerRemote.enforce() }) { Text("Lock") }
                } else {
                    OutlinedButton(onClick = {
                        if (cfg.hasPin) askPin = true else message = "Set a Zemer PIN first: Settings \u2192 Music \u2192 Zemer."
                    }) { Text("Unlock") }
                }
            }
        }
        shabbos?.let { w ->
            Surface(shape = MaterialTheme.shapes.large, color = cs.errorContainer, contentColor = cs.onErrorContainer, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Text(
                    "\uD83D\uDD6F\uFE0F Music is locked for Shabbos / Yom Tov until ${ZemerRemote.whenText(w.end)}. Nothing here plays until then.",
                    Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium
                )
            }
        }
        if (message.isNotBlank()) Text(message, color = Palette.Warn, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
        Spacer(Modifier.height(4.dp))

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                !cfg.enabled || st.link != ZemerRemote.Link.CONNECTED -> ZemerStatusCard(st, cfg.enabled) { ZemerRemote.retry(context) }
                !unlocked -> ZemerLockedInfo(cfg.approved)
                else -> Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ZEMER_TABS.forEachIndexed { i, (label, _) ->
                            FilterChip(selected = tab == i, onClick = { tab = i; stack = emptyList() }, label = { Text(label) })
                        }
                    }
                    val top = stack.lastOrNull()
                    when {
                        top == null -> ZemerFolder(ZEMER_TABS[tab].second, retry, { retry++ }, cfg.approved, canPlay,
                            onOpen = { stack = stack + ZemerNode(it.id, it.title, it.iconUri) }, onResult = ::act)
                        isArtistFolder(top.id) -> {
                            val artist = ZemerArtist(top.id.removePrefix(ZemerRemote.ARTISTS + "/"), top.title, top.pic)
                            val isOk = cfg.approved.any { it.id == artist.id }
                            ZemerArtistPage(artist, isOk, canPlay, retry, { retry++ }, onBack = { stack = stack.dropLast(1) },
                                onToggleApprove = { if (isOk) ZemerPrefs.unapprove(artist.id) else ZemerPrefs.approve(artist) }, onResult = ::act)
                        }
                        else -> Column(Modifier.fillMaxSize()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = { stack = stack.dropLast(1) }) { Text("\u2039 Back") }
                                Text(Bidi.ltrLine(top.title), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            ZemerFolder(top.id, retry, { retry++ }, cfg.approved, canPlay,
                                onOpen = { stack = stack + ZemerNode(it.id, it.title, it.iconUri) }, onResult = ::act)
                        }
                    }
                }
            }
        }
    }
    if (askPin) {
        ReturnWhenIdle(60) { askPin = false }
        ZemerPinDialog(cfg.pinLength, onSuccess = { askPin = false; message = ""; ZemerLock.unlock() }, onDismiss = { askPin = false })
    }
}

// ---------------------------------------------------------------- loading

@Composable
private fun rememberZemerChildren(parent: String, retry: Int): ZemerLoad {
    val st by ZemerRemote.state.collectAsState()
    val connected = st.link == ZemerRemote.Link.CONNECTED
    val v by produceState<ZemerLoad>(ZemerLoad.Loading, parent, retry, connected) {
        if (!connected) {
            value = ZemerLoad.Fail("Not connected to Zemer.")
        } else {
            value = ZemerLoad.Loading
            value = ZemerRemote.children(parent).fold({ ZemerLoad.Ok(it) }, { ZemerLoad.Fail(it.message ?: "Zemer didn't answer.") })
        }
    }
    return v
}

@Composable
private fun ZemerBody(load: ZemerLoad, empty: String, onRetry: () -> Unit, content: @Composable (List<ZemerItem>) -> Unit) {
    when (load) {
        ZemerLoad.Loading -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        is ZemerLoad.Fail -> Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(load.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = onRetry) { Text("Try again") }
        }
        is ZemerLoad.Ok -> if (load.items.isEmpty()) {
            Text(empty, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(12.dp))
        } else {
            content(load.items)
        }
    }
}

// ---------------------------------------------------------------- screens

@Composable
private fun ZemerStatusCard(st: ZemerState, enabled: Boolean, onRetry: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            when {
                !enabled -> "Zemer is switched off. Turn it on in Settings \u2192 Music \u2192 Zemer."
                else -> st.message.ifBlank { "Not connected to Zemer yet." }
            },
            style = MaterialTheme.typography.bodyLarge, color = cs.onSurface
        )
        if (enabled && st.link != ZemerRemote.Link.NOT_INSTALLED) {
            if (st.link == ZemerRemote.Link.CONNECTING) LinearProgressIndicator(Modifier.fillMaxWidth())
            Button(onClick = onRetry) { Text("Retry") }
        }
        if (enabled && st.link == ZemerRemote.Link.NOT_INSTALLED) {
            Text("Install the Zemer app on this tablet, open it once and sign in, then come back.", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun ZemerLockedInfo(approved: List<ZemerArtist>) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            if (approved.isEmpty()) "No artists are approved yet." else "${approved.size} approved ${if (approved.size == 1) "artist" else "artists"} in the Library:",
            style = MaterialTheme.typography.titleSmall
        )
        approved.forEach { Text(Bidi.ltrLine(it.name), style = MaterialTheme.typography.bodyLarge, color = cs.onSurface) }
        Hint(
            "Their songs play without the PIN from the Library (Folders \u2192 Zemer, Artists or Songs). To approve more, tap Unlock, open " +
                "Artists and press Approve next to each one. A song with a guest artist you haven't approved is not listed."
        )
    }
}

/** The folder [parent]: artists, albums, playlists, or what is inside one. A folder opens; a track plays through the music player. */
@Composable
private fun ZemerFolder(
    parent: String, retry: Int, onRetry: () -> Unit, approved: List<ZemerArtist>, canPlay: Boolean,
    onOpen: (ZemerItem) -> Unit, onResult: (String?) -> Unit,
) {
    val load = rememberZemerChildren(parent, retry)
    ZemerBody(load, "Nothing here. Open the Zemer app once so it can sync, then try again.", onRetry) { items ->
        LazyColumn(Modifier.fillMaxSize()) {
            items(items) { it0 ->
                val artistId = if (isArtistFolder(it0.id)) it0.id.removePrefix(ZemerRemote.ARTISTS + "/") else null
                val isOk = artistId != null && approved.any { a -> a.id == artistId }
                ZemerRow(
                    it0.title, it0.subtitle, it0.iconUri, enabled = it0.browsable || canPlay,
                    onClick = { if (it0.browsable && !it0.playable) onOpen(it0) else onResult(MusicPlayer.playZemerMedia(it0.id)) },
                    trailing = if (artistId != null) ({
                        FilterChip(
                            selected = isOk,
                            onClick = { if (isOk) ZemerPrefs.unapprove(artistId) else ZemerPrefs.approve(ZemerArtist(artistId, it0.title, it0.iconUri)) },
                            label = { Text(if (isOk) "Approved" else "Approve") }
                        )
                    }) else null
                )
            }
        }
    }
}

/** One artist's page, with an Approve button: everything the artist has in Zemer (the PIN is in). */
@Composable
private fun ZemerArtistPage(
    artist: ZemerArtist, isApprovedArtist: Boolean, canPlay: Boolean,
    retry: Int, onRetry: () -> Unit, onBack: () -> Unit, onToggleApprove: () -> Unit, onResult: (String?) -> Unit,
) {
    val load = rememberZemerChildren(ZemerRemote.ARTISTS + "/" + artist.id, retry)
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("\u2039 Back") }
            Text(Bidi.ltrLine(artist.name), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            FilterChip(selected = isApprovedArtist, onClick = onToggleApprove, label = { Text(if (isApprovedArtist) "Approved" else "Approve") })
        }
        ZemerBody(load, "No songs found for this artist yet. Open the Zemer app once so it can sync, then try again.", onRetry) { all ->
            val songs = all.filter { it.playable }
            if (songs.isEmpty()) {
                Text("No songs here.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(12.dp))
            } else {
                Column(Modifier.fillMaxSize()) {
                    Button(onClick = { onResult(MusicPlayer.playZemerMedia(songs.first().id)) }, enabled = canPlay, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                        Text("Play all")
                    }
                    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                        items(songs) { s -> ZemerRow(s.title, s.subtitle, s.iconUri, enabled = canPlay, onClick = { onResult(MusicPlayer.playZemerMedia(s.id)) }) }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- pieces

@Composable
private fun ZemerRow(title: String, subtitle: String, pic: String, enabled: Boolean = true, onClick: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ZemerPic(pic, 52.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(Bidi.ltrLine(title), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            if (subtitle.isNotBlank()) Text(Bidi.ltrLine(subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke()
    }
}

@Composable
private fun ZemerPic(uri: String, size: Dp) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val px = with(LocalDensity.current) { size.roundToPx() }.coerceIn(48, 400)
    val bmp by produceState<Bitmap?>(null, uri, px) { value = ZemerArt.load(context, uri, px) }
    Box(Modifier.size(size).clip(RoundedCornerShape(12.dp)).background(cs.primaryContainer), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text("\u266A", color = cs.onPrimaryContainer, fontSize = 22.sp)
    }
}
