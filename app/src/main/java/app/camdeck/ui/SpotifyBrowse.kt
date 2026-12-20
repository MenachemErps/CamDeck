package app.camdeck.ui

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.camdeck.AppState
import app.camdeck.spotify.AlbumRow
import app.camdeck.spotify.LibraryResult
import app.camdeck.spotify.Link
import app.camdeck.spotify.Pending
import app.camdeck.spotify.Playing
import app.camdeck.spotify.SpotifyArtist
import app.camdeck.spotify.SpotifyLibrary
import app.camdeck.spotify.SpotifyPrefs
import app.camdeck.spotify.SpotifyRemote
import app.camdeck.zemer.ZemerArt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Only approved content, with all management in the PIN-protected Settings page. */
@Composable
fun SpotifyBrowser(modifier: Modifier) {
    val cfg by SpotifyPrefs.config.collectAsState()
    val link by remember { SpotifyRemote.state.map { it.link }.distinctUntilChanged() }
        .collectAsState(SpotifyRemote.state.value.link)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (link) {
            Link.OFF, Link.NEEDS_LOGIN, Link.NEEDS_DEVICE ->
                Text("Spotify isn't set up yet. Open Settings → Music → Spotify.")
            Link.LOCKED -> {
                val message by remember { SpotifyRemote.state.map { it.message }.distinctUntilChanged() }
                    .collectAsState(SpotifyRemote.state.value.message)
                Text(message)
            }
            Link.READY -> {
                SpotifyBrand()
                // A changed approval set invalidates navigation, lists and any pending UI work.
                key(cfg.approvedIds) {
                    SpotifyLevels(cfg.approved, Modifier.weight(1f))
                }
                SpotifyNowPlaying()
            }
        }
    }
}

@Composable
private fun SpotifyLevels(artists: List<SpotifyArtist>, modifier: Modifier) {
    var artistId by rememberSaveable { mutableStateOf<String?>(null) }
    var albumId by rememberSaveable { mutableStateOf<String?>(null) }
    val artist = artists.firstOrNull { it.id == artistId }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (artist == null) {
            MpSectionLabel("Approved artists")
            if (artists.isEmpty()) Text("No approved artists yet.")
            else SpotifyGrid(artists.map { CoverTile(it.id, it.name, it.thumb) }, Modifier.weight(1f)) {
                albumId = null
                artistId = it
            }
        } else {
            key(artist.id) {
                SpotifyAlbums(artist, albumId, { albumId = it }, { artistId = null; albumId = null })
            }
        }
    }
}

/** Saved rows first; refresh off the UI thread, then re-read when the library changes. */
@Composable
private fun <T> libraryRows(
    id: String, attempt: Int, cached: () -> List<T>?, refresh: suspend () -> LibraryResult<T>,
): Pair<List<T>?, Boolean> {
    var rows by remember(id) { mutableStateOf<List<T>?>(null) }
    var failed by remember(id) { mutableStateOf(false) }
    LaunchedEffect(id, attempt) {
        failed = false
        rows = withContext(Dispatchers.Default) { cached() }
        val result = refresh()
        rows = withContext(Dispatchers.Default) { cached() }
        failed = result.failed
        if (rows == null && !failed) rows = emptyList()
        SpotifyLibrary.revision.collect {
            val saved = withContext(Dispatchers.Default) { cached() }
            if (saved != null) rows = saved
        }
    }
    return rows to failed
}

@Composable
private fun SpotifyAlbums(
    artist: SpotifyArtist, albumId: String?, onAlbum: (String?) -> Unit, onBack: () -> Unit,
) {
    var attempt by remember { mutableIntStateOf(0) }
    val (rows, failed) = libraryRows(artist.id, attempt,
        { SpotifyLibrary.cachedAlbums(artist.id) }, { SpotifyLibrary.albumsResult(artist.id, refresh = true) })
    val ids = rows.orEmpty().take(6).map { it.id }
    LaunchedEffect(ids) { if (ids.isNotEmpty()) SpotifyLibrary.prefetchTracks(ids) }
    val album = rows?.firstOrNull { it.id == albumId }
    if (albumId != null) {
        MpBackRow("Albums", album?.name ?: artist.name) { onAlbum(null) }
        when {
            album != null -> key(album.id) { SpotifyTracks(artist, album) }
            failed -> SpotifyRetry("Couldn't load albums.") { attempt++ }
            rows == null -> SpotifyLoadingGrid()
            else -> Text("This album is no longer available.")
        }
    } else {
        MpBackRow("Artists", artist.name, onBack)
        when {
            failed && rows.isNullOrEmpty() -> SpotifyRetry("Couldn't load albums.") { attempt++ }
            rows == null -> SpotifyLoadingGrid()
            rows.isEmpty() -> Text("No albums available.")
            else -> SpotifyGrid(rows.map { CoverTile(it.id, it.name, it.art) }, Modifier.fillMaxWidth(), onAlbum)
        }
    }
}

@Composable
private fun SpotifyTracks(artist: SpotifyArtist, album: AlbumRow) {
    var attempt by remember { mutableIntStateOf(0) }
    val (rows, failed) = libraryRows(album.id, attempt,
        { SpotifyLibrary.cachedTracks(album.id) }, { SpotifyLibrary.tracksResult(album.id, refresh = true) })
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    val activeId by remember {
        SpotifyRemote.state.map { it.playing?.takeIf { playing -> playing.isPlaying }?.trackId }.distinctUntilChanged()
    }.collectAsState(null)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when {
            failed && rows.isNullOrEmpty() -> SpotifyRetry("Couldn't load songs.") { attempt++ }
            rows == null -> repeat(5) {
                Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.surfaceVariant))
            }
            rows.isEmpty() -> Text("No approved songs available.")
            else -> {
                fun play(index: Int) {
                    AppState.touch()
                    val track = rows[index]
                    // Spotify accepts at most 100 URIs. For long albums, send the page containing the tapped row.
                    val start = (index / 100) * 100
                    val page = rows.drop(start).take(100)
                    scope.launch {
                        message = SpotifyRemote.playTracks(page, index - start,
                            Pending(track.name, artist.name, album.name, album.art))
                    }
                }
                Button(onClick = { play(0) }) { Text("Play album") }
                LazyColumn(Modifier.weight(1f)) {
                    itemsIndexed(rows, key = { _, row -> row.id }) { index, row ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { play(index) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            if (activeId == row.id) EqBars(MaterialTheme.colorScheme.primary)
                            else Text(row.no.toString())
                            Text(row.name, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(mpTime(row.durationMs), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

@Composable
private fun SpotifyRetry(message: String, retry: () -> Unit) {
    Text(message)
    TextButton(onClick = retry) { Text("Try again") }
}

private data class CoverTile(val id: String, val name: String, val art: String)

@Composable
private fun SpotifyLoadingGrid() {
    LazyVerticalGrid(GridCells.Adaptive(150.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(6) {
            SpotifyCoverImage(null, Modifier.fillMaxWidth().aspectRatio(1f))
        }
    }
}

@Composable
private fun SpotifyGrid(tiles: List<CoverTile>, modifier: Modifier, open: (String) -> Unit) {
    val grid = rememberLazyGridState()
    val context = LocalContext.current
    LaunchedEffect(grid, tiles) {
        snapshotFlow { grid.firstVisibleItemIndex }.distinctUntilChanged().collectLatest { first ->
            val after = grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.plus(1) ?: first
            for (tile in tiles.drop(after).take(8)) {
                if (tile.art.startsWith("https" + "://")) ZemerArt.load(context, tile.art, 300)
            }
        }
    }
    LazyVerticalGrid(GridCells.Adaptive(150.dp), modifier, state = grid,
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(tiles, key = { it.id }) { tile ->
            Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { open(tile.id) }
                .padding(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SpotifyCoverImage(spotifyBitmap(tile.art, 300), Modifier.fillMaxWidth().aspectRatio(1f))
                Text(tile.name, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall)
            }
        }
    }
}

@Composable
private fun spotifyBitmap(uri: String, px: Int): Bitmap? = key(uri, px) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(null, uri, px) {
        if (uri.startsWith("https" + "://")) value = ZemerArt.load(context, uri, px)
    }
    bitmap
}

@Composable
private fun SpotifyCoverImage(bitmap: Bitmap?, modifier: Modifier) {
    Box(modifier.clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center) {
        Crossfade(bitmap, animationSpec = tween(150), label = "Spotify cover") { cover ->
            if (cover == null) Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
                Icon(MusicIcons.Note, contentDescription = null, modifier = Modifier.size(24.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            } else Image(cover.asImageBitmap(), contentDescription = null,
                modifier = Modifier.fillMaxWidth().aspectRatio(1f), contentScale = ContentScale.Fit)
        }
    }
}

@Suppress("DiscouragedApi")
@Composable
internal fun SpotifyBrand(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val id = remember { ctx.resources.getIdentifier("spotify_icon", "drawable", ctx.packageName) }
    if (id != 0) Image(painterResource(id), contentDescription = "Spotify", modifier = modifier.size(20.dp))
    else Text("Spotify", style = MaterialTheme.typography.labelMedium, modifier = modifier)
}

@Composable
private fun SpotifyNowPlaying() {
    val state by SpotifyRemote.state.collectAsState()
    if (state.link != Link.READY) return
    val pending = state.pending
    val playing = state.playing
    val art = pending?.art ?: playing?.art.orEmpty()
    val bitmap = spotifyBitmap(art, 128)
    val base = MaterialTheme.colorScheme
    val seed by produceState<MusicArtSeed.Seed?>(null, bitmap) {
        value = null
        value = try {
            if (bitmap == null) null else withContext(Dispatchers.Default) {
                val small = Bitmap.createScaledBitmap(bitmap, 32, 32, true)
                val soft = if (small.config == Bitmap.Config.HARDWARE) small.copy(Bitmap.Config.ARGB_8888, false) else small
                val pixels = IntArray(1024)
                soft.getPixels(pixels, 0, 32, 0, 0, 32, 32)
                MusicArtSeed.pick(pixels)
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
        catch (_: OutOfMemoryError) { null }
    }
    val scheme = remember(base, seed) { musicArtScheme(base, seed, base.surface.luminance() < 0.5f) }
    MaterialTheme(colorScheme = scheme) {
        Surface(shape = MaterialTheme.shapes.large, color = scheme.surfaceContainerHigh) {
            Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SpotifyBrand()
                if (pending == null && playing == null) Text(state.notice.ifBlank { "Nothing playing" })
                else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SpotifyCoverImage(bitmap, Modifier.size(64.dp))
                        Column(Modifier.weight(1f)) {
                            Text(pending?.title ?: playing?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleSmall)
                            Text(pending?.artists ?: playing?.artists.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (pending != null) Text(pending.album, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (pending != null) CircularProgressIndicator(Modifier.size(20.dp))
                    }
                    if (pending != null) Text("Starting…", style = MaterialTheme.typography.labelMedium)
                    else if (playing != null) {
                        SpotifyControls(playing)
                        SpotifyProgress(playing.durationMs)
                    }
                    if (state.notice.isNotBlank()) Text(state.notice, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun SpotifyControls(playing: Playing) {
    val scope = rememberCoroutineScope()
    fun command(block: suspend () -> Unit) { AppState.touch(); scope.launch { block() } }
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { command { SpotifyRemote.previous() } }) {
            Icon(MusicIcons.SkipPrevious, "Previous")
        }
        IconButton(onClick = { command { if (playing.isPlaying) SpotifyRemote.pause() else SpotifyRemote.resume() } }) {
            Icon(if (playing.isPlaying) MusicIcons.Pause else MusicIcons.Play, if (playing.isPlaying) "Pause" else "Play")
        }
        IconButton(onClick = { command { SpotifyRemote.next() } }) { Icon(MusicIcons.SkipNext, "Next") }
        IconButton(onClick = { command { SpotifyRemote.setShuffle(!playing.shuffle) } }) {
            Icon(MusicIcons.Shuffle, if (playing.shuffle) "Shuffle on" else "Shuffle off",
                tint = if (playing.shuffle) cs.primary else cs.onSurfaceVariant)
        }
        IconButton(onClick = { command {
            SpotifyRemote.setRepeat(when (playing.repeat) { "off" -> "context"; "context" -> "track"; else -> "off" })
        } }) {
            Icon(if (playing.repeat == "track") MusicIcons.RepeatOne else MusicIcons.Repeat,
                when (playing.repeat) { "track" -> "Repeat song"; "context" -> "Repeat album"; else -> "Repeat off" },
                tint = if (playing.repeat != "off") cs.primary else cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun SpotifyProgress(durationMs: Long) {
    if (durationMs <= 0) return
    val pos by SpotifyRemote.position.collectAsState()
    val progress = pos.coerceIn(0L, durationMs)
    LinearProgressIndicator(progress = { progress.toFloat() / durationMs }, modifier = Modifier.fillMaxWidth())
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(mpTime(progress), style = MaterialTheme.typography.labelSmall)
        Text(mpTime(durationMs), style = MaterialTheme.typography.labelSmall)
    }
}
