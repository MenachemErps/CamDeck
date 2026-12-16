package app.camdeck.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.camdeck.AppState
import app.camdeck.data.Prefs
import app.camdeck.music.AlbumCopies
import app.camdeck.music.MusicPlayer
import app.camdeck.zemer.ZemerNames
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ------------------------------------------------------------------ library (moved out of MusicViews.kt)
//
// Material 3 pass (Dec 16): Play all / Shuffle / Sort / View keep the 48 dp touch area of a Material button (they were squeezed to
// 36 dp), Play all and Shuffle have their icons, Sort and View have a drop-down arrow and their menus mark the choice with a check icon
// (they used text glyphs), the search box has a search icon, the empty library has an icon over its text, and the text uses the theme's
// type roles instead of fixed sizes.

private enum class LibMode(val label: String) { HOME("Home"), FOLDERS("Folders"), ARTISTS("Artists"), SONGS("Songs"), ALBUMS("Albums") }

/** How the Songs (and search) list and the Albums list are sorted, like the sort menu of other music players. */
private enum class LibSort(val songLabel: String, val albumLabel: String) {
    TITLE("Title", "Album name"), ARTIST("Artist", "Artist"), ALBUM("Album", "Album name"), LENGTH("Length (longest first)", "Album name")
}

/** The buttons of the action row: no extra vertical padding (the default made the row as tall as two); the 48 dp touch area stays. */
private val CompactButton = PaddingValues(horizontal = 14.dp, vertical = 0.dp)

/**
 * The artist a song is sorted under in the Songs list: its own artist, which is what its row shows. The Artists view groups by
 * album artist instead (see [ArtistGroups]).
 */
private fun songArtist(t: MusicPlayer.Track): String = t.artist.trim().ifBlank { ArtistGroups.UNKNOWN }

/** Where a song is, best first: the tablet (no connection needed), a network share, Zemer. Orders All folders and album copies. */
private fun sourceRank(t: MusicPlayer.Track): Int = if (t.isZemer) 2 else if (t.isNetwork) 1 else 0

/**
 * What makes two albums copies of one album for [AlbumMerge]: the same name and the same artist line, ignoring case and spacing.
 * None for songs with no album, Zemer's "Other songs" or no artist.
 */
private fun albumMergeKey(g: List<MusicPlayer.Track>): String? {
    val first = g.first()
    val name = first.album.trim()
    if (first.albumId == ArtistGroups.NO_ALBUM || name.isEmpty() || name.equals(ZemerNames.OTHER, ignoreCase = true)) return null
    val artist = albumArtistLine(g)
    if (artist.isBlank()) return null
    return ArtistGroups.key(name) + "\u0000" + ArtistGroups.key(artist)
}

/** One list of songs per album, each in its own track order. */
private fun albumGroups(tracks: List<MusicPlayer.Track>): List<List<MusicPlayer.Track>> =
    tracks.groupBy { it.albumId }.values.map { g -> albumSorted(g) }

/**
 * Copies of one album in several places merged into one ([AlbumMerge]). [bySongs]: also compare the songs, so the copy kept is the
 * best COMPLETE one (one song on the tablet doesn't hide the whole album on the NAS or in Zemer); without it, by place only.
 */
private fun mergeAlbums(groups: List<List<MusicPlayer.Track>>, bySongs: Boolean): AlbumMerge.Result<List<MusicPlayer.Track>> {
    val songs: (List<MusicPlayer.Track>) -> List<String> = if (bySongs) { g -> g.map { it.title } } else { _ -> emptyList() }
    return AlbumMerge.merge(groups, id = { it.first().albumId }, key = ::albumMergeKey, rank = { sourceRank(it.first()) }, songs = songs)
}

/** Tells [AlbumCopies] which albums are copies of which, for covers (a tablet copy with no picture shows its Zemer or NAS copy's). */
private fun publishCopies(groups: List<List<MusicPlayer.Track>>, m: AlbumMerge.Result<List<MusicPlayer.Track>>) {
    val firstOf = HashMap<Long, MusicPlayer.Track>()
    for (g in groups) firstOf[g.first().albumId] = g.first()
    val byId = HashMap<Long, List<MusicPlayer.Track>>()
    for ((keptId, hidden) in m.hiddenOf) {
        val members = (listOf(keptId) + hidden.map { it.first().albumId }).mapNotNull { firstOf[it] }
        for (t in members) byId[t.albumId] = members.filter { it.albumId != t.albumId }
    }
    AlbumCopies.set(byId, groups.map { it.first() })
    // Why an album plays from Zemer although the tablet or the NAS has it: lines in Settings -> Diagnostics only ([PlaySourceLog]).
    // In its own try, so a problem there can never make the library fall back to the quick merge.
    try { PlaySourceLog.report(groups, m) } catch (_: Throwable) {}
}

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

/** Every folder that holds songs, by source (tablet, network shares, Zemer); see [FolderIndex]. */
private fun folderSections(lib: List<MusicPlayer.Track>): List<FolderIndex.Section<MusicPlayer.Track>> =
    FolderIndex.sections(
        lib,
        folderOf = { it.folder.ifBlank { MusicPlayer.TABLET_ROOT } },
        rank = ::sourceRank,
        order = { albumSorted(it) },
    )

/**
 * Music saved on the tablet, on the network shares set up in Settings \u2192 Music, and the songs of the artists approved in Zemer.
 * Opens on Home: every album from every source as one scrolling grid of cover tiles, with pinned albums and the albums opened or played
 * most recently on top (tap one to open the album and pick a song). Artists, Songs and Albums are flat lists, except that tapping an
 * artist opens its albums and singles, and tapping an album opens its songs; a tapped song plays on through the list it was tapped in.
 *
 * Folders is a file browser. Its View menu (one small button, like the "View" and "Sort by" menus of a PC's file manager) chooses:
 *  - Folders, like a PC (the default): "This tablet", each network share and Zemer at the top, then their real folders, folders first,
 *    then the files in the folder by file name ("2" before "10"), each shown by its file name with the song's title and artist under
 *    it. Nothing is grouped by artist or album. Zemer gives no files, so its songs stay filed as Zemer \u203A artist \u203A album;
 *  - All folders with music: every folder that holds songs, grouped by source, with its cover (tap one to open it in the tree);
 *  - the songs of a folder by file name or by track number.
 *
 * An album that is in several places (tablet, share, Zemer) is shown once ([AlbumMerge]) in Home, Albums, Artists and Songs. The copy
 * that shows and plays is the best complete one: the tablet's when it has the whole album, else the network share's, else Zemer's
 * (Dec 14: before, the tablet always won, so one downloaded song hid the whole album). Which copy is kept is decided on the whole
 * library, not on the search results. Folders always shows every file where it is.
 *
 * The top is kept small, so the list gets the room: one row with the five views and a search button (the search box only opens when
 * asked for, and replaces that row while it is open), and one row with Play all / Shuffle, Sort (Songs and Albums) or View (Folders)
 * and the track count, with Refresh in its menu. Go to album / artist / folder are under the song in the now-playing pane
 * and arrive here through [MusicNav].
 *
 * Artists are grouped by album artist, decided per album ([ArtistGroups]). The long lists (Songs, Albums, Artists) have an A-Z
 * letter bar on the side; tap a letter (or drag along the bar) to jump there.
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
    val navRequest by MusicNav.request.collectAsState()
    val locked = st.lockUntil != null
    val currentId = st.current?.id
    val playingNow = st.playing
    LaunchedEffect(reload) {
        if (!MusicPlayer.libraryLoaded || reload > 0) MusicPlayer.loadLibrary(context, force = reload > 0)
    }
    var query by rememberSaveable { mutableStateOf("") }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var modeName by rememberSaveable { mutableStateOf(LibMode.HOME.name) }
    val mode = LibMode.entries.firstOrNull { it.name == modeName } ?: LibMode.HOME
    var sortName by rememberSaveable { mutableStateOf(LibSort.TITLE.name) }
    val sort = LibSort.entries.firstOrNull { it.name == sortName } ?: LibSort.TITLE
    var path by rememberSaveable { mutableStateOf("") }
    // Folders: the tree (path) or the flat list of every folder.
    var allFolders by rememberSaveable { mutableStateOf(false) }
    // Folders: a folder's songs by file name, like a PC (the default), or by track number.
    var folderByName by rememberSaveable { mutableStateOf(true) }
    // Drill-down: tap an artist to see its albums and singles, tap an album to see its songs, tap a song to play it.
    // openArtist is the artist's ArtistGroups key.
    var openArtist by rememberSaveable { mutableStateOf<String?>(null) }
    var openAlbum by rememberSaveable { mutableStateOf<Long?>(null) }
    // The albums opened or played most recently (newest first), kept on the tablet. Written off the main thread.
    var recentIds by remember { mutableStateOf(RecentAlbums.fromCsv(Prefs.getCache("music_recent").orEmpty())) }
    val scope = rememberCoroutineScope()
    val saveRecent: (List<Long>) -> Unit = { updated ->
        recentIds = updated
        scope.launch(Dispatchers.IO) {
            try { Prefs.putCache("music_recent", RecentAlbums.toCsv(updated)) } catch (_: Exception) {}
        }
    }
    val noteAlbum: (Long) -> Unit = { id -> saveRecent(RecentAlbums.touch(recentIds, id)) }
    val listState = rememberLazyListState()
    val cs = MaterialTheme.colorScheme
    val type = MaterialTheme.typography

    val searching = query.isNotBlank()
    // Lower-cased once per library, not once per track on every key press.
    val searchText = remember(lib) { lib.map { "${it.title}\n${it.artist}\n${it.albumArtist}\n${it.album}\n${it.folder}\n${it.file}".lowercase() } }
    val filtered = remember(lib, searchText, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) lib else lib.filterIndexed { i, _ -> q in searchText[i] }
    }
    // Which copy of an album shows and plays, decided on the whole library so it doesn't change while typing a search. Comparing the
    // songs of every copy takes a moment on a big library, so it is worked out off the main thread; until it is ready the quick rule
    // (by place only, as before) is used. A failure keeps the quick rule.
    val allGroups = remember(lib) { albumGroups(lib) }
    val quickMerge = remember(allGroups) { mergeAlbums(allGroups, bySongs = false) }
    val fullMerge by produceState<AlbumMerge.Result<List<MusicPlayer.Track>>?>(null, allGroups) {
        value = try {
            withContext(Dispatchers.Default) { mergeAlbums(allGroups, bySongs = true).also { publishCopies(allGroups, it) } }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }
    val decided = fullMerge ?: quickMerge
    // Albums in natural name order ("Vol. 2" before "Vol. 10"), each album in its own track order, without the hidden copies.
    val merged = remember(filtered, decided) {
        val groups = albumGroups(filtered)
            .filter { !decided.isHidden(it.first().albumId) }
            .sortedWith { a, b -> NaturalOrder.compare(a.first().album, b.first().album) }
        AlbumMerge.Result(groups, decided.aliasOf, decided.copies, decided.hiddenOf)
    }
    val albums = merged.albums
    // The songs without the hidden copies, for every view except Folders (which shows the files where they are).
    val unique = remember(filtered, merged) {
        if (merged.aliasOf.isEmpty()) filtered else filtered.filter { !merged.isHidden(it.albumId) }
    }
    val songs = remember(unique, sort) { sortSongs(unique, sort) }
    // A folder that no longer exists (after Refresh or removing a share): back to the top.
    val view = remember(lib, path, folderByName) { folderView(lib, path, byFile = folderByName) }
    LaunchedEffect(view, path) { if (path.isNotEmpty() && view.folders.isEmpty() && view.tracks.isEmpty() && lib.isNotEmpty()) path = "" }
    val showAllFolders = mode == LibMode.FOLDERS && allFolders && !searching
    val sections = remember(lib, showAllFolders) { if (showAllFolders) folderSections(lib) else emptyList() }
    // The Albums list in the chosen order (by artist, or by name).
    val albumList = remember(albums, sort) { if (sort == LibSort.ARTIST) albumsByArtist(albums) else albums }
    // The recent albums that still exist, newest first (an entry saved for a hidden copy shows the album it is merged into).
    val recentAlbums = remember(albums, recentIds, merged) {
        val byId = albums.associateBy { it.first().albumId }
        recentIds.map { merged.resolve(it) }.distinct().mapNotNull { byId[it] }
    }
    // Each album's album artist, from the whole library so that a search never moves a song to another artist.
    val albumArtistOf = remember(lib) { ArtistGroups.albumArtists(lib, albumId = { it.albumId }, albumArtist = { it.albumArtist }) }
    val artists = remember(unique, albumArtistOf) {
        ArtistGroups.group(unique, albumArtistOf, albumId = { it.albumId }, artist = { it.artist }, inGroup = artistOrder)
    }
    // Go to album / artist / folder from the now-playing pane: open that place here, once the library is loaded.
    LaunchedEffect(navRequest, lib.isNotEmpty()) {
        val r = navRequest ?: return@LaunchedEffect
        if (lib.isEmpty()) return@LaunchedEffect
        query = ""
        searchOpen = false
        when (val t = r.target) {
            is MusicNav.Target.Album -> {
                val id = merged.resolve(t.albumId)
                modeName = LibMode.ALBUMS.name; openArtist = null; openAlbum = id; noteAlbum(id)
            }
            is MusicNav.Target.Artist -> {
                modeName = LibMode.ARTISTS.name; openAlbum = null; openArtist = ArtistGroups.keyOf(albumArtistOf, t.albumId, t.artist)
            }
            is MusicNav.Target.Folder -> {
                modeName = LibMode.FOLDERS.name; allFolders = false; openArtist = null; openAlbum = null; path = t.path
            }
        }
        MusicNav.consume(r)
    }
    // The open artist (its songs), its albums and singles, and the open album (its songs). Null when nothing is open.
    val openArtistKey = openArtist
    val openAlbumId = openAlbum?.let { merged.resolve(it) }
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
    LaunchedEffect(modeName, openArtistKey, openAlbumId, path, sortName, allFolders, folderByName) { listState.scrollToItem(0) }
    // What "Play all" / "Shuffle" play: the open album or artist, the open folder (and everything below it), or the list shown.
    val playable = remember(lib, unique, songs, mode, path, searching, openAlbumTracks, artistTracks, showAllFolders, folderByName) {
        when {
            searching || mode == LibMode.SONGS -> songs
            openAlbumTracks != null -> openAlbumTracks
            artistTracks != null -> artistTracks
            mode == LibMode.FOLDERS -> tracksUnder(lib, if (showAllFolders) "" else path, byFile = folderByName && !showAllFolders)
            else -> unique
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
    // The check icon that marks the current choice in the Sort and View menus.
    val chosen: @Composable () -> Unit = { Icon(Icons.Filled.Check, contentDescription = "Selected") }

    Column(modifier) {
        if (!granted) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(MaterialTheme.shapes.medium).background(cs.secondaryContainer)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Allow CamDeck to see music saved on this tablet.", color = cs.onSecondaryContainer, style = type.bodyMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { launcher.launch(MusicPlayer.audioPermission()) }) { Text("Allow") }
            }
        }
        // Row 1: the five views and the search button; while searching, the search box and a close button instead.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (searchOpen || searching) {
                val focus = remember { FocusRequester() }
                OutlinedTextField(
                    query, { query = it; AppState.touch() }, placeholder = { Text("Search songs, artists, albums, folders") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    singleLine = true, modifier = Modifier.weight(1f).focusRequester(focus)
                )
                LaunchedEffect(Unit) { try { focus.requestFocus() } catch (_: Exception) {} }
                IconButton(onClick = { query = ""; searchOpen = false; AppState.touch() }) {
                    Icon(Icons.Filled.Close, contentDescription = "Close search")
                }
            } else {
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically
                ) {
                    LibMode.entries.forEach { m ->
                        FilterChip(
                            selected = mode == m,
                            onClick = { modeName = m.name; openArtist = null; openAlbum = null; AppState.touch() },
                            label = { Text(m.label) }
                        )
                    }
                }
                IconButton(onClick = { searchOpen = true; AppState.touch() }) {
                    Icon(Icons.Filled.Search, contentDescription = "Search")
                }
            }
        }
        // Row 2: what to play, how to sort or show it, the count; Refresh in the menu.
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically
            ) {
                val folderMode = mode == LibMode.FOLDERS && !searching
                val playLabel = when {
                    !searching && openAlbumTracks != null -> "Play album"
                    !searching && artistTracks != null -> "Play artist"
                    folderMode && !allFolders && path.isNotEmpty() -> "Play folder"
                    else -> "Play all"
                }
                Button(
                    onClick = { MusicPlayer.setShuffle(false); MusicPlayer.playQueue(playable, 0, whole = true) },
                    enabled = !locked && playable.isNotEmpty(), contentPadding = CompactButton
                ) {
                    Icon(MusicIcons.Play, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(playLabel)
                }
                OutlinedButton(
                    onClick = { MusicPlayer.setShuffle(true); MusicPlayer.playQueue(playable, playable.indices.random(), whole = true) },
                    enabled = !locked && playable.isNotEmpty(), contentPadding = CompactButton
                ) {
                    Icon(MusicIcons.Shuffle, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text("Shuffle")
                }
                if (showSort) {
                    Box {
                        var sortOpen by remember { mutableStateOf(false) }
                        val label = if (songList) sort.songLabel else sort.albumLabel
                        TextButton(onClick = { sortOpen = true; AppState.touch() }, contentPadding = CompactButton) {
                            Text("Sort: $label")
                            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
                        }
                        DropdownMenu(expanded = sortOpen, onDismissRequest = { sortOpen = false }) {
                            val choices = if (songList) LibSort.entries.toList() else listOf(LibSort.TITLE, LibSort.ARTIST)
                            choices.forEach { s ->
                                DropdownMenuItem(
                                    text = { Text(if (songList) s.songLabel else s.albumLabel) },
                                    trailingIcon = if (s == sort) chosen else null,
                                    onClick = { sortOpen = false; sortName = s.name },
                                )
                            }
                        }
                    }
                }
                if (folderMode) {
                    // One small View button, like the View / Sort by menu of a PC's file manager.
                    Box {
                        var viewOpen by remember { mutableStateOf(false) }
                        TextButton(onClick = { viewOpen = true; AppState.touch() }, contentPadding = CompactButton) {
                            Text("View")
                            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
                        }
                        DropdownMenu(expanded = viewOpen, onDismissRequest = { viewOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Folders, like a PC") }, trailingIcon = if (!allFolders) chosen else null,
                                onClick = { viewOpen = false; allFolders = false },
                            )
                            DropdownMenuItem(
                                text = { Text("All folders with music") }, trailingIcon = if (allFolders) chosen else null,
                                onClick = { viewOpen = false; allFolders = true },
                            )
                            if (!allFolders) {
                                DropdownMenuItem(
                                    text = { Text("Songs by file name") }, trailingIcon = if (folderByName) chosen else null,
                                    onClick = { viewOpen = false; folderByName = true },
                                )
                                DropdownMenuItem(
                                    text = { Text("Songs by track number") }, trailingIcon = if (!folderByName) chosen else null,
                                    onClick = { viewOpen = false; folderByName = false },
                                )
                            }
                        }
                    }
                }
                Text(
                    if (loading) "Loading\u2026" else "${playable.size} tracks",
                    color = cs.onSurfaceVariant, style = type.labelMedium, modifier = Modifier.padding(start = 4.dp)
                )
            }
            Box {
                var moreOpen by remember { mutableStateOf(false) }
                IconButton(onClick = { moreOpen = true; AppState.touch() }) { Icon(Icons.Filled.MoreVert, contentDescription = "More") }
                DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(if (loading) "Loading\u2026" else "Refresh library") }, enabled = !loading,
                        onClick = { moreOpen = false; reload++ },
                    )
                    if (recentIds.isNotEmpty()) {
                        DropdownMenuItem(text = { Text("Clear Continue listening") }, onClick = { moreOpen = false; saveRecent(emptyList()) })
                    }
                }
            }
        }
        if (locked) Hint("Locked for Shabbos / Yom Tov: you can look through the library, but nothing can be played until it ends.")
        if (libStatus.isNotBlank() && libStatus != "Loading\u2026") Text(libStatus, color = Palette.Warn, style = type.bodySmall, modifier = Modifier.padding(bottom = 6.dp))
        if (lib.isEmpty() && !loading) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(MusicIcons.Note, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(48.dp))
                Spacer(Modifier.height(8.dp))
                Text(
                    "No music yet. Copy audio files into the tablet's Music folder (USB cable, Google Drive or My Files), " +
                        "or add a network share in Settings \u2192 Music, then tap Refresh library in the \u22EE menu.",
                    color = cs.onSurfaceVariant, style = type.bodyMedium, textAlign = TextAlign.Center
                )
            }
        }
        if (mode == LibMode.FOLDERS && !searching && !allFolders && lib.isNotEmpty()) {
            MusicBreadcrumb(path) { path = it; AppState.touch() }
        }
        if (mode == LibMode.HOME && !searching && openAlbumTracks == null && lib.isNotEmpty()) {
            // The first page: every album from every source as a grid of covers. Tap a tile to open it.
            MpAlbumHome(
                albums, merged = merged, recent = recentAlbums, canPlay = !locked, modifier = Modifier.weight(1f).fillMaxWidth(),
                onOpen = { id -> noteAlbum(id); openAlbum = id; AppState.touch() },
                onPlay = { g -> noteAlbum(g.first().albumId); MusicPlayer.setShuffle(false); MusicPlayer.playQueue(g, 0, whole = true) },
                onForget = { id -> saveRecent(RecentAlbums.remove(recentIds, id, merged::resolve)) },
                onClearRecent = { saveRecent(emptyList()) },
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
                    showAllFolders -> {
                        // Every folder that holds songs, under its source. Tap one to open it in the tree.
                        sections.forEach { s ->
                            item(key = "fs_" + s.root) { MpSectionLabel(folderSectionLabel(Bidi.ltrLine(s.root), s.folders.size)) }
                            items(s.folders, key = { "fa_" + it.path }) { f ->
                                MpFolderAlbumRow(
                                    f, canPlay = !locked,
                                    onOpen = { path = f.path; allFolders = false; AppState.touch() },
                                    onPlay = { MusicPlayer.setShuffle(false); MusicPlayer.playQueue(f.tracks, 0, whole = true) },
                                )
                            }
                        }
                    }
                    else -> {
                        // The folder tree, like a PC: Up, the folders (in natural order), then the files of this folder.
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
                            MpTrackRow(t, cur, enabled = !locked, playing = cur && playingNow, asFile = folderByName) {
                                MusicPlayer.playQueue(view.tracks, i)
                            }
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
