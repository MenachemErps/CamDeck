# CamDeck music: work list (agent's own plan)

Started December 10, 2026. Status words: DONE (merged, CI passed), IN PROGRESS, TODO.
Nothing here has been tried on the Samsung tablet unless it says "tablet-tested".

## What good music players do (researched)
Poweramp, Musicolet, Symfonium, AIMP and VLC are the players most often recommended for music stored on the device.
What they share, and what CamDeck should copy:
- Library by tags: Albums, Artists (album artist), Genres, Years; albums play in disc then track order.
- Folder browsing as a second view, with a flat list of all folders and a tree; folders and files sorted in
  "natural" order (2 before 10).
- Numbers in file names ("01 - Title.mp3", "1-03 Title.flac") are used when tags have no track number.
- Multiple queues / resume per album (Musicolet), Up next editing (add next, add to end, remove, reorder).
- Long-press menu on every song / album / folder: Play, Play next, Add to queue, Go to album, Go to artist, Go to folder.
- Pinning albums to the top of Home (Spotify, Apple Music).
- Album covers: cover/folder picture in the folder, else the picture embedded in the file.
- Sort options per view (name, track, date added, duration) and a letter jump bar for long lists.
- One entry for an album that exists in several places (Symfonium, Plex merge duplicates).
- Tag editor and file operations (move, copy, rename) in Musicolet; CamDeck keeps the share read-only on purpose.

## Code layout (after PR 109)
- ui/MusicViews.kt: tile, big player (now-playing pane with Go to links), Bluetooth, settings, tab routing.
- ui/MusicLibrary.kt: the Library tab (two-row header, modes, sort, letter bar, All folders). ui/MusicRows.kt: rows, letter bar.
- ui/MusicQueue.kt: Up next. ui/MusicHome.kt: Home grid, pins, Continue listening.
- ui/MusicNav.kt: Go to album / artist / folder requests from the player to the Library.
- Pure Kotlin with unit tests: ui/ArtistGroups.kt (artists by album artist), ui/MusicFolders.kt FolderIndex (All folders),
  ui/AlbumMerge.kt (one entry per album across sources), ui/MusicRecent.kt (Continue listening), ui/MusicDrill.kt.
- ui/MusicBrowser.kt: folder tree, natural order, track numbers from names.
- music/MusicPlayer.kt: player, queue (moveInQueue, shuffle-aware enqueue) and library loading.
  music/NetTags.kt, NetShares.kt, MusicCache.kt, MusicPins.kt.

## Work items
1. DONE (PR 95): Natural sort for folders and songs; track order from file names when tags have none.
2. DONE (PR 96): Real track and disc numbers from MediaStore for tablet music.
2b. DONE (PR 97): Library lists in natural order; an artist plays album by album; recent albums saved off the main thread.
3. DONE (PR 99): Network share tags (title, artist, album, album artist, track/disc, length) over SMB, cached. Year not read yet.
3b. DONE (PR 99): Pin / unpin albums to the top of Home (long-press a tile).
3c. DONE (PR 99): NAS covers: named cover, else largest picture in folder, else embedded picture read over SMB.
4. DONE (PR 106): Album artist in Track (MediaStore album_artist on API 30+, network tags, saved queue, Media3 metadata).
4b. DONE (PR 107): Artists view grouped by album artist per album (ArtistGroups); Go to artist, Albums sort by artist and
    the Home tiles use the album artist; search also matches the album artist.
5. DONE (PR 109): One Home / Albums entry per album across sources (same album name and artist). The tablet copy plays,
   else the network copy, else Zemer; the tile says "Tablet +1". Pins, Continue listening and Go to album on any copy
   find the album. Albums with no artist are never merged.
6. DONE (PR 102): Sort menu (Songs: Title/Artist/Album/Length; Albums: Name/Artist) and A-Z letter bar (lists over 30).
   "Recently added" sort not done (no date-added in Track).
7. DONE (PR 98, 106): Play next / Add to queue; Remove, Move to play next, Move to end in Up next (MusicPlayer.moveInQueue,
   shuffle-aware). TODO: drag to reorder.
8. DONE (PR 103, moved in PR 108): Go to album / artist / folder, now under the song in the now-playing pane.
9. DONE (PR 101, 108): Folder rows show a cover; "All folders" lists every folder with songs by source (tablet, each share,
   Zemer).
10. DONE (PR 108): Library header in two rows (search behind an icon, Refresh in the menu); remove from / clear Continue
    listening. TODO: Continue listening also records Folders, Songs and Search.
11. TODO: Z1 Zemer album order (waits for the Diagnostics track-number line from the tablet).
12. TODO: Hebrew and English spellings of the same artist (ArtistGroups.key is the place to add it).
13. TODO: StrictMode guard for Media3; remove ZemerTile stub; hide Rip CDs behind "Paused features".
14. TODO: Read the unreviewed files (ZemerBrowse.kt, MusicStrip.kt).
15. TODO: Long-press menu on album and folder rows (Play next / Add to queue for a whole album or folder).

## To check on the tablet
- PR 99: camera video stays smooth while network tags are read; M4A/FLAC tags appear (TAG_LIMIT 6 MB in NetTags);
  covers for NAS albums without a picture file; a pin made before tags were read may need redoing.
- PR 101: folder covers appear.
- PR 102: Sort menu; letter bar jumps correctly (also Hebrew); lists start at top when switching.
- PR 106: Play next, Add to queue, Move to play next, Move to end, with shuffle on and off.
- PR 107: a "Various Artists" album is one artist; Go to artist on a compilation song opens Various Artists.
- PR 108: the search icon opens/closes the box and the keyboard; Go to links in the now-playing pane switch to Library and
  open the place; All folders lists the SMB share's folders; Remove from Continue listening and Clear.
- PR 109: an album on both the tablet and the NAS shows once ("Tablet +1") and plays the tablet copy; an old pin on the NAS
  copy still shows it pinned and Unpin removes it.

## GitHub connector rules (researched, GitHub REST docs)
- Requests one at a time, never in parallel.
- At least 1 second between writes (POST/PATCH/PUT/DELETE); stay well under about 80 content-creating requests a minute.
- On a rate-limit answer (403 or 429): if retry-after is given wait that long; if x-ratelimit-remaining is 0 wait until
  x-ratelimit-reset; otherwise wait at least 1 minute; then back off exponentially (1, 2, 4 min) and stop after 3 tries.
- A 403 that is not a rate limit (no retry-after, remaining not 0, no rate-limit message) is a permission error: never retry.
- After a write that returned nothing, read back first (the write may have happened) before writing again.
- Keep each write small (one file per commit worked when a large multi-file push failed).
- Observed: the connector stops answering after about 20 calls in one turn; re-running tool discovery and waiting helps.
- PR builds don't publish their compiler errors anywhere the connector can read; when one fails, re-read the change.
