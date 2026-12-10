@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.camdeck.AppState
import app.camdeck.data.Prefs
import app.camdeck.music.ShabbosGuard
import app.camdeck.zemer.ZemerArt
import app.camdeck.zemer.ZemerArtist
import app.camdeck.zemer.ZemerItem
import app.camdeck.zemer.ZemerLock
import app.camdeck.zemer.ZemerPrefs
import app.camdeck.zemer.ZemerRemote
import app.camdeck.zemer.ZemerRules
import app.camdeck.zemer.ZemerState
import kotlinx.coroutines.delay

private class ZemerNode(val id: String, val title: String, val pic: String)

private sealed interface ZemerLoad {
    data object Loading : ZemerLoad
    class Ok(val items: List<ZemerItem>) : ZemerLoad
    class Fail(val message: String) : ZemerLoad
}

private val ZEMER_TABS = listOf("Artists" to ZemerRemote.ARTISTS, "Albums" to ZemerRemote.ALBUMS, "Playlists" to ZemerRemote.PLAYLISTS, "Search" to "")

/** "artist/UC123" is an artist's own page; "artist/UC123/songid" is one of its tracks. */
private fun isArtistFolder(id: String): Boolean = id.startsWith(ZemerRemote.ARTISTS + "/") && id.count { it == '/' } == 1

/**
 * Zemer, behind CamDeck's own PIN.
 *  - Locked (the usual state): only the artists you approved, with their songs. No PIN needed.
 *  - Unlocked with the Zemer PIN: everything in Zemer (artists, albums, playlists, search), and Approve buttons to grow the list.
 * It locks again when this screen is closed or after a few minutes without a touch. The PIN is separate from the Settings PIN.
 */
@Composable
fun ZemerDialog(onDismiss: () -> Unit) {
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
    var picked by remember { mutableStateOf<ZemerArtist?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }
    ReturnWhenIdle(Prefs.current.homeReturnSec, minSeconds = 300) { onDismiss() }

    LaunchedEffect(Unit) {
        while (true) {
            ZemerRemote.ensureConnected(context)
            delay(10_000)
        }
    }
    // Closing the screen locks it again. What the PIN holder started keeps playing; anything else is checked at the next track.
    DisposableEffect(Unit) {
        onDispose {
            ZemerLock.lock()
            ZemerRemote.enforce()
        }
    }
    LaunchedEffect(unlocked, cfg.relockMinutes) {
        stack = emptyList()
        picked = null
        tab = 0
        while (unlocked) {
            delay(2_000)
            if (AppState.idleMs() > cfg.relockMinutes * 60_000L) {
                ZemerLock.lock()
                ZemerRemote.enforce()
            }
        }
    }

    val canPlay = shabbos == null && st.link == ZemerRemote.Link.CONNECTED
    fun act(result: String?) { message = result.orEmpty() }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.fillMaxWidth(0.96f).fillMaxHeight(0.94f).trackTouches(),
            shape = MaterialTheme.shapes.extraLarge, color = cs.surface, contentColor = cs.onSurface
        ) {
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(start = 4.dp)) {
                        Text("Zemer", style = MaterialTheme.typography.titleLarge)
                        Text(
                            if (unlocked) "Unlocked: everything in Zemer. Locks again after ${cfg.relockMinutes} minutes without a touch, or when you close this."
                            else "Approved artists only. Anything else needs the Zemer PIN.",
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
                        )
                    }
                    if (unlocked) {
                        FilledTonalButton(onClick = { ZemerLock.lock(); ZemerRemote.enforce() }) { Text("Lock") }
                    } else {
                        OutlinedButton(onClick = {
                            if (cfg.hasPin) askPin = true else message = "Set a Zemer PIN first: Settings \u2192 Music \u2192 Zemer."
                        }) { Text("Unlock") }
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Close") }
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
                    if (st.link != ZemerRemote.Link.CONNECTED) {
                        ZemerStatusCard(st, cfg.enabled) { ZemerRemote.retry(context) }
                    } else if (!unlocked) {
                        val a = picked
                        if (a == null) {
                            ZemerApprovedHome(cfg.approved, cfg.hasPin) { picked = it }
                        } else {
                            ZemerArtistPage(a, cfg.approvedNames, unlocked = false, isApprovedArtist = true, canPlay = canPlay, retry = retry, onRetry = { retry++ },
                                onBack = { picked = null }, onToggleApprove = {}, onResult = ::act)
                        }
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ZEMER_TABS.forEachIndexed { i, (label, _) ->
                                    FilterChip(selected = tab == i, onClick = { tab = i; stack = emptyList() }, label = { Text(label) })
                                }
                            }
                            val top = stack.lastOrNull()
                            when {
                                tab == 3 -> ZemerSearch(canPlay, onResult = ::act)
                                top == null -> ZemerFolder(ZEMER_TABS[tab].second, retry, { retry++ }, cfg.approved, canPlay,
                                    onOpen = { stack = stack + ZemerNode(it.id, it.title, it.iconUri) }, onResult = ::act)
                                isArtistFolder(top.id) -> {
                                    val artist = ZemerArtist(top.id.removePrefix(ZemerRemote.ARTISTS + "/"), top.title, top.pic)
                                    val isOk = cfg.approved.any { it.id == artist.id }
                                    ZemerArtistPage(artist, cfg.approvedNames, unlocked = true, isApprovedArtist = isOk, canPlay = canPlay, retry = retry, onRetry = { retry++ },
                                        onBack = { stack = stack.dropLast(1) },
                                        onToggleApprove = { if (isOk) ZemerPrefs.unapprove(artist.id) else ZemerPrefs.approve(artist) },
                                        onResult = ::act)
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
                Spacer(Modifier.height(8.dp))
                ZemerNowPlaying(st, canPlay, onResult = ::act)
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
private fun ZemerApprovedHome(list: List<ZemerArtist>, hasPin: Boolean, onOpen: (ZemerArtist) -> Unit) {
    if (list.isEmpty()) {
        Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("No artists are approved yet.", style = MaterialTheme.typography.titleMedium)
            Text(
                if (hasPin) "Tap Unlock and enter the Zemer PIN, open Artists, and press Approve next to each artist who should play without the PIN."
                else "Set a Zemer PIN in Settings \u2192 Music \u2192 Zemer first. Then unlock here and press Approve next to each artist who should play without it.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    } else {
        LazyColumn(Modifier.fillMaxSize()) {
            items(list) { a -> ZemerRow(a.name, "Approved", a.thumb, onClick = { onOpen(a) }) }
        }
    }
}

/** The folder [parent]: artists, albums, playlists, or what is inside one. A folder opens; a track plays. */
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
                    onClick = { if (it0.browsable && !it0.playable) onOpen(it0) else onResult(ZemerRemote.play(it0.id)) },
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

/** One artist's page. Locked: only tracks whose artists are all approved. Unlocked: everything, with an Approve button. */
@Composable
private fun ZemerArtistPage(
    artist: ZemerArtist, approvedNames: Set<String>, unlocked: Boolean, isApprovedArtist: Boolean, canPlay: Boolean,
    retry: Int, onRetry: () -> Unit, onBack: () -> Unit, onToggleApprove: () -> Unit, onResult: (String?) -> Unit,
) {
    val load = rememberZemerChildren(ZemerRemote.ARTISTS + "/" + artist.id, retry)
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("\u2039 Back") }
            Text(Bidi.ltrLine(artist.name), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (unlocked) {
                FilterChip(selected = isApprovedArtist, onClick = onToggleApprove, label = { Text(if (isApprovedArtist) "Approved" else "Approve") })
            }
        }
        ZemerBody(load, "No songs found for this artist yet. Open the Zemer app once so it can sync, then try again.", onRetry) { all ->
            val songs = all.filter { it.playable && (unlocked || ZemerRules.isApproved(it.subtitle, approvedNames)) }
            if (songs.isEmpty()) {
                Text(
                    "No songs here are by approved artists only.", color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp)
                )
            } else {
                Column(Modifier.fillMaxSize()) {
                    Button(onClick = { onResult(ZemerRemote.play(songs.first().id)) }, enabled = canPlay, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                        Text("Play all")
                    }
                    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                        items(songs) { s -> ZemerRow(s.title, s.subtitle, s.iconUri, enabled = canPlay, onClick = { onResult(ZemerRemote.play(s.id)) }) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ZemerSearch(canPlay: Boolean, onResult: (String?) -> Unit) {
    var q by remember { mutableStateOf("") }
    var go by remember { mutableIntStateOf(0) }
    val result by produceState<ZemerLoad?>(null, go) {
        if (go > 0 && q.isNotBlank()) {
            value = ZemerLoad.Loading
            value = ZemerRemote.search(q.trim()).fold({ ZemerLoad.Ok(it) }, { ZemerLoad.Fail(it.message ?: "Zemer didn't answer.") })
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 6.dp)) {
            OutlinedTextField(
                q, { q = it; AppState.touch() }, label = { Text("Search Zemer") }, singleLine = true, modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { go++ })
            )
            Button(onClick = { go++ }, enabled = q.isNotBlank()) { Text("Search") }
        }
        val r = result
        if (r != null) {
            ZemerBody(r, "Nothing found.", onRetry = { go++ }) { items ->
                LazyColumn(Modifier.fillMaxSize()) {
                    items(items.filter { it.playable }) { s -> ZemerRow(s.title, s.subtitle, s.iconUri, enabled = canPlay, onClick = { onResult(ZemerRemote.play(s.id)) }) }
                }
            }
        }
    }
}

@Composable
private fun ZemerNowPlaying(st: ZemerState, canPlay: Boolean, onResult: (String?) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = MaterialTheme.shapes.large, color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(Bidi.ltrLine(st.title.ifBlank { "Nothing playing" }), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (st.artist.isNotBlank()) Text(Bidi.ltrLine(st.artist), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (st.notice.isNotBlank()) Text(st.notice, style = MaterialTheme.typography.bodySmall, color = Palette.Warn, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            val on = st.link == ZemerRemote.Link.CONNECTED
            IconButton(onClick = { onResult(ZemerRemote.previous()) }, enabled = on && canPlay) { ZemerGlyph(ZemerGlyphKind.PREV, LocalContentColor.current) }
            FilledIconButton(onClick = { onResult(ZemerRemote.toggle()) }, enabled = on && (canPlay || st.playing), modifier = Modifier.size(48.dp)) {
                ZemerGlyph(if (st.playing) ZemerGlyphKind.PAUSE else ZemerGlyphKind.PLAY, LocalContentColor.current, Modifier.size(24.dp))
            }
            IconButton(onClick = { onResult(ZemerRemote.next()) }, enabled = on && canPlay) { ZemerGlyph(ZemerGlyphKind.NEXT, LocalContentColor.current) }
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

internal enum class ZemerGlyphKind { PLAY, PAUSE, NEXT, PREV }

/** Drawn, not a font icon, like the music bar's buttons. */
@Composable
internal fun ZemerGlyph(kind: ZemerGlyphKind, color: Color, modifier: Modifier = Modifier.size(24.dp)) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        fun tri(x0: Float, x1: Float, right: Boolean) = Path().apply {
            if (right) {
                moveTo(x0, h * 0.2f); lineTo(x1, h * 0.5f); lineTo(x0, h * 0.8f)
            } else {
                moveTo(x1, h * 0.2f); lineTo(x0, h * 0.5f); lineTo(x1, h * 0.8f)
            }
            close()
        }
        when (kind) {
            ZemerGlyphKind.PLAY -> drawPath(tri(w * 0.3f, w * 0.8f, true), color)
            ZemerGlyphKind.PAUSE -> {
                drawRoundRect(color, Offset(w * 0.26f, h * 0.2f), Size(w * 0.16f, h * 0.6f), CornerRadius(w * 0.04f))
                drawRoundRect(color, Offset(w * 0.58f, h * 0.2f), Size(w * 0.16f, h * 0.6f), CornerRadius(w * 0.04f))
            }
            ZemerGlyphKind.NEXT -> {
                drawPath(tri(w * 0.2f, w * 0.66f, true), color)
                drawRoundRect(color, Offset(w * 0.68f, h * 0.2f), Size(w * 0.11f, h * 0.6f), CornerRadius(w * 0.03f))
            }
            ZemerGlyphKind.PREV -> {
                drawPath(tri(w * 0.34f, w * 0.8f, false), color)
                drawRoundRect(color, Offset(w * 0.21f, h * 0.2f), Size(w * 0.11f, h * 0.6f), CornerRadius(w * 0.03f))
            }
        }
    }
}
