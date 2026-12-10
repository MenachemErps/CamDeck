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
- Sort options per view (name, track, date added, duration) and a letter jump bar for long lists.
- Tag editor and file operations (move, copy, rename) in Musicolet; CamDeck keeps the share read-only on purpose.

## Work items
1. DONE (PR 95): Natural sort for folders and songs; track order from file names when tags have none
   (network files "01 - x.mp3", "1-03 x.flac", and titles like "01 - Name"). File: ui/MusicBrowser.kt.
2. DONE (PR 96): Real track and disc numbers from Android's media library (MediaStore "track" column) for tablet music,
   kept in the saved queue and the network index. File: music/MusicPlayer.kt.
2b. IN PROGRESS (PR 97): Library lists in natural order (albums, artists); an artist plays album by album in track
   order (before: title order); recent albums saved off the main thread (handoff item). File: ui/MusicViews.kt.
3. TODO: Network shares: read track number, album artist, year from the file tags during the scan (NetShares.kt), at
   background pace, cached per file size+date.
4. TODO: Album artist instead of first-artist for tablet/NAS albums (compilations stop splitting into many tiles).
5. TODO: One Home tile per album across sources (tablet, then NAS, then Zemer).
6. TODO: Letter jump bar on long lists; sort menu (Name / Track / Recently added / Duration).
7. TODO: "Play next" and "Add to queue" on every row (long-press menu), and remove/reorder in Up next.
8. TODO: "Go to folder" / "Go to album" / "Go to artist" from the now-playing screen.
9. TODO: Folder view: flat "All folders" list as well as the tree; folder cover from the first track's art.
10. TODO: Continue listening also records Folders, Songs and Search (handoff gap).
11. TODO: Z1 Zemer album order (waits for the Diagnostics track-number line from the tablet).
12. TODO: Hebrew and English spellings of the same artist.
13. TODO: StrictMode guard for Media3; remove ZemerTile stub; hide Rip CDs behind "Paused features".
    (noteAlbum main-thread write: fixed in PR 97.)
14. TODO: Read the unreviewed files (ZemerBrowse.kt, NetShares.kt, MusicStrip.kt). MusicViews.kt and MusicPlayer.kt now read in full.

## GitHub connector rules (researched, GitHub REST docs)
- Requests one at a time, never in parallel.
- At least 1 second between writes (POST/PATCH/PUT/DELETE); stay well under about 80 content-creating requests a minute.
- On a rate-limit answer (403 or 429): if retry-after is given wait that long; if x-ratelimit-remaining is 0 wait until
  x-ratelimit-reset; otherwise wait at least 1 minute; then back off exponentially (1, 2, 4 min) and stop after 3 tries.
- A 403 that is not a rate limit (no retry-after, remaining not 0, no rate-limit message) is a permission error: never retry.
- After a write that returned nothing, read back first (the write may have happened) before writing again.
- Push files together in one commit (push_files) rather than one request per file; read only the files needed.
- Observed: the connector stops answering after about 20 calls in one turn; re-running tool discovery and waiting helps.
