# Zemer from CamDeck

CamDeck can act as a remote control for the **Zemer** music app (a YouTube Music client with an approved-artist list) installed on the
same tablet, with CamDeck's own PIN in front of it.

Status: it compiles and its rules are unit-tested (see the pull request). **It has not been run against the real Zemer app yet.** The
first thing to check on the tablet is Settings \u2192 Music \u2192 Zemer \u2192 "Test the connection".

## What it does
- **Zemer tile** on the home grid (Edit home screen \u2192 Add \u2192 "Zemer music (with PIN)"): shows what is playing, a play/pause button, and opens the Zemer screen.
- **Locked (the usual state):** the Zemer screen shows only the artists you approved, and their songs. Tap one and it plays. No PIN.
- **Unlocked with the Zemer PIN:** everything Zemer offers (Artists, Albums, Playlists, Search). Next to each artist is an **Approve** button to add
  them to the no-PIN list. The screen locks again when it is closed or after a few minutes without a touch (Settings, default 10).
- **Settings \u2192 Music \u2192 Zemer:** switch it on, test the connection, set the Zemer PIN (separate from the Settings PIN; 4 to 8 digits),
  remove approved artists, set the relock time and the "guard everything" option.
- **Shabbos and Yom Tov:** the same lock as CamDeck's own music player (`ShabbosGuard`). Zemer is stopped when it starts, can't be started during it,
  and the screen says until when.

## How it works
Zemer's player service is a standard Android media library service (the interface Android Auto uses). CamDeck connects to it with Android's own
`MediaBrowser`, lists folders (`artist`, `album`, `playlist`, search) and sends play commands with `playFromMediaId`; Zemer queues and plays.
**Nothing from Zemer's source code is in CamDeck**, so Zemer's licence does not apply to it. Zemer keeps its own sign-in and servers; Zemer's servers see
the Zemer app exactly as before. The manifest has a `<queries>` entry for `com.jtech.zemer` so Android lets CamDeck see the app.

### The gate
A track plays without the PIN when **every artist credited on it is approved** (`ZemerRules.isApproved`; Zemer joins artists with ", "; comparison ignores
case, extra spaces and direction marks). The gate is enforced on **what actually plays**, not only on what is listed:
- `ZemerRemote.enforce()` runs on every change of track or state and every five seconds. If the current track's artist isn't approved and the PIN isn't in,
  it pauses and says why. That also catches an album with a guest artist and Zemer carrying on into similar songs.
- Playback the PIN holder starts is *authorized* until playback stops, so unlocking, playing and closing the screen doesn't cut the music off.
- The gate applies to playback started from CamDeck. Playback started inside the Zemer app is only guarded when "guard everything" is on.

### The PIN
Only a salted PBKDF2-HMAC-SHA256 hash (20,000 rounds) is stored (`PinHash`, in the private cache file). Five wrong tries lock the keypad for 30 seconds, then
60, 120, 240 and at most five minutes; the counter lives as long as the app does, so closing the screen doesn't reset it (`PinLockout`).

## What it can't do
- **CamDeck cannot lock the Zemer app.** Anyone can still open Zemer directly on the tablet. The PIN guards Zemer *through CamDeck*. ("Guard everything" narrows the gap
  while CamDeck is running, by pausing unapproved artists even when started in Zemer, but it is not a replacement for locking the app another way.)
- A track can be heard for about a second before CamDeck pauses it, because the artist is only known when the track starts.
- It depends on Zemer exposing its library to other apps, which it does today (it is exported for Android Auto). If a Zemer update changes that, the screen says
  it couldn't connect.
- Only the Grid home screen has the tile. The Classic layouts have no Zemer card.
- Pictures come from the same addresses Zemer uses and are fetched behind the camera video, kept in memory only.
- Playlists that mix artists: with the PIN in, all play; locked, only the approved tracks are listed from an artist page, and a mixed queue is paused at the first unapproved track.

## Files
`app/src/main/java/app/camdeck/zemer/` `ZemerRules.kt` (the rules, PIN hashing, lockout), `ZemerPrefs.kt` (saved settings), `ZemerRemote.kt` (the connection and the gate),
`ZemerArt.kt` (pictures); `app/camdeck/ui/` `ZemerDialog.kt`, `ZemerPin.kt`, `ZemerTile.kt`, `ZemerSettings.kt`; tests `ZemerRulesTest`.
