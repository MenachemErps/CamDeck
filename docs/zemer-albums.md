# Zemer songs: artists and albums in the Library

Found in the tablet test (2026-12-10): in the music player the Zemer Albums and Artists views were "a mess and not organised by album".

Status: compiles, and the naming and planning rules are unit-tested (`ZemerAlbumsTest`, `ZemerPlanTest`). **Not run against the real Zemer app.** See "What decides whether it works" at the end.

## Why it was a mess
- **Zemer's lists carry no album.** Songs that come from Zemer's search or an artist's folder have a title, artists and a picture, and nothing else
  (read from Zemer's source: those items are built without an album title). The first version therefore put every such song of an artist into one
  "Other songs" album.
- **Artists were split by credit line.** A song by "A, B" made a separate "A, B" row in the Artists view next to "A" and "B".
- **Playing an album played the whole search.** Zemer queues a whole container (a search has every album of the artist in it), so tapping one song of an
  album went on to songs of other albums.

## What changed
- **One row per approved artist.** A song is filed under its *owner*: the first credited artist that is approved (`ZemerNames.ownerKey`). The guest
  on a song is no longer shown in the row.
- **Albums are learned from Zemer's queue.** The queue Zemer builds to play a song *does* carry the album title. CamDeck remembers song -> album
  (`ZemerAlbums`, kept on the tablet, 6000 songs) from any queue Zemer holds, and after each Sync it has Zemer build the queue of each artist's songs
  *without playing it* (`ZemerRemote.learnFrom`) to read the albums. That only happens while Zemer is idle (nothing playing, nothing queued that
  somebody might want back, no Play all running); anything the user starts meanwhile is left alone. At most 6 queues per Sync.
- **Songs file themselves.** A song whose album isn't known yet is in the artist's "Other songs". As soon as its album is learned (while it plays, or at
  the next Sync) it moves into that album, under Folders (Zemer -> artist -> album), in Albums and in Artists.
- **An album plays as that album.** Once Zemer has built the queue for a start, CamDeck removes the songs that are not in the list that was played
  (`ZemerPlan.allowedIn`, `ZemerRemote.trim`, handed over by `MusicPlayer.playZemerTracks`), so Next, Previous, shuffle and Up next stay inside the album.
  Playing an artist keeps all of that artist's songs; songs of unapproved artists never stay in the queue.
- **Play album starts at the first song as listed** when songs have no track numbers (Zemer gives none for these albums), instead of at an arbitrary song.

## Limits
- Albums are only known for songs Zemer has built a queue for. Until then (a new artist, Zemer busy) the songs are under "Other songs"; the Sync line says how many.
- No track numbers: an album lists its songs alphabetically (Zemer's own albums keep their order).
- The album title is Zemer's / YouTube Music's: a single is an album of its own, with the single's title.
- Borrowing the idle queue changes what the Zemer app shows as its queue; it is cleared again. The tile may show the borrowed song, paused, for a few seconds.
- Trimming the queue needs Zemer's player to accept queue changes from a controller. If it doesn't, nothing is removed and the album plays on into the
  rest of the container, as before.
- The first Play of an artist's songs also reads that queue's albums, so it improves as you use it.

## What decides whether it works
None of this has been run against the real Zemer app. Two things decide it: (1) that the queue items Zemer builds for a song carry an album title, and (2) that its
session lets a controller remove items. If (1) is false, songs stay under "Other songs"; if (2) is false, albums play on into the rest of the artist.
The Diagnostics log shows "Synced: N songs ..., M without an album" and "Kept X of Y songs of the queue", which says which one it is.
