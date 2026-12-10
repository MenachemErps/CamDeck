# Zemer in the CamDeck music player

CamDeck can use the **Zemer** app (a YouTube Music client with an approved-artist list) installed on the same tablet as a music source, with CamDeck's
own PIN in front. It is part of the music player, not a separate screen or tile.

Status: it compiles and its rules are unit-tested (see the pull request). **It has not been run against the real Zemer app yet.** The first thing to
check on the tablet is Settings → Music → Zemer → "Test the connection".

## What it does
- **Approved artists are ordinary music.** Their songs appear in the music player's Library next to the music on the tablet and the network shares:
  under Folders (a "Zemer" folder with one folder per artist), Artists, Songs and Albums, in search, and as Play all / Shuffle. No PIN.
- **The Zemer tab** (in the player, between Up next and Bluetooth) is the rest of Zemer, behind the **Zemer PIN** (separate from the Settings PIN):
  Artists, Albums and Playlists, with an **Approve** button on each artist. Approving moves an artist into the Library.
  It locks again when the player is closed or after a few minutes without a touch (Settings, default 10).
- **One set of controls.** Whatever plays (local, network or Zemer) uses the same tile, strip, big player, play/pause/next/previous, seek bar and
  now-playing. While a Zemer song is the current one, shuffle, repeat, the Up next list and the "end of track" sleep timer aren't available:
  they belong to the app's own player and Zemer queues its own songs.
- **Shabbos and Yom Tov:** the same lock as the rest of the player. Zemer is stopped when it begins and can't be started during it.
- **Settings → Music → Zemer:** switch it on, test the connection, set the Zemer PIN, remove approved artists, relock time, "guard everything".

## How it works
Zemer's player service is a standard Android media library service (the interface Android Auto uses). CamDeck connects with Android's own
`MediaBrowser` / `MediaController`, lists folders (`artist`, `album`, `playlist`) and sends play commands with `playFromMediaId`; Zemer queues and plays.
**Nothing from Zemer's source code is in CamDeck**, so Zemer's licence does not apply to it. Zemer keeps its own sign-in and servers.
The platform `MediaBrowser` has no search, so there is none in CamDeck. The manifest has a `<queries>` entry for `com.jtech.zemer` so Android lets CamDeck see the app.

### The library of approved artists (`ZemerLibrary`)
For each approved artist CamDeck asks Zemer for the folder `artist/<id>` and lists the playable songs whose credited artists are **all** approved
(`ZemerRules.isApproved`; Zemer joins artists with ", "; names are compared ignoring case, extra spaces and direction marks). The list is kept on the tablet,
so the artists still show when Zemer isn't running (playing one then says Zemer isn't connected). Un-approving an artist or switching Zemer off removes its songs at once.
A Zemer song is a normal `MusicPlayer.Track` with `zemer` set; its id is a hash of the Zemer id that can never equal an Android media id (`ZemerIds`).
Only songs that are already in the Zemer app's own library can be listed; CamDeck can't list everything YouTube Music has for an artist.

### The gate
A track plays without the PIN when every artist credited on it is approved. The gate is enforced on **what actually plays**, not only on what is listed:
`ZemerRemote.enforce()` runs on every change of track or state and every five seconds. If the current track's artist isn't approved and the PIN isn't in,
it pauses and says why. That also catches a guest artist, or Zemer carrying on into similar songs. What the PIN holder started stays authorized until playback stops.
The gate covers playback started from CamDeck; playback started inside the Zemer app is only guarded when "guard everything" is on.

### The PIN
Only a salted PBKDF2-HMAC-SHA256 hash (20,000 rounds) is stored (`PinHash`). Five wrong tries lock the keypad for 30 seconds, then 60, 120, 240 and at most five
minutes; the counter lives as long as the app does, so closing the screen doesn't reset it (`PinLockout`).

## What it can't do
- **CamDeck cannot lock the Zemer app.** Anyone can still open Zemer directly. The PIN guards Zemer through CamDeck; "guard everything" narrows the gap while CamDeck runs.
- A track by an unapproved artist can be heard for about a second before CamDeck pauses it, because the artist is only known when the track starts.
- It depends on Zemer exposing its library to other apps, which it does today. If an update changes that, Settings says it couldn't connect.
- The Zemer song list is only as complete as what the Zemer app has in its own library, and was never compared with the real app.

## Files
`app/src/main/java/app/camdeck/zemer/`: `ZemerRules.kt` (rules, PIN hashing, lockout), `ZemerPrefs.kt` (saved settings), `ZemerRemote.kt` (the connection and the gate),
`ZemerLibrary.kt` (approved artists' songs as library tracks), `ZemerIds.kt`, `ZemerArt.kt` (pictures).
`app/.../music/MusicPlayer.kt` (hands a Zemer song to Zemer and follows it). `app/.../ui/`: `ZemerBrowse.kt` (the Zemer tab), `ZemerPin.kt`, `ZemerSettings.kt`, `MusicViews.kt` (Artists view, tabs).
Tests: `ZemerRulesTest`, `ZemerIdsTest`.
