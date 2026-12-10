# Zemer in the CamDeck music player

CamDeck can use the **Zemer** app (a YouTube Music client with an approved-artist list) installed on the same tablet as a music source, with CamDeck's
own PIN in front. It is part of the music player, not a separate screen or tile.

Status: it compiles and its rules are unit-tested (see the pull request). **It has not been run against the real Zemer app by the author.** The first test on
the tablet (2026-12-10) showed Zemer's Artists, Albums and Playlists lists empty and no way to approve an artist; this version addresses that (below).

## Where things are
- **Music player** (tap the music tile): tabs **Library**, **Up next**, **Zemer**, **Rip CDs**, **Bluetooth**. Things you use while listening or ripping.
- **Settings → Music**: the music tile, the Shabbos / Yom Tov lock, network music, and **Zemer** (switch it on, the **Zemer PIN**, the approved artists, options).
  The PIN and the other settings are deliberately **not** in the player.
- **Settings → Rip CDs**: where ripped music is saved and how discs are read. Ripping itself is the player's Rip CDs tab (see `cd-ripper.md`).

## What it does
- **Approved artists are ordinary albums.** Their songs appear in the Library next to the music on the tablet and the network shares: under Folders
  ("Zemer" → artist → album), Artists, Songs and Albums, in search, and as Play all / Shuffle. No PIN.
- **It plays like any other album.** Shuffle, repeat, seeking, previous/next, the position, the **Up next** list and the now-playing picture all follow what
  Zemer is playing, in the same tile, strip and big player. A tapped song plays its album from that song on; Play all / an album / an artist play everything in turn.
- **The Zemer tab** (behind the Zemer PIN):
  - **Locked:** the approved artists, and when the last sync was.
  - **Unlocked:** **Artists** (the artists you approved, tap *Approved* to remove one, then the artists Zemer lists from its own library, with *Approve*),
    **Albums**, **Playlists**, and **Search**.
  - **Search** is Zemer's own search (its database and its online results). It lists songs, and every artist credited on them has a **+** chip: tap it to approve
    that artist (tap again to remove). This is the way to approve an artist when Zemer's own Artists list is empty.
  - **Sync** lists the approved artists' songs again (it also runs by itself when CamDeck connects to Zemer, when the approved list changes, and every 15 minutes).
    The line under the title says when it last ran, how many songs the Library has from it, and what failed.
  - **Open Zemer** opens the Zemer app. It only exists while the PIN is in. CamDeck pauses its "bring me back" timer for ten minutes (and unpins itself if pinned)
    so Zemer can be used, because a pinned app can't open another app.
  - It locks again when the player is closed or after a few minutes without a touch (Settings, default 10).
- **Shabbos and Yom Tov:** the same lock as the rest of the player. Zemer is stopped when it begins and can't be started during it.

## Why Zemer's own lists can be empty
Read from Zemer's source: its Artists folder lists the artists in **its own database** (`artistsByCreateDate`) **that are also on its approved list**
(`artist_whitelist`), and its Songs folder is filtered the same way. The Zemer app downloads and updates that list and its library itself (its `SyncUtils`),
when it is opened. CamDeck can read what Zemer has but can't make Zemer sync. So a tablet where Zemer hasn't synced (or where its list is empty) shows nothing
in Artists, Albums and Playlists. **Open Zemer from the tab, let it sync, then press Sync.** Whether Zemer applies the same filter to its search is not known; Search
is the way to find artists meanwhile.

## How it works
Zemer's player service is a Media3 library service (it is what Android Auto talks to). CamDeck connects to it with Media3's own `MediaBrowser`, which is a
full remote player: it browses the library (`ZemerRemote.children`), searches (`ZemerRemote.search`), plays a song (`setMediaItem` with a Zemer id; Zemer queues the
album and starts there), reads the playing song, the position, the queue, shuffle and repeat, and sets them. **Nothing from Zemer's source code is in CamDeck**, so
Zemer's licence does not apply to it. Zemer keeps its own sign-in and servers. The manifest has a `<queries>` entry for the Zemer package so Android lets CamDeck see the app.

### What Zemer accepts
Zemer plays a song id of the form `album/<id>/<song>`, `artist/<id>/<song>`, `playlist/<id>/<song>` or `search/<query>/<song>` (a folder id alone is ignored): it
queues that whole container and starts at the song. Zemer plays one container at a time, so to play several albums in a row CamDeck starts the first and starts the
next one when the last ends (`ZemerRemote.playChain`, planned by `ZemerPlan.starts`, unit-tested).

### The approved artists and their songs (`ZemerPrefs`, `ZemerLibrary`)
An artist is approved in one of two ways: from Zemer's own Artists list (it has a Zemer id), or by name from a Search result (id `name:<lower-case name>`). Both are in
the same list, shown the same way, and an entry with a Zemer id is kept over one with just a name (`ZemerConfig.withApproved`, unit-tested).

For every approved artist the Library gets songs from three places, whichever answer: Zemer's albums that include the artist (real albums, songs in the album's
order); the artist's folder in Zemer (only for an artist approved with a Zemer id); and Zemer's search for the artist's name (the first page of results only, so a very
large catalogue may be listed in part). A song is listed only when **every** artist credited on it is approved (`ZemerRules.isApproved`; Zemer joins artists with ", ";
names are compared ignoring case, extra spaces and direction marks). The list is kept on the tablet, so the artists still show when Zemer isn't running (tapping one
connects to Zemer first and then starts it). Un-approving an artist or switching Zemer off removes its songs at once.

### The gate
A song plays without the PIN when every artist credited on it is approved. It is enforced on **what actually plays**, not only on what is listed:
`ZemerRemote.enforce()` runs on every change of song or state and every five seconds. If the current song's artists aren't all approved and the PIN isn't in, a song
CamDeck started is **skipped** (up to 25 in a row, so an album with one guest artist just plays on), and anything else is paused with the reason shown.
What the PIN holder started stays authorized until playback stops. The gate covers playback started from CamDeck; playback started inside the Zemer app is only guarded
when "guard everything" is on.

### The PIN
Only a salted PBKDF2-HMAC-SHA256 hash (20,000 rounds) is stored (`PinHash`). Five wrong tries lock the keypad for 30 seconds, then 60, 120, 240 and at most five
minutes; the counter lives as long as the app does, so closing the screen doesn't reset it (`PinLockout`). It is changed in Settings, behind the Settings PIN.

## What it can't do
- **CamDeck cannot lock the Zemer app.** Anyone can still open Zemer directly. The PIN guards Zemer through CamDeck; "guard everything" narrows the gap while CamDeck runs.
  The Open Zemer button is behind the Zemer PIN, but the Zemer app itself stays on the tablet.
- CamDeck cannot make Zemer sync its own library or approved list (see above).
- A song by an unapproved artist can be heard for a moment before CamDeck skips or pauses it, because the artist is only known when the song starts.
- The "end of this track" sleep timer isn't available while Zemer plays, and the queue isn't saved for a restart.
- Play all across albums starts each album when the previous one ends; if CamDeck is closed in between, the chain stops.
- An artist approved by name has no artist page in CamDeck; its songs come from Zemer's search.
- Pictures and the song list were never compared with the real Zemer app.

## Files
`app/src/main/java/app/camdeck/zemer/`: `ZemerRules.kt` (rules, PIN hashing, lockout), `ZemerPrefs.kt` (saved settings, approving), `ZemerRemote.kt` (the Media3 connection, browsing,
search and the gate), `ZemerPlan.kt` (what to start, in what order), `ZemerLibrary.kt` (approved artists' songs, sync), `ZemerApp.kt` (Open Zemer), `ZemerIds.kt`, `ZemerArt.kt`.
`app/.../music/MusicPlayer.kt`. `app/.../ui/`: `ZemerBrowse.kt` (the Zemer tab), `ZemerPin.kt`, `ZemerSettings.kt`, `MusicViews.kt`, `MusicBrowser.kt`.
Tests: `ZemerRulesTest`, `ZemerIdsTest`, `ZemerPlanTest`, `ZemerArtistTest`.
