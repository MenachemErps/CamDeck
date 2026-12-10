# Zemer in the CamDeck music player

CamDeck can use the **Zemer** app (a YouTube Music client with an approved-artist list) installed on the same tablet as a music source, with CamDeck's
own PIN in front. It is part of the music player, not a separate screen or tile.

Status: it compiles and its rules are unit-tested (see the pull request). **It has not been run against the real Zemer app yet.** The first thing to
check on the tablet is Settings → Music → Zemer → "Test the connection".

## What it does
- **Approved artists are ordinary albums.** Their songs appear in the music player's Library next to the music on the tablet and the network shares:
  under Folders ("Zemer" → artist → album), Artists, Songs and Albums, in search, and as Play all / Shuffle. No PIN. Every Zemer album that has an
  approved artist is a real album with its songs in the album's own order; an approved artist's songs that are on no such album are under "Other songs".
- **It plays like any other album.** A tapped song plays its album from that song on; an album row, an artist row, Play folder, Play all and Shuffle play
  everything in the list (albums one after the other). Shuffle, repeat, seeking, previous/next, the position, the **Up next** list (tap a song to jump to it)
  and the now-playing picture all follow what Zemer is playing, in the same tile, strip and big player.
- **The Zemer tab** (in the player, between Up next and Bluetooth) is the rest of Zemer, behind the **Zemer PIN** (separate from the Settings PIN):
  Artists, Albums and Playlists, with an **Approve** button on each artist. Approving moves an artist into the Library.
  It locks again when the player is closed or after a few minutes without a touch (Settings, default 10).
- **Shabbos and Yom Tov:** the same lock as the rest of the player. Zemer is stopped when it begins and can't be started during it.
- **Settings → Music → Zemer:** switch it on, test the connection, set the Zemer PIN, remove approved artists, relock time, "guard everything".

## How it works
Zemer's player service is a Media3 library service (it is what Android Auto talks to). CamDeck connects to it with Media3's own `MediaBrowser`, which is a
full remote player: it browses the library (`ZemerRemote.children`), plays a song (`setMediaItem` with a Zemer id; Zemer queues the album and starts there),
reads the playing song, the position, the queue, shuffle and repeat, and sets them. **Nothing from Zemer's source code is in CamDeck**, so Zemer's licence does
not apply to it. Zemer keeps its own sign-in and servers. The manifest has a `<queries>` entry for the Zemer package so Android lets CamDeck see the app.

The first version used Android's older platform `MediaBrowser`, which can only list and start things; that is why shuffle, repeat and the queue were missing.

### What Zemer accepts
Zemer plays a song id of the form `album/<id>/<song>`, `artist/<id>/<song>`, `playlist/<id>/<song>` or `search/<query>/<song>` (a folder id alone is ignored): it
queues that whole container and starts at the song. A playlist also offers `playlist/<id>/__shuffle__`. So CamDeck starts a container at a chosen song. Zemer
plays one container at a time, so to play several albums in a row (Play all, an artist) CamDeck starts the first and starts the next one when the last ends
(`ZemerRemote.playChain`, planned by `ZemerPlan.starts`, which is unit-tested). With shuffle on, the albums are taken in random order and each is shuffled.

### The library of approved artists (`ZemerLibrary`)
Built from Zemer's own albums and artists: for every Zemer album whose artists include an approved one, its songs in the album's order; then each approved artist's
songs that are on none of those albums. A song is listed only when **every** artist credited on it is approved (`ZemerRules.isApproved`; Zemer joins artists with
", "; names are compared ignoring case, extra spaces and direction marks). The list is kept on the tablet, so the artists still show when Zemer isn't running (tapping
one connects to Zemer first and then starts it). Un-approving an artist or switching Zemer off removes its songs at once. A Zemer song is a normal
`MusicPlayer.Track` with `zemer` set; its id is a hash of the Zemer id that can never equal an Android media id (`ZemerIds`). Only songs that are already in the
Zemer app's own library can be listed; CamDeck can't list everything YouTube Music has for an artist.

### The gate
A song plays without the PIN when every artist credited on it is approved. The gate is enforced on **what actually plays**, not only on what is listed:
`ZemerRemote.enforce()` runs on every change of song or state and every five seconds. If the current song's artists aren't all approved and the PIN isn't in, a
song CamDeck started is **skipped** (up to 25 in a row, so an album with one guest artist just plays on), and anything else is paused with the reason shown.
What the PIN holder started stays authorized until playback stops. The gate covers playback started from CamDeck; playback started inside the Zemer app is only
guarded when "guard everything" is on.

### The PIN
Only a salted PBKDF2-HMAC-SHA256 hash (20,000 rounds) is stored (`PinHash`). Five wrong tries lock the keypad for 30 seconds, then 60, 120, 240 and at most five
minutes; the counter lives as long as the app does, so closing the screen doesn't reset it (`PinLockout`).

## What it can't do
- **CamDeck cannot lock the Zemer app.** Anyone can still open Zemer directly. The PIN guards Zemer through CamDeck; "guard everything" narrows the gap while CamDeck runs.
- A song by an unapproved artist can be heard for a moment before CamDeck skips or pauses it, because the artist is only known when the song starts.
- The "end of this track" sleep timer isn't available while Zemer plays (the timed ones are, but they pause Zemer without a fade), and the queue isn't saved for a restart.
- Play all across albums starts each album when the previous one ends; if CamDeck is closed in between, the chain stops.
- It depends on Zemer exposing its library to other apps, which it does today. If an update changes that, Settings says it couldn't connect.
- The Zemer song list is only as complete as what the Zemer app has in its own library, and was never compared with the real app.

## Files
`app/src/main/java/app/camdeck/zemer/`: `ZemerRules.kt` (rules, PIN hashing, lockout), `ZemerPrefs.kt` (saved settings), `ZemerRemote.kt` (the Media3 connection and the gate),
`ZemerPlan.kt` (what to start, in what order), `ZemerLibrary.kt` (approved artists' songs as albums), `ZemerIds.kt`, `ZemerArt.kt` (pictures).
`app/.../music/MusicPlayer.kt` (hands Zemer songs to Zemer and follows it). `app/.../ui/`: `ZemerBrowse.kt` (the Zemer tab), `ZemerPin.kt`, `ZemerSettings.kt`, `MusicViews.kt`, `MusicBrowser.kt`.
Tests: `ZemerRulesTest`, `ZemerIdsTest`, `ZemerPlanTest`.
