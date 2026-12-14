# Zemer songs: artists and albums in the Library

Found in the tablet test (2026-12-10): in the music player the Zemer Albums and Artists views were "a mess and not organised by album".

Status: compiles, and the naming and planning rules are unit-tested (`ZemerAlbumsTest`, `ZemerPlanTest`, `ZemerSyncPlanTest`, `ZemerNightReadsTest`). **Not run against the real Zemer app.** See "What decides whether it works" at the end.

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

## Songs that are slow to start, and how often Zemer is asked (Dec 13 and 14)

Reported on Dec 13: some Zemer songs took a very long time to start, and pausing and un-pausing got them going. The question was whether CamDeck saves too little and "reruns everything" every time, maybe after updates. Reported again on Dec 14, with a photo: **a Library album was started and the player showed the pause button, "Nothing playing" and 0:00 for minutes, and nothing played.** **I could not run this against the real Zemer app, so the cause is not confirmed**; what follows is what the code shows.

**What that picture means.** CamDeck sent Zemer the start (the song's id, then prepare and play). A Media3 remote controller shows a start as *pending* the moment it is sent (the pause button: "playing"; no title yet) and keeps showing it until Zemer's player service answers. So the screen means **Zemer had not answered**, not that CamDeck had not asked. CamDeck's own start path (`MusicPlayer.playZemerTracks` -> `ZemerRemote.playChain` -> `play`) was read in full on Dec 14 and is unchanged by the Dec 13 fixes except that it notes the time of the request.

**What was saved, and what was not.** Saved on the tablet: the song list (`zemer_lib3`), the albums learned (`zemer_albums`, 6000 songs), when each artist's queue was last read for albums (`zemer_probed`, so not again for 12 hours) and when each album was last searched (`zemer_albsearch`, 3 days). **Not remembered at all, before Dec 13: the big read of Zemer's library**: every album of Zemer's library (one request each), every approved artist's folder, a search for each artist (Zemer sends these to the internet), and a search for some albums. That read ran in full **every time CamDeck connected to Zemer (every app start, update and reboot), every 15 minutes after that, on the Sync button, and when the approved list changed**. Zemer answers those requests in the same process that has to find and start the song you just tapped, so a song tapped while the burst was running (in particular right after an update or reboot, when the first one ran at once) could take a very long time, or not start.

**Dec 13:** the saved list was trusted for six hours (age saved with it), the first automatic read waited 90 s after the app started, a read waited before each request while a song was starting, borrowing Zemer's queue to read albums was refused while a song was starting, the gate and the trim of the album's queue were no longer forgotten while a song was loading, and reading the queue's albums was limited to once a second.

**Dec 14, what was still wrong with that.** A read could still *begin* in the middle of the day: minutes after an update (the screenshot was taken about four minutes after one), or every half hour after a read that had a problem (a part that never answers kept `okAt` at 0, so each retry was a full burst). Waiting before each request can't stop a request that is already running, and a search can run for a minute inside Zemer. So:

- **The automatic read now only runs in the quiet hours, 2:00 to 5:59 AM** (`ZemerSyncPlan.quietHour`), about once a night (the saved list is older than six hours), or half an hour after a read that had a problem, again only at night. It still runs **at once, at any hour**, when the approved artists changed, when a Sync button is pressed, or when nothing was ever read (`everRead` is false: there is no list to show yet). Nothing about an update or a restart makes it run.
- The first automatic read after the app started still waits 90 s; a read still waits before each request while a song is starting or (automatic reads) music plays, for at most three minutes, then is put off and changes nothing.
- **The Sync button still reads at once** and waits only for a song that is starting. If you press Sync and then start a song while it is reading, the start can be slow for the same reason; wait for it to finish (the Sync line in Settings says "Syncing").
- The cost: **new songs added in Zemer show up the next morning** (or at once with Sync).

**A start that doesn't finish is no longer silent** (`ZemerRemote.watchStart`):
- after **10 s** the player says "Zemer is still finding this song…";
- after **30 s** it says "Zemer hasn't started this song yet. Press pause and then play, or open the Zemer app once." and **one line is written to Settings → Diagnostics** (the normal log, always on): how long ago it was asked for, what Zemer's player was doing (idle / loading / ready / ended), whether a song was loaded, how many songs were in its queue, and whether the library was being read from Zemer at the time;
- a song that took **10 s or more** to start is written down too ("A song took N s to start"); the note goes away when the song starts; pausing ends the wait.
These are the lines to send if it happens again. The *Zemer music* area of More logging adds the millisecond timings and what each read waited for.

**Still the same, so worth knowing:** a song that Zemer has to find on the internet is slow at Zemer's end and CamDeck can't change that; the fixes only remove what CamDeck added to it. If the 30 s line says the library was **not** being read and Zemer's player was loading with no song, the cause is on Zemer's side (its own search or sign-in), and the next place to look is what Zemer does with the id CamDeck sends (`search/<artist>/<song>` ids make Zemer run its search again before it can play).

## Limits
- Albums are only known for songs Zemer has built a queue for. Until then (a new artist, Zemer busy) the songs are under "Other songs"; the Sync line says how many.
- No track numbers: an album lists its songs alphabetically (Zemer's own albums keep their order).
- The album title is Zemer's / YouTube Music's: a single is an album of its own, with the single's title.
- Borrowing the idle queue changes what the Zemer app shows as its queue; it is cleared again. The tile may show the borrowed song, paused, for a few seconds.
- Trimming the queue needs Zemer's player to accept queue changes from a controller. If it doesn't, nothing is removed and the album plays on into the
  rest of the container, as before.
- The first Play of an artist's songs also reads that queue's albums, so it improves as you use it.
- The automatic read runs once a night at most; with music playing at 2 to 6 AM it waits (up to three minutes at a time) and tries again at the next 15-minute check. The Sync button runs at any time.

## What decides whether it works
None of this has been run against the real Zemer app. Two things decide it: (1) that the queue items Zemer builds for a song carry an album title, and (2) that its
session lets a controller remove items. If (1) is false, songs stay under "Other songs"; if (2) is false, albums play on into the rest of the artist.
The Diagnostics log shows "Synced: N songs ..., M without an album, took S s" and "Kept X of Y songs of the queue", which says which one it is.
