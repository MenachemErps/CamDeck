# Video clips of UniFi detections

Dec 20. The owner asked: when a UniFi detection is shown, can the person watch the video of it, pulled from UniFi, without risking anything else in the app and without leaving old clips on the tablet. Code: `protect/ClipRules.kt` (pure rules, `ClipRulesTest`), `protect/ProtectClips.kt` (the download, `ClipPrefs`), `ui/MotionStrip.kt` (the button and the overlay in `DetectionLarge`), `ui/ClipSettings.kt` (the settings card), and the photo viewer's `VideoPlayer` in `ui/ImmichVideoPage.kt` (made `internal`, and taught to read a `file:` address from the tablet, which is how a saved clip is played; anything else is streamed over HTTP as before).

**Not tried against a real console or a tablet yet.** The rules are unit tested and were compiled and run outside Android; the download and the screen were only read through.

## What UniFi offers (what was found out, and what is not known)

- Protect's *documented* integration API (the one the API key is for) has cameras, stream addresses, snapshots and the event feed. No call for a recorded clip was found in it.
- The web app and the unofficial libraries get a clip from `/proxy/protect/api/video/export?camera=<id>&channel=0&start=<ms>&end=<ms>`, which answers with an MP4. Start and end are epoch milliseconds; the times are approximate, a few seconds either way. Those libraries log in with a local user (a session cookie plus a CSRF token) for it; Home Assistant's documentation says the same: features the public API doesn't have need a local user.
- **Not known: whether the console accepts the API key (`X-API-Key`) for that call.** CamDeck tries it. If the console answers 401 or 403, the picture says UniFi didn't allow it, and after three refusals in a row (with none ever accepted) CamDeck stops asking until Video clips is switched off and on. If that is what happens on the owner's console, the next step is a local-user login (cookie and CSRF token), which needs a second saved secret and is not built.
- Not known: how fast the console makes an export (one note found says it can run at about real-time speed), and which Protect versions keep this path.

## What it does

Settings → Cameras → Detections → **Video clips** (shown when UniFi detections are on; off by default): *Watch the video of a UniFi detection* and *Clip length* (10, 20, 30 or 60 s; 20 to start with).

With it on, the big picture of a UniFi detection has a **Watch video** button. Tapping it:

1. waits until 4 s after the end of the stretch (the console needs a moment to finish the recording; at most 70 s, whatever the clocks say), showing "Waiting for UniFi to finish the recording";
2. asks the console for the stretch from 3 s before the detection to the chosen length after that, and copies the answer to a file in the app's cache folder (`cache/clips/`), showing the size so far, with **Cancel**;
3. plays the file in the picture's place with the same player as the photo viewer's videos (read from the tablet, no network) (muted until the speaker button is tapped; play / pause and a seek bar).

Only detections that came from UniFi have the button. The tablet's own movement detections and a merged moment shown from the tablet's side keep their picture.

The big picture's usual close timer (**Close the big picture after**) is paused while a clip is being waited for, loaded or played, and starts again when the video ends or is paused.

## Why it can't hurt the rest of the app

- Its own coroutine scope and error handler, and its own HTTP client made for each download and let go afterwards. The camera players, `CameraSession` and the detection feed's connection are not touched; nothing waits for this.
- **One download at a time.** A new request replaces the old one, closing the picture cancels it (the blocked read is cancelled with it).
- **Nothing is read into memory.** The answer is copied in 64 KB pieces. It is refused before it starts if the console says it is over 80 MB, stopped if it grows past that, and refused if it isn't a video (an error page).
- **Free space:** nothing is written unless 256 MB stay free (the same reserve as photo videos), checked before, once the size is known, and every 4 MB.
- **Playback** uses one ExoPlayer made when the clip is ready and released when the picture closes; it pauses when the app is stopped.
- Every failure becomes one plain sentence under the picture; the still picture stays. Nothing leaves `ProtectClips` as an exception.

## Why no old clip stays on the tablet

| When | What is deleted |
|---|---|
| The big picture closes, for any reason (tap, timer, the detection leaving the strip, another opened) | That clip's file and any half-written one; a running download is cancelled |
| Every minute while UniFi detections are on | Any clip older than 10 minutes (except the one on screen), half-written files nobody is writing, and the oldest until at most 3 clips and 160 MB are left |
| The app starts | Every clip file (the first time the home screen is up in a run) |
| Video clips is switched off | Everything, and a running download is stopped |

A download writes to `clip_<id>.mp4.part` and renames it when it is complete, so a clip that is partly there is never played, and a failed or cancelled one leaves nothing behind. Only files that start with `clip_` in that folder are ever touched.

## Limits (in `ClipRules`)

| What | Limit |
|---|---|
| Clip length | 10 to 60 s |
| One clip | 80 MB |
| Saved clips | 3 and 160 MB together |
| Age | 10 minutes |
| Wait for the recording | at most 70 s |
| Refusals of the key | 3 in a row, with none ever accepted, then no more asking |

## Tried-and-untried checklist for the first real test

1. Turn on Video clips, tap a detection, tap Watch video. If it says UniFi didn't allow it, the key isn't enough (see above) and Settings → Diagnostics has "A video clip couldn't be loaded: HTTP 401/403".
2. "UniFi has no recording of that moment" with HTTP 400 or 404: check the camera records on motion and the time of the tablet against the console's.
3. Watch the cache folder size while loading and after closing the picture: it should be back to nothing.
