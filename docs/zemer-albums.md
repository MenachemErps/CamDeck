# Zemer songs: artists and albums in the Library

Found in the tablet test (2026-12-10): in the music player the Zemer Albums and Artists views were "a mess and not organised by album".

Status: compiles, and the naming and planning rules are unit-tested (`ZemerAlbumsTest`, `ZemerPlanTest`, `ZemerSyncPlanTest`). **Not run against the real Zemer app.** See "What decides whether it works" at the end.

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
  *without playing it* (`ZemerRemote.learnFrom`) to read the albums. That only happens while Zemer is idle (nothing playing, no song being started, nothing queued that
  somebody might want back, no Play all running); anything the user starts meanwhile is left alone. At most 6 queues per Sync.
- **Songs file themselves.** A song whose album isn't known yet is in the artist's "Other songs". As soon as its album is learned (while it plays, or at
  the next Sync) it moves into that album, under Folders (Zemer -> artist -> album), in Albums and in Artists.
- **An album plays as that album.** Once Zemer has built the queue for a start, CamDeck removes the songs that are not in the list that was played
  (`ZemerPlan.allowedIn`, `ZemerRemote.trim`, handed over by `MusicPlayer.playZemerTracks`), so Next, Previous, shuffle and Up next stay inside the album.
  Playing an artist keeps all of that artist's songs; songs of unapproved artists never stay in the queue.
- **Play album starts at the first song as listed** when songs have no track numbers (Zemer gives none for these albums), instead of at an arbitrary song.

## Songs that are slow to start, and how often Zemer is asked (Dec 13)

Reported: some Zemer songs took a very long time to start, and pausing and un-pausing got them going. The question was whether CamDeck saves too little and "reruns everything" every time, maybe after updates. **I could not run this against the real Zemer app, so the cause of the slow starts is not confirmed**; these are the things the code shows, and each is fixed whether or not it was *the* cause. Switch on **Settings -> Diagnostics -> More logging -> Zemer music** and the log says how many milliseconds each song took to start and what the library was doing at the time.

**What was saved, and what was not.** Saved on the tablet: the song list (`zemer_lib3`), the albums learned (`zemer_albums`, 6000 songs), when each artist's queue was last read for albums (`zemer_probed`, so not again for 12 hours) and when each album was last searched (`zemer_albsearch`, 3 days). **Not remembered at all: the big read of Zemer's library**: every album of Zemer's library (one request each), every approved artist's folder, a search for each artist (Zemer sends these to the internet), and a search for some albums. That read ran in full **every time CamDeck connected to Zemer (every app start, update and reboot), every 15 minutes after that, on the Sync button, and when the approved list changed**. Zemer answers those requests in the same process that has to find and start the song you just tapped, so a song tapped while the burst was running (in particular right after an update or reboot, when the first one runs at once) could take a long time to start.

**What changed:**
- **The list is read from Zemer only when it is due** (`ZemerSyncPlan.due`): when the saved list is six hours old, when the approved artists changed (the saved copy remembers which ones it was read for), when a Sync button is pressed, or half an hour after a read that had a problem. The 15-minute check still runs but only decides; with a fresh list it asks Zemer nothing. How old the list is is saved with it, so an update or a reboot doesn't start over. (A list saved by an older version has no age, so the first read after this update is due, once.)
- **The first automatic read after the app started waits until it has run for a minute and a half.**
- **A read leaves Zemer alone while a song is starting** (asked for in the last minute, or Zemer is waiting for its data), and an automatic read also while music plays: it waits before each request (checking every two seconds, at most three minutes) and then puts itself off. A read that is put off changes nothing (what it had read is thrown away, not half-applied; the times of album searches are only kept once the list they went into has been saved) and is tried again later. The Sync button waits only for a song that is starting; if the music keeps it waiting, the screen says so.
- **Borrowing Zemer's queue to read albums is refused while a song is starting.** Before, the check was only "nothing is playing", and a song that was still loading doesn't count as playing: the borrowing then replaced the song that was about to play with another one and set it not-playing, which is exactly what "pause and un-pause gets it going" looks like. Pressing play, next, previous or a song of Up next also ends a borrowing in progress.
- **The gate and the trim of the album's queue are no longer forgotten while a song is loading.** `enforce` forgot that CamDeck had started the playback whenever it saw Zemer's player idle with nothing playing, which can be the case for several seconds while a song loads. That dropped the approved-artist gate (for a song that then started), the trim that keeps an album to its own songs, and a Play all that was set up for it (it would not move on to the next album). It now keeps them for a minute after a song is asked for.
- **Reading the queue's albums is limited to once a second.** Zemer builds a queue a song at a time and every step is an event; each event read up to 800 songs on the main thread and touched the list of learned albums for each, which is quadratic work in the seconds a song starts, and each change of the learned albums made the library file its whole list again. The read that runs sees the queue as it is then, so nothing is missed.

**Still the same, so worth knowing:** the first start of a song that Zemer has to find on the internet is slow at Zemer's end and CamDeck can't change that; this only removes what CamDeck added to it. Events during a start are logged, not guessed at: with More logging on you can see `A song was asked for (play)` and later `The song is playing, 4300 ms after it was asked for`, and, if it happened, `An album read was refused: a song is starting` or `Reading Zemer waits: a song is starting`.

## Limits
- Albums are only known for songs Zemer has built a queue for. Until then (a new artist, Zemer busy) the songs are under "Other songs"; the Sync line says how many.
- No track numbers: an album lists its songs alphabetically (Zemer's own albums keep their order).
- The album title is Zemer's / YouTube Music's: a single is an album of its own, with the single's title.
- Borrowing the idle queue changes what the Zemer app shows as its queue; it is cleared again. The tile may show the borrowed song, paused, for a few seconds.
- Trimming the queue needs Zemer's player to accept queue changes from a controller. If it doesn't, nothing is removed and the album plays on into the
  rest of the container, as before.
- The first Play of an artist's songs also reads that queue's albums, so it improves as you use it.
- With music playing for hours, the automatic read doesn't run (the Sync button still does, and runs once the music is paused or stopped); new songs in Zemer then show up late.

## What decides whether it works
None of this has been run against the real Zemer app. Two things decide it: (1) that the queue items Zemer builds for a song carry an album title, and (2) that its
session lets a controller remove items. If (1) is false, songs stay under "Other songs"; if (2) is false, albums play on into the rest of the artist.
The Diagnostics log shows "Synced: N songs ..., M without an album" and "Kept X of Y songs of the queue", which says which one it is.
