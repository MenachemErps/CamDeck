@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.camdeck.AppState
import app.camdeck.music.MusicPlayer
import app.camdeck.music.ShabbosGuard
import app.camdeck.zemer.ZemerApp
import app.camdeck.zemer.ZemerArt
import app.camdeck.zemer.ZemerArtist
import app.camdeck.zemer.ZemerConfig
import app.camdeck.zemer.ZemerItem
import app.camdeck.zemer.ZemerLibrary
import app.camdeck.zemer.ZemerLock
import app.camdeck.zemer.ZemerPrefs
import app.camdeck.zemer.ZemerRemote
import app.camdeck.zemer.ZemerRules
import app.camdeck.zemer.ZemerState
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

// Material 3 pass (Dec 16): the Shabbos / Yom Tov lock is the same lock banner as the player's (a lock on the tertiary container; it
// was a candle emoji on the error container), Back is an arrow icon button (it was a "\u2039 Back" text button), the Approve chips show
// a check while on and the artist chips in Search a check or a plus icon (they were text glyphs), the view chips scroll when they don't
// fit, rows that can't play during the lock are dimmed like the library's, the search box has a search icon, Play all, Unlock and Lock
// have their icons, and a song without a picture shows the music-note icon.

private class ZemerNode(val id: String, val title: String, val pic: String)

private sealed interface ZemerLoad {
    data object Loading : ZemerLoad
    class Ok(val items: List<ZemerItem>) : ZemerLoad
    class Fail(val message: String) : ZemerLoad
}

/** The last search, kept while the tab is closed and opened again. */
private object SearchMemory {
    var query: String = ""
    var result: ZemerLoad? = null
}

private val BROWSE_TABS = listOf("Artists", "Albums", "Playlists", "Search")
private val BROWSE_FOLDERS = listOf(ZemerRemote.ARTISTS, ZemerRemote.ALBUMS, ZemerRemote.PLAYLISTS)
private const val SEARCH_TAB = 3

/** "artist/UC123" is an artist's own page; "artist/UC123/songid" is one of its songs. */
private fun isArtistFolder(id: String): Boolean = id.startsWith(ZemerRemote.ARTISTS + "/") && id.count { it == '/' } == 1

/** "A, B" becomes ["A", "B"] (Zemer joins the artists of a song with a comma and a space). */
private fun splitCredit(credit: String): List<String> = credit.split(", ").map { it.trim() }.filter { it.isNotEmpty() }

/**
 * Zemer can answer with the same id twice (a song found in its database and online). A list that uses ids as keys must not hold two
 * rows with one key, or Compose stops with an error, so every list here is made of distinct ids.
 */
private fun List<ZemerItem>.distinctIds(): List<ZemerItem> = distinctBy { it.id }

/**
 * Why Zemer's own lists can be empty: Zemer lists only what is in its own database, and only artists on its approved list (a
 * whitelist the Zemer app downloads and keeps up to date itself). CamDeck can't make Zemer sync, so until Zemer has, these are empty.
 */
private fun emptyText(tab: Int): String = when (tab) {
    0 -> "Zemer lists only artists that are in its own database and on its approved list, and the Zemer app updates both itself when you open it " +
        "and let it sync. Until it has, this is empty. Open Zemer (button above), let it sync, then press Sync here. " +
        "Meanwhile, Search can find an artist and approve them."
    1 -> "Zemer lists only albums it has stored for artists on its approved list, and the Zemer app updates that itself when you open it and let it sync. " +
        "Open Zemer (button above), let it sync, then press Sync here. Search works in the meantime."
    else -> "No playlists here."
}

/**
 * The Zemer tab of the music player, behind the Zemer PIN (separate from the Settings PIN).
 *
 * Locked: the approved artists, and the sync state. Their songs are in the Library like any other music and play without the PIN.
 * Unlocked: Artists (the approved ones, with Remove, and the ones in Zemer's own library, with Approve), Albums, Playlists, and Search
 * (Zemer's own search, with an Approve button for every artist found), plus Sync (list the approved artists' songs again) and Open Zemer
 * (the Zemer app). Whatever plays goes through the music player, so its buttons, progress and now-playing show it.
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
    val sync by ZemerLibrary.sync.collectAsState()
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
    var seed by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(unlocked) {
        stack = emptyList()
        tab = 0
    }
    val canPlay = shabbos == null && st.link == ZemerRemote.Link.CONNECTED
    fun act(result: String?) { message = result.orEmpty() }
    val syncLine = when {
        !cfg.enabled -> ""
        sync.syncing -> "Syncing the approved artists\u2026"
        sync.at > 0L ->
            "Synced " + ZemerRemote.whenText(LocalDateTime.ofInstant(Instant.ofEpochMilli(sync.at), ZoneId.systemDefault())) +
                " \u00B7 " + sync.songs + " " + (if (sync.songs == 1) "song" else "songs") + " in the Library" +
                (if (sync.problem.isNotBlank()) ". " + sync.problem else "")
        cfg.approved.isEmpty() -> "No artists are approved yet."
        else -> sync.problem.ifBlank { "Not synced yet." }
    }

    Column(modifier) {
        Column(Modifier.fillMaxWidth().padding(start = 4.dp)) {
            Text("Zemer", style = MaterialTheme.typography.titleMedium)
            Text(
                if (unlocked) "Unlocked: all of Zemer. Locks again after ${cfg.relockMinutes} minutes without a touch, or when you close the player."
                else "Your approved artists are in the Library like any other music. The rest of Zemer needs the Zemer PIN.",
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
            )
            if (syncLine.isNotBlank()) Text(syncLine, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
        if (cfg.enabled) {
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (unlocked) {
                    OutlinedButton(onClick = { ZemerLibrary.refreshNow() }, enabled = !sync.syncing) { Text(if (sync.syncing) "Syncing\u2026" else "Sync") }
                    OutlinedButton(onClick = { message = ZemerApp.open(context).orEmpty() }) { Text("Open Zemer") }
                    Spacer(Modifier.weight(1f))
                    FilledTonalButton(onClick = { ZemerLock.lock(); ZemerRemote.enforce() }) {
                        Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text("Lock")
                    }
                } else {
                    OutlinedButton(onClick = {
                        if (cfg.hasPin) askPin = true else message = "Set a Zemer PIN first: Settings \u2192 Music \u2192 Zemer."
                    }) {
                        Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text("Unlock")
                    }
                }
            }
        }
        shabbos?.let { w ->
            Surface(
                shape = MaterialTheme.shapes.medium, color = cs.tertiaryContainer, contentColor = cs.onTertiaryContainer,
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
            ) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Music is locked for Shabbos / Yom Tov until ${ZemerRemote.whenText(w.end)}. Nothing here plays until then.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
        if (message.isNotBlank()) Text(message, color = Palette.Warn, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
        Spacer(Modifier.height(4.dp))

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                !cfg.enabled || st.link != ZemerRemote.Link.CONNECTED -> ZemerStatusCard(st, cfg.enabled) { ZemerRemote.retry(context) }
                !unlocked -> ZemerLockedInfo(cfg.approved)
                else -> Column(Modifier.fillMaxSize()) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        BROWSE_TABS.forEachIndexed { i, label ->
                            FilterChip(selected = tab == i, onClick = { tab = i; stack = emptyList() }, label = { Text(label) })
                        }
                    }
                    val top = stack.lastOrNull()
                    when {
                        tab == SEARCH_TAB -> ZemerSearchTab(cfg, canPlay, seed, { seed = null }, ::act)
                        top == null && tab == 0 -> ZemerArtistsTab(
                            cfg, retry, { retry++ },
                            onOpen = { id, title, pic -> stack = stack + ZemerNode(id, title, pic) },
                            onSearch = { name -> seed = name; tab = SEARCH_TAB; stack = emptyList() },
                        )
                        top == null -> ZemerFolder(
                            BROWSE_FOLDERS[tab], emptyText(tab), retry, { retry++ }, canPlay,
                            onOpen = { stack = stack + ZemerNode(it.id, it.title, it.iconUri) }, onResult = ::act
                        )
                        isArtistFolder(top.id) -> {
                            val artist = ZemerArtist(top.id.removePrefix(ZemerRemote.ARTISTS + "/"), top.title, top.pic)
                            val isOk = cfg.approves(artist.name)
                            ZemerArtistPage(
                                artist, isOk, canPlay, retry, { retry++ }, onBack = { stack = stack.dropLast(1) },
                                onToggleApprove = {
                                    if (isOk) {
                                        ZemerPrefs.unapprove(artist.id)
                                        ZemerPrefs.unapproveName(artist.name)
                                    } else ZemerPrefs.approve(artist)
                                },
                                onResult = ::act
                            )
                        }
                        else -> Column(Modifier.fillMaxSize()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ZemerBackButton { stack = stack.dropLast(1) }
                                Text(Bidi.ltrLine(top.title), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            ZemerFolder(
                                top.id, emptyText(tab), retry, { retry++ }, canPlay,
                                onOpen = { stack = stack + ZemerNode(it.id, it.title, it.iconUri) }, onResult = ::act
                            )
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
            value = ZemerRemote.children(parent).fold({ ZemerLoad.Ok(it.distinctIds()) }, { ZemerLoad.Fail(it.message ?: "Zemer didn't answer.") })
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
            Text(empty, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(12.dp))
        } else {
            content(load.items)
        }
    }
}

@Composable
private fun ZemerLabel(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 8.dp, top = 10.dp, bottom = 4.dp))
}

/** Back one level: an arrow icon button with a spoken label, like the library's back row. */
@Composable
private fun ZemerBackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) {
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Back", tint = MaterialTheme.colorScheme.primary)
    }
}

/** Approve / Approved as a Material 3 filter chip: a check while the artist is approved. */
@Composable
private fun ApproveChip(approved: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = approved, onClick = onClick, label = { Text(if (approved) "Approved" else "Approve") },
        leadingIcon = if (approved) {
            { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) }
        } else null
    )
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
            "Their songs play without the PIN from the Library (Folders \u2192 Zemer, Artists or Songs). To approve more, tap Unlock, then use Search " +
                "(or Artists) and press Approve next to each one. A song with a guest artist you haven't approved is not listed."
        )
    }
}

/** The Artists tab: the artists you approved (tap Approved to remove one), then the artists in the Zemer app's own library (tap Approve). */
@Composable
private fun ZemerArtistsTab(
    cfg: ZemerConfig, retry: Int, onRetry: () -> Unit,
    onOpen: (String, String, String) -> Unit, onSearch: (String) -> Unit,
) {
    val load = rememberZemerChildren(ZemerRemote.ARTISTS, retry)
    val cs = MaterialTheme.colorScheme
    LazyColumn(Modifier.fillMaxSize()) {
        item(key = "h-ok") { ZemerLabel("Approved: they play without the PIN") }
        if (cfg.approved.isEmpty()) {
            item(key = "none") {
                Text(
                    "None yet. Open Search, find an artist and press Approve.",
                    color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
        }
        items(cfg.approved, key = { "ok" + it.id }) { a ->
            ZemerRow(
                a.name, if (a.byName) "Tap to search for their songs" else "", a.thumb,
                onClick = { if (a.byName) onSearch(a.name) else onOpen(ZemerRemote.ARTISTS + "/" + a.id, a.name, a.thumb) },
                trailing = { ApproveChip(true) { ZemerPrefs.unapprove(a.id) } }
            )
        }
        item(key = "h-lib") { ZemerLabel("In the Zemer app's own library") }
        when (load) {
            ZemerLoad.Loading -> item(key = "loading") {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
            is ZemerLoad.Fail -> item(key = "fail") {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(load.message, color = cs.error, style = MaterialTheme.typography.bodyMedium)
                    OutlinedButton(onClick = onRetry) { Text("Try again") }
                }
            }
            is ZemerLoad.Ok -> {
                if (load.items.isEmpty()) {
                    item(key = "empty") {
                        Text(emptyText(0), color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(12.dp))
                    }
                } else {
                    items(load.items, key = { "z" + it.id }) { z ->
                        val artistId = z.id.removePrefix(ZemerRemote.ARTISTS + "/")
                        val isOk = cfg.approves(z.title)
                        ZemerRow(
                            z.title, z.subtitle, z.iconUri,
                            onClick = { if (isArtistFolder(z.id)) onOpen(z.id, z.title, z.iconUri) },
                            trailing = {
                                ApproveChip(isOk) {
                                    if (isOk) {
                                        ZemerPrefs.unapprove(artistId)
                                        ZemerPrefs.unapproveName(z.title)
                                    } else ZemerPrefs.approve(ZemerArtist(artistId, z.title, z.iconUri))
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

/**
 * Zemer's own search. Songs are listed; every artist credited on them gets an Approve button, because Zemer's search shows songs and
 * not artist pages. Approving an artist this way lists their songs in the Library (the next Sync does it, and it starts by itself).
 */
@Composable
private fun ZemerSearchTab(cfg: ZemerConfig, canPlay: Boolean, seed: String?, onSeedUsed: () -> Unit, onResult: (String?) -> Unit) {
    var q by remember { mutableStateOf(SearchMemory.query) }
    var result by remember { mutableStateOf(SearchMemory.result.takeUnless { it is ZemerLoad.Loading }) }
    var go by remember { mutableIntStateOf(0) }
    val cs = MaterialTheme.colorScheme
    LaunchedEffect(seed) {
        val s = seed
        if (s != null) {
            q = s
            SearchMemory.query = s
            go++
            onSeedUsed()
        }
    }
    LaunchedEffect(go) {
        if (go > 0 && q.isNotBlank()) {
            result = ZemerLoad.Loading
            SearchMemory.result = ZemerLoad.Loading
            val r: ZemerLoad = ZemerRemote.search(q.trim()).fold({ ZemerLoad.Ok(it.distinctIds()) }, { ZemerLoad.Fail(it.message ?: "Zemer didn't answer.") })
            result = r
            SearchMemory.result = r
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 6.dp)) {
            OutlinedTextField(
                q, { q = it; SearchMemory.query = it; AppState.touch() }, label = { Text("Search Zemer: artist, album or song") }, singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { go++ })
            )
            Button(onClick = { go++ }, enabled = q.isNotBlank()) { Text("Search") }
        }
        val r = result
        when (r) {
            null -> Text(
                "Type a name and press Search. Zemer searches its own database and its online results. Press Approve next to an artist to add them to the artists that play without the PIN.",
                color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(8.dp)
            )
            ZemerLoad.Loading -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            is ZemerLoad.Fail -> Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(r.message, color = cs.error, style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = { go++ }) { Text("Try again") }
            }
            is ZemerLoad.Ok -> {
                val songs = r.items.filter { it.playable }
                if (songs.isEmpty()) {
                    Text(
                        "Nothing found for \"" + q.trim() + "\". Zemer may leave out artists that aren't on its own approved list; if you expected results, open Zemer, let it sync, and try again.",
                        color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(8.dp)
                    )
                } else {
                    val names = songs.flatMap { splitCredit(it.subtitle) }.distinctBy { ZemerRules.normalize(it) }.take(16)
                    Column(Modifier.weight(1f).fillMaxWidth()) {
                        if (names.isNotEmpty()) {
                            ZemerLabel("Artists in these results")
                            FlowRowSimple(names.map { n ->
                                @Composable {
                                    val on = cfg.approves(n)
                                    FilterChip(
                                        selected = on,
                                        onClick = { if (on) ZemerPrefs.unapproveName(n) else ZemerPrefs.approve(ZemerArtist.byName(n)) },
                                        label = { Text(Bidi.ltrLine(n)) },
                                        leadingIcon = {
                                            Icon(
                                                if (on) Icons.Filled.Check else Icons.Filled.Add,
                                                contentDescription = if (on) "Approved" else "Approve",
                                                modifier = Modifier.size(FilterChipDefaults.IconSize)
                                            )
                                        }
                                    )
                                }
                            })
                            ZemerLabel("Songs")
                        }
                        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                            items(songs, key = { it.id }) { s ->
                                ZemerRow(s.title, s.subtitle, s.iconUri, enabled = canPlay, onClick = { onResult(MusicPlayer.playZemerMedia(s.id)) })
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * The folder [parent]: albums, playlists, or what is inside one. A folder opens; a song plays through the music player. An item that
 * is both (an album Zemer can also play as a whole) plays when music may play, and opens during the Shabbos / Yom Tov lock, so it can
 * still be looked through instead of only answering with the lock message.
 */
@Composable
private fun ZemerFolder(
    parent: String, empty: String, retry: Int, onRetry: () -> Unit, canPlay: Boolean,
    onOpen: (ZemerItem) -> Unit, onResult: (String?) -> Unit,
) {
    val load = rememberZemerChildren(parent, retry)
    ZemerBody(load, empty, onRetry) { items ->
        LazyColumn(Modifier.fillMaxSize()) {
            items(items, key = { it.id }) { it0 ->
                ZemerRow(
                    it0.title, it0.subtitle, it0.iconUri, enabled = it0.browsable || canPlay,
                    onClick = { if (it0.browsable && (!it0.playable || !canPlay)) onOpen(it0) else onResult(MusicPlayer.playZemerMedia(it0.id)) }
                )
            }
        }
    }
}

/** One artist's page, with an Approve button: everything the artist has in Zemer's library (the PIN is in). */
@Composable
private fun ZemerArtistPage(
    artist: ZemerArtist, isApprovedArtist: Boolean, canPlay: Boolean,
    retry: Int, onRetry: () -> Unit, onBack: () -> Unit, onToggleApprove: () -> Unit, onResult: (String?) -> Unit,
) {
    val load = rememberZemerChildren(ZemerRemote.ARTISTS + "/" + artist.id, retry)
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ZemerBackButton(onBack)
            Text(Bidi.ltrLine(artist.name), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            ApproveChip(isApprovedArtist, onToggleApprove)
        }
        ZemerBody(load, "No songs found for this artist in Zemer's library. Try Search.", onRetry) { all ->
            val songs = all.filter { it.playable }
            if (songs.isEmpty()) {
                Text("No songs here.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(12.dp))
            } else {
                Column(Modifier.fillMaxSize()) {
                    Button(onClick = { onResult(MusicPlayer.playZemerMedia(songs.first().id)) }, enabled = canPlay, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                        Icon(MusicIcons.Play, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text("Play all")
                    }
                    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                        items(songs, key = { it.id }) { s -> ZemerRow(s.title, s.subtitle, s.iconUri, enabled = canPlay, onClick = { onResult(MusicPlayer.playZemerMedia(s.id)) }) }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- pieces

/** A row of a Zemer list. One that can't be used right now (a song during the lock) is dimmed, like the library's rows. */
@Composable
private fun ZemerRow(title: String, subtitle: String, pic: String, enabled: Boolean = true, onClick: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.5f).padding(horizontal = 8.dp, vertical = 6.dp),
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
    Box(Modifier.size(size).clip(MaterialTheme.shapes.small).background(cs.primaryContainer), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(MusicIcons.Note, contentDescription = null, tint = cs.onPrimaryContainer, modifier = Modifier.size(size * 0.45f))
    }
}
