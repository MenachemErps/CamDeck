package app.camdeck.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.AppState
import app.camdeck.data.Prefs
import app.camdeck.music.MusicPlayer
import app.camdeck.zemer.ZemerNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

// ------------------------------------------------------------------ library (moved out of MusicViews.kt)

private enum class LibMode(val label: String) { HOME("Home"), FOLDERS("Folders"), ARTISTS("Artists"), SONGS("Songs"), ALBUMS("Albums") }

/** How the Songs (and search) list and the Albums list are sorted, like the sort menu of other music players. */
private enum class LibSort(val songLabel: String, val albumLabel: String) {
    TITLE("Title", "Album name"), ARTIST("Artist", "Artist"), ALBUM("Album", "Album name"), LENGTH("Length (longest first)", "Album name")
}

/**
 * The artist a song is sorted under in the Songs list: its own artist, which is what its row shows. The Artists view groups by
 * album artist instead (see [ArtistGroups]).
 */
private fun songArtist(t: MusicPlayer.Track): String = t.artist.trim().ifBlank { ArtistGroups.UNKNOWN }

/** Songs inside one album: the album's own order, then title in natural order (2 before 10). */
private val inAlbumOrder: Comparator<MusicPlayer.Track> =
    compareBy<MusicPlayer.Track> { trackOrder(it) }.thenComparator { a, b -> NaturalOrder.compare(a.title, b.title) }

/**
 * An artist's songs the way music players play an artist: album by album (albums in natural order), each album in its own track order.
 * Before, an artist's songs were in title order, so Play artist jumped between albums.
 */
private val artistOrder: Comparator<MusicPlayer.Track> =
    Comparator<MusicPlayer.Track> { a, b -> NaturalOrder.compare(a.album, b.album) }
        .thenBy { it.albumId }
        .then(inAlbumOrder)

/** An artist's songs split into real albums and singles (see [MusicDrill]). */
private fun drillSplit(tracks: List<MusicPlayer.Track>): MusicDrill.Split<MusicPlayer.Track> =
    MusicDrill.split(
        tracks, albumId = { it.albumId }, albumName = { it.album }, title = { it.title }, otherName = ZemerNames.OTHER,
        inAlbum = inAlbumOrder,
    )

/** The songs list in the chosen order. */
private fun sortSongs(list: List<MusicPlayer.Track>, sort: LibSort): List<MusicPlayer.Track> = when (sort) {
    LibSort.TITLE -> list.sortedWith { a, b -> NaturalOrder.compare(a.title, b.title) }
    LibSort.ARTIST -> list.sortedWith(Comparator<MusicPlayer.Track> { a, b -> NaturalOrder.compare(songArtist(a), songArtist(b)) }.then(artistOrder))
    LibSort.ALBUM -> list.sortedWith(artistOrder)
    LibSort.LENGTH -> list.sortedByDescending { it.durationMs }
}

/** What the letter bar uses for a song in the chosen order (none when sorted by length). */
private fun songLetterKey(sort: LibSort): ((MusicPlayer.Track) -> String)? = when (sort) {
    LibSort.TITLE -> { t -> t.title }
    LibSort.ARTIST -> { t -> songArtist(t) }
    LibSort.ALBUM -> { t -> t.album }
    LibSort.LENGTH -> null
}

/** Albums by artist (the artist each album row shows, [albumArtistLine]); albums of one artist stay in name order. */
private fun albumsByArtist(albums: List<List<MusicPlayer.Track>>): List<List<MusicPlayer.Track>> =
    albums.map { it to albumArtistLine(it) }
        .sortedWith { a, b -> NaturalOrder.compare(a.second, b.second) }
        .map { it.first }

/**
 * Music saved on the tablet, on the network shares set up in Settings \u2192 Music, and the songs of the artists approved in Zemer.
 * Opens on Home: every album from every source as one scrolling grid of cover tiles, with pinned albums and the albums opened or played
 * most recently on top (tap one to open the album and pick a song). Folders is the folder browser: "This tablet", "Zemer" and each
 * network share at the top, then their folders, the way they're organised on disk. Artists, Songs and Albums are flat lists, except that
 * tapping an artist opens its albums and singles, and tapping an album opens its songs; a tapped song plays on through the list it was
 * tapped in. The Play button on a row or tile, and Play all / Shuffle (which become Play artist / Play album inside one), play the whole
 * list from its beginning. Typing in Search always shows matching songs from everywhere. The menu on a song row (tablet and network
 * songs) has Play next and Add to queue.
 *
 * Artists are grouped by album artist, decided per album ([ArtistGroups]): a "Various Artists" compilation is one artist, and an
 * album with a guest singer stays whole under its artist.
 *
 * Like other music players: Songs (and search results) and Albums have a Sort menu, and the long lists (Songs, Albums, Artists) have
 * an A-Z letter bar on the side; tap a letter to jump there. While something plays, Go to album / artist / folder opens where it is.
 */
@Composable
internal fun MpLibrary(modifier: Modifier) {
    val context = LocalContext.current
    var permTick by remember { mutableIntStateOf(0) }
    var reload by remember { mutableIntStateOf(0) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permTick++; reload++ }
    val granted = remember(permTick) { MusicPlayer.hasAudioPermission(context) }
    val lib by MusicPlayer.library.collectAsState()
    val libStatus by MusicPlayer.libraryStatus.collectAsState()
    val loading by MusicPlayer.loading.collectAsState()
    val st by MusicPlayer.state.collectAsState()
    val locked = st.lockUntil != null
    val currentId = st.current?.id
    val playingNow = st.playing
    LaunchedEffect(reload) {
        if (!MusicPlayer.libraryLoaded || reload > 0) MusicPlayer.loadLibrary(context, force = reload > 0)
    }
    var query by rememberSaveable { mutableStateOf("") }
    var modeName by rememberSaveable { mutableStateOf(LibMode.HOME.name) }
    val mode = LibMode.entries.firstOrNull { it.name == modeName } ?: LibMode.HOME
    var sortName by rememberSaveable { mutableStateOf(LibSort.TITLE.name) }
    val sort = LibSort.entries.firstOrNull { it.name == sortName } ?: LibSort.TITLE
    var path by rememberSaveable { mutableStateOf("") }
    // Drill-down: tap an artist to see its albums and singles, tap an album to see its songs, tap a song to play it.
    // openArtist is the artist's ArtistGroups key.
    var openArtist by rememberSaveable { mutableStateOf<String?>(null) }
    var openAlbum by rememberSaveable { mutableStateOf<Long?>(null) }
    // The albums opened or played most recently (newest first), kept on the tablet. Written off the main thread.
    var recentIds by remember { mutableStateOf(RecentAlbums.fromCsv(Prefs.getCache("music_recent").orEmpty())) }
    val scope = rememberCoroutineScope()
    val noteAlbum: (Long) -> Unit = { id ->
        val updated = RecentAlbums.touch(recentIds, id)
        recentIds = updated
        scope.launch(Dispatchers.IO) {
            try { Prefs.putCache("music_recent", RecentAlbums.toCsv(updated)) } catch (_: Exception) {}
        }
    }
    val listState = rememberLazyListState()
    val cs = MaterialTheme.colorScheme

    val searching = query.isNotBlank()
    // Lower-cased once per library, not once per track on every key press.
    val searchText = remember(lib) { lib.map { "${it.title}\n${it.artist}\n${it.albumArtist}\n${it.album}\n${it.folder}".lowercase() } }
    val filtered = remember(lib, searchText, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) lib else lib.filterIndexed { i, _ -> q in searchText[i] }
    }
    val songs = remember(filtered, sort) { sortSongs(filtered, sort) }
    // A folder that no longer exists (after Refresh or removing a share): back to the top.
    val view = remember(lib, path) { folderView(lib, path) }
    LaunchedEffect(view, path) { if (path.isNotEmpty() && view.folders.isEmpty() && view.tracks.isEmpty() && lib.isNotEmpty()) path = "" }
    // Albums in natural name order ("Vol. 2" before "Vol. 10"), each album in its own track order.
    val albums = remember(filtered) {
        filtered.groupBy { it.albumId }.values
            .map { g -> albumSorted(g) }
            .sortedWith { a, b -> NaturalOrder.compare(a.first().album, b.first().album) }
    }
    // The Albums list in the chosen order (by artist, or by name).
    val albumList = remember(albums, sort) { if (sort == LibSort.ARTIST) albumsByArtist(albums) else albums }
    // The recent albums that still exist, newest first.
    val recentAlbums = remember(albums, recentIds) {
        val byId = albums.associateBy { it.first().albumId }
        recentIds.mapNotNull { byId[it] }
    }
    // Each album's album artist, from the whole library so that a search never moves a song to another artist.
    val albumArtistOf = remember(lib) { ArtistGroups.albumArtists(lib, albumId = { it.albumId }, albumArtist = { it.albumArtist }) }
    val artists = remember(filtered, albumArtistOf) {
        ArtistGroups.group(filtered, albumArtistOf, albumId = { it.albumId }, artist = { it.artist }, inGroup = artistOrder)
    }
    // The open artist (its songs), its albums and singles, and the open album (its songs). Null when nothing is open.
    val openArtistKey = openArtist
    val openAlbumId = openAlbum
    val openArtistGroup: ArtistGroups.Group<MusicPlayer.Track>? = remember(artists, openArtistKey, mode) {
        if (mode != LibMode.ARTISTS || openArtistKey == null) null else artists.firstOrNull { it.key == openArtistKey }
    }
    val artistTracks: List<MusicPlayer.Track>? = openArtistGroup?.tracks
    val artistSplit = remember(artistTracks) { artistTracks?.let { drillSplit(it) } }
    val openAlbumTracks: List<MusicPlayer.Track>? = remember(albums, artistSplit, openAlbumId, mode) {
        when {
            openAlbumId == null -> null
            mode == LibMode.ARTISTS -> artistSplit?.albums?.firstOrNull { it.first().albumId == openAlbumId }
            mode == LibMode.ALBUMS || mode == LibMode.HOME -> albums.firstOrNull { it.first().albumId == openAlbumId }
            else -> null
        }
    }
    // A choice that no longer exists (after Refresh): back to the list.
    LaunchedEffect(artistTracks, openAlbumTracks, openArtistKey, openAlbumId, lib.size) {
        if (lib.isNotEmpty()) {
            if (openAlbumId != null && openAlbumTracks == null) openAlbum = null
            if (openArtistKey != null && artistTracks == null && mode == LibMode.ARTISTS) openArtist = null
        }
    }
    // A new list starts at its top.
    LaunchedEffect(modeName, openArtistKey, openAlbumId, path, sortName) { listState.scrollToItem(0) }
    // What "Play all" / "Shuffle" play: the open album or artist, the open folder (and everything below it), or the list shown.
    val playable = remember(lib, filtered, songs, mode, path, searching, openAlbumTracks, artistTracks) {
        when {
            searching || mode == LibMode.SONGS -> songs
            openAlbumTracks != null -> openAlbumTracks
            artistTracks != null -> artistTracks
            mode == LibMode.FOLDERS -> tracksUnder(lib, path)
            else -> filtered
        }
    }
    // The letter bar: which letters the list shown has, and where each starts. Empty when that list has no letter bar.
    val songList = searching || mode == LibMode.SONGS
    val albumTop = !searching && mode == LibMode.ALBUMS && openAlbumTracks == null
    val artistTop = !searching && mode == LibMode.ARTISTS && artistTracks == null
    val jump = remember(songList, albumTop, artistTop, songs, albumList, artists, sort) {
        when {
            songList -> letterIndex(songs, songLetterKey(sort))
            albumTop -> letterIndex(albumList) { g -> if (sort == LibSort.ARTIST) albumArtistLine(g) else g.first().album }
            artistTop -> letterIndex(artists) { g -> g.name }
            else -> emptyList()
        }
    }
    val shownCount = when {
        songList -> songs.size
        albumTop -> albumList.size
        artistTop -> artists.size
        else -> 0
    }
    val showSort = songList || albumTop

    Column(modifier) {
        if (!granted) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(12.dp)).background(cs.secondaryContainer)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Allow CamDeck to see music saved on this tablet.", color = cs.onSecondaryContainer, fontSize = 14.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { launcher.launch(MusicPlayer.audioPermission()) }) { Text("Allow") }
            }
        }
        // The search box has the whole row; the five modes are one row of chips under it that scrolls sideways when they don't fit.
        OutlinedTextField(
            query, { query = it; AppState.touch() }, label = { Text("Search everything") }, singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            LibMode.entries.forEach { m ->
                FilterChip(
                    selected = mode == m && !searching,
                    onClick = { modeName = m.name; query = ""; openArtist = null; openAlbum = null },
                    label = { Text(m.label) }
                )
            }
        }
        // The song playing: open its album, its artist or its folder, like "Go to album" in other music players.
        val playingTrack = st.current
        if (playingTrack != null && lib.isNotEmpty()) {
            MpGoToRow(
                playingTrack,
                onAlbum = {
                    query = ""; modeName = LibMode.ALBUMS.name; openArtist = null; openAlbum = playingTrack.albumId
                    noteAlbum(playingTrack.albumId); AppState.touch()
                },
                onArtist = {
                    query = ""; modeName = LibMode.ARTISTS.name; openAlbum = null
                    openArtist = ArtistGroups.keyOf(albumArtistOf, playingTrack.albumId, playingTrack.artist); AppState.touch()
                },
                onFolder = {
                    query = ""; modeName = LibMode.FOLDERS.name; openArtist = null; openAlbum = null
                    path = playingTrack.folder.ifBlank { MusicPlayer.TABLET_ROOT }; AppState.touch()
                },
            )
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            val folderMode = mode == LibMode.FOLDERS && !searching
            val playLabel = when {
                !searching && openAlbumTracks != null -> "Play album"
                !searching && artistTracks != null -> "Play artist"
                folderMode && path.isNotEmpty() -> "Play folder"
                else -> "Play all"
            }
            Button(
                onClick = { MusicPlayer.setShuffle(false); MusicPlayer.playQueue(playable, 0, whole = true) },
                enabled = !locked && playable.isNotEmpty()
            ) { Text(playLabel) }
            OutlinedButton(
                onClick = { MusicPlayer.setShuffle(true); MusicPlayer.playQueue(playable, playable.indices.random(), whole = true) },
                enabled = !locked && playable.isNotEmpty()
            ) { Text("Shuffle") }
            if (showSort) {
                Box {
                    var sortOpen by remember { mutableStateOf(false) }
                    val label = if (songList) sort.songLabel else sort.albumLabel
                    TextButton(onClick = { sortOpen = true; AppState.touch() }) { Text("Sort: $label \u25BE") }
                    DropdownMenu(expanded = sortOpen, onDismissRequest = { sortOpen = false }) {
                        val choices = if (songList) LibSort.entries.toList() else listOf(LibSort.TITLE, LibSort.ARTIST)
                        choices.forEach { s ->
                            DropdownMenuItem(
                                text = { Text((if (s == sort) "\u2713 " else "") + if (songList) s.songLabel else s.albumLabel) },
                                onClick = { sortOpen = false; sortName = s.name },
                            )
                        }
                    }
                }
            }
            TextButton(onClick = { reload++ }, enabled = !loading) { Text(if (loading) "Loading\u2026" else "Refresh") }
            Text("${playable.size} tracks", color = cs.onSurfaceVariant, fontSize = 12.sp)
        }
        if (locked) Hint("Locked for Shabbos / Yom Tov: you can look through the library, but nothing can be played until it ends.")
        if (libStatus.isNotBlank() && libStatus != "Loading\u2026") Text(libStatus, color = Palette.Warn, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp))
        if (lib.isEmpty() && !loading) {
            Text(
                "No music yet. Copy audio files into the tablet's Music folder (USB cable, Google Drive or My Files), " +
                    "or add a network share in Settings \u2192 Music, then tap Refresh.",
                color = cs.onSurfaceVariant, fontSize = 14.sp, modifier = Modifier.padding(8.dp)
            )
        }
        if (mode == LibMode.FOLDERS && !searching && lib.isNotEmpty()) {
            MusicBreadcrumb(path) { path = it; AppState.touch() }
        }
        if (mode == LibMode.HOME && !searching && openAlbumTracks == null && lib.isNotEmpty()) {
            // The first page: every album from every source as a grid of covers. Tap a tile to open it.
            MpAlbumHome(
                albums, recent = recentAlbums, canPlay = !locked, modifier = Modifier.weight(1f).fillMaxWidth(),
                onOpen = { id -> noteAlbum(id); openAlbum = id; AppState.touch() },
                onPlay = { g -> noteAlbum(g.first().albumId); MusicPlayer.setShuffle(false); MusicPlayer.playQueue(g, 0, whole = true) },
            )
        } else Row(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(Modifier.weight(1f).fillMaxHeight(), state = listState) {
                when {
                    songList -> {
                        itemsIndexed(songs, key = { i, t -> "s${t.id}_$i" }) { i, t ->
                            val cur = currentId == t.id
                            MpTrackRow(t, cur, enabled = !locked, playing = cur && playingNow) { MusicPlayer.playQueue(songs, i) }
                        }
                    }
                    mode == LibMode.ARTISTS -> {
                        val split = artistSplit
                        val openAl = openAlbumTracks
                        val group = openArtistGroup
                        if (group == null || split == null) {
                            // The artists. Tap one to open it; the Play button plays all its songs, album by album.
                            itemsIndexed(artists, key = { i, g -> "r${g.key}_$i" }) { _, g ->
                                MpArtistRow(
                                    g.name, g.tracks, canPlay = !locked,
                                    onOpen = { openArtist = g.key; openAlbum = null; AppState.touch() },
                                    onPlay = { MusicPlayer.setShuffle(false); MusicPlayer.playQueue(g.tracks, 0, whole = true) }
                                )
                            }
                        } else if (openAl == null) {
                            // One artist: its albums, then its singles and other songs, song by song.
                            item(key = "back") {
                                MpBackRow("Artists", group.name) { openArtist = null; openAlbum = null; AppState.touch() }
                            }
                            itemsIndexed(split.albums, key = { i, g -> "da${g.first().albumId}_$i" }) { _, g ->
                                MpAlbumRow(
                                    g, canPlay = !locked,
                                    onOpen = { noteAlbum(g.first().albumId); openAlbum = g.first().albumId; AppState.touch() },
                                    onPlay = { noteAlbum(g.first().albumId); MusicPlayer.setShuffle(false); MusicPlayer.playQueue(g, 0, whole = true) }
                                )
                            }
                            if (split.singles.isNotEmpty()) {
                                item(key = "singles") { MpSectionLabel("Singles and other songs \u00B7 ${split.singles.size}") }
                                itemsIndexed(split.singles, key = { i, t -> "ds${t.id}_$i" }) { i, t ->
                                    val cur = currentId == t.id
                                    MpTrackRow(t, cur, enabled = !locked, playing = cur && playingNow) { MusicPlayer.playQueue(split.singles, i) }
                                }
                            }
                        } else {
                            // One album of the artist: its songs. Tap one to play it (and the rest of the album after it).
                            item(key = "back") {
                                MpBackRow(group.name, openAl.first().album.ifBlank { "Album" }) { openAlbum = null; AppState.touch() }
                            }
                            itemsIndexed(openAl, key = { i, t -> "dt${t.id}_$i" }) { i, t ->
                                val cur = currentId == t.id
                                MpTrackRow(t, cur, enabled = !locked, playing = cur && playingNow) { MusicPlayer.playQueue(openAl, i) }
                            }
                        }
                    }
                    mode == LibMode.ALBUMS -> {
                        val openAl = openAlbumTracks
                        if (openAl == null) {
                            itemsIndexed(albumList, key = { i, g -> "a${g.first().albumId}_$i" }) { _, g ->
                                MpAlbumRow(
                                    g, canPlay = !locked,
                                    onOpen = { noteAlbum(g.first().albumId); openAlbum = g.first().albumId; AppState.touch() },
                                    onPlay = { noteAlbum(g.first().albumId); MusicPlayer.setShuffle(false); MusicPlayer.playQueue(g, 0, whole = true) }
                                )
                            }
                        } else {
                            item(key = "back") {
                                MpBackRow("Albums", openAl.first().album.ifBlank { "Album" }) { openAlbum = null; AppState.touch() }
                            }
                            itemsIndexed(openAl, key = { i, t -> "dt${t.id}_$i" }) { i, t ->
                                val cur = currentId == t.id
                                MpTrackRow(t, cur, enabled = !locked, playing = cur && playingNow) { MusicPlayer.playQueue(openAl, i) }
                            }
                        }
                    }
                    mode == LibMode.HOME -> {
                        // An album opened from the Home grid (the grid itself is drawn above, outside this list): its songs.
                        val openAl = openAlbumTracks
                        if (openAl != null) {
                            item(key = "back") {
                                MpBackRow("Home", albumTileName(openAl.first().album)) { openAlbum = null; AppState.touch() }
                            }
                            itemsIndexed(openAl, key = { i, t -> "ht${t.id}_$i" }) { i, t ->
                                val cur = currentId == t.id
                                MpTrackRow(t, cur, enabled = !locked, playing = cur && playingNow) { MusicPlayer.playQueue(openAl, i) }
                            }
                        }
                    }
                    else -> {
                        if (path.isNotEmpty()) {
                            item(key = "up") {
                                MusicUpRow { path = pathSegments(path).dropLast(1).joinToString("/"); AppState.touch() }
                            }
                        }
                        items(view.folders, key = { "f" + it.path }) { f ->
                            MusicFolderRow(f) { path = f.path; AppState.touch() }
                        }
                        itemsIndexed(view.tracks, key = { i, t -> "t${t.id}_$i" }) { i, t ->
                            val cur = currentId == t.id
                            MpTrackRow(t, cur, enabled = !locked, playing = cur && playingNow) { MusicPlayer.playQueue(view.tracks, i) }
                        }
                    }
                }
            }
            // The A-Z bar, on long lists only.
            if (jump.size > 1 && shownCount > 30) {
                Spacer(Modifier.width(4.dp))
                MpLetterBar(
                    jump.map { it.first },
                    { l -> jump.firstOrNull { it.first == l }?.let { (_, at) -> scope.launch { listState.scrollToItem(at) } } },
                    Modifier.fillMaxHeight(),
                )
            }
        }
    }
}

/**
 * "Now playing: <title>" with Go to album / Go to artist / Go to folder, like the now-playing menu of other music players. Album is off
 * for a Zemer queue song that isn't in the library (no album), Folder for a song with no folder.
 */
@Composable
private fun MpGoToRow(t: MusicPlayer.Track, onAlbum: () -> Unit, onArtist: () -> Unit, onFolder: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            Bidi.ltrLine("\u266A " + t.title), color = cs.onSurfaceVariant, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(180.dp)
        )
        TextButton(onClick = onAlbum, enabled = t.albumId != 0L) { Text("Go to album") }
        TextButton(onClick = onArtist) { Text("Go to artist") }
        TextButton(onClick = onFolder, enabled = t.folder.isNotBlank() || !t.isZemer) { Text("Go to folder") }
    }
}
