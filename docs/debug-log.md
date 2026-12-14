# More logging (detailed logging, area by area)

Settings → Diagnostics → **More logging**. Off for every area. Switch an area on to write detailed lines about it while you look into a problem; it turns itself off by itself.

The normal Diagnostics log (`util/EventLog`) is **not changed and not shared**: boots, crashes, reconnects and the other lines it keeps are written exactly as before. The detailed lines go to a log of their own, so they can never push those out.

## What you get

| Area | What it writes while it is on |
|---|---|
| **UniFi detection strip** (`ProtectEvents`, `DetectionStore`) | Each connection step (connecting, the camera list, socket open and closed, why a connection failed, when the next try is); every message the console sends, with its type, kinds, camera, start and end, and *why it was shown or skipped*; each new detection with the time it was given (and the tablet's clock beside it); each picture try (snapshot, the event's own picture, the last-chance snapshot) with the answer and how many milliseconds it took; refused or empty pictures; each save pass with its numbers (in memory, within the keep time, after grouping, kept, pictures written); the restore at start. |
| **Movement detection on this tablet** (`MotionEngine`, `DetectionLabeler`) | Why checks wait (app in the background, no live picture on screen, the picture can't be read) and when they start again; a summary every 30 seconds (checks, average and slowest cost, the most the picture changed, the next wait); lighting changes; movement held back by the quiet time; every detection reported (box, zoom, picture size) and every ignored one; every person / animal look with its labels and its time, and every look that was skipped or failed. |
| **Photos from a folder** (`PhotoFiles`) | Looking through the folder (what it found, whether it stopped early, how long), a failed try and what happens next, folders that couldn't be opened, each picture's date source, each picture read (size, milliseconds) and copy made (milliseconds), and why one was skipped (too large, a short read, not in the list). |
| **Background network pacing** (`NetBudget`) | A camera's picture going live or not; how long a background request waited for the video to settle (and when it gave up waiting); a paced transfer that had to wait 250 ms or more (the trickle rate while the video struggles). |
| **Zemer music** (`ZemerRemote`, `ZemerLibrary`) | When a song is asked for (play, play / pause, next, previous, a song of Up next) and how many milliseconds it took until it was playing; when the song list is read from Zemer and how long that took, or left alone because it is fresh (with its age); why a read waits (a song is starting, or music is playing), for how long, and when it gave up and was put off; the first read's wait after the app started; and when an album read of Zemer's queue was refused because a song was starting. |

These five are the only areas that write lines so far. The rest of the app (CamDeck's own music player, weather and zmanim, calendar, the lighting code, updates, backups and the camera sessions) still has only the normal log. The switch list shows only areas that really write something, so nothing promises more than there is. Adding an area is below.

## Using it

1. Switch the area on. Choose how long it stays on (1, 6 or 24 hours) *before*, since the choice applies the next time you switch an area on.
2. Use the app, or wait for the problem.
3. **Show the lines** (newest first, refreshed every two seconds while open), **Share** (as text, the newest 60,000 characters), **Clear**, or **Turn all off**.

Share is capped because Android hands the text to the other app in one transaction of about 1 MB shared by everything else going on, and text is two bytes a character: a very long log could make starting the share fail. 60,000 characters is the newest few hundred lines, which is what a problem report needs. The whole log stays in `debug.log` (cache folder) and in logcat (tag `CamDeckDebug`).

Switching an area on or off is also written to the normal log ("More logging for … turned on for 6 h"), and so is an area turning itself off, so a later reader of the normal log knows that detailed lines exist and from when.

## How it stays safe

- **Nothing happens while an area is off.** `DebugLog.d(area) { ... }` is an inline function: when the area is off, the cost is one volatile read and the text is never built (not a single string or object is made), so a call can sit in a busy loop. Movement detection keeps a few counters per check for its 30-second summary; that is the only cost while off.
- **It never throws to its caller.** Building the text, redacting, formatting, queueing the write and the switches are each caught, including running out of memory. A line that can't be built is written as "(this line could not be built: …)".
- **No secrets.** Every line goes through `LogRedactor` first (camera logins in addresses, `password=`, `token`, `x-api-key`, `Authorization`, keys that start `sk-`, `AIza`, `ghp_`). A line is also cut to 400 characters and made one line.
- **No flooding.** `LineGate` keeps at most 120 lines a minute per area; a line identical to the one before it within 5 seconds is counted, not written ("the line above was repeated N more time(s)"); the next minute starts with "N more line(s) were not kept". A runaway loop therefore costs a few lines.
- **Bounded memory and storage.** The newest 1,500 lines are kept in memory. The file (`debug.log` in the app's cache folder, so never in a backup and the system may clear it) is written on its own low-priority thread through a queue of 2,000; a full queue (a slow disk) drops lines instead of slowing anything. The file is cut back to the newest lines when it passes 400 KB.
- **It turns itself off.** Every area has a time (1, 6 or 24 hours). A saved time is capped at 24 hours from now when it is read, a time that has run out is dropped, and unknown or damaged saved text means everything off. The choice survives a restart (so "switch on, reboot the tablet, look" works) but never for more than 24 hours.
- **Isolated from everything else.** Own file, own thread, own saved choice (`camdeck_debug`), no change to the normal log, the settings document or any screen's behaviour. The viewer polls only while it is open.
- It also writes each line to Android's logcat (tag `CamDeckDebug`) for use with `adb logcat`.

## Adding a line (for whoever extends it)

```kotlin
DebugLog.d(DebugArea.PHOTOS) { "Picture " + id.take(8) + " read in " + ms + " ms" }
```

- Keep the lambda plain: build a string. No suspending calls, no side effects; it is not run at all while the area is off.
- Don't put keys or passwords in it on purpose (the redactor is a safety net, not permission).
- Prefer *decisions and timings* (why it did or skipped something, how long it took) over repeating what the normal log already says.
- A new area is one entry in `DebugArea` (key, title, one-sentence hint of what it writes) in `util/DebugLogRules.kt`, plus its `DebugLog.d(...)` lines. Only add the entry when the lines exist.
- Code in `util/` needs no import; elsewhere import `app.camdeck.util.DebugLog` and `DebugArea`.

## Files

`util/DebugLogRules.kt` (areas, the switches and their times, `LineGate`, line format; pure, tested in `DebugLogRulesTest`), `util/DebugLog.kt` (the logger), `ui/DebugLogSettings.kt` (the card), started from `EventLog.init`, shown from `DiagnosticsSection` in `ui/SettingsScreen.kt`.

## Not verified on a device

Built and unit-tested (the switches, their times, reading damaged saved text, the line gate, the line format, redaction) but not run on a tablet. To check first: switch *UniFi detection strip* on, wait for a detection, and read the lines; check the lines stop and the area switches itself off after the chosen time; check the normal Diagnostics log is unchanged and that nothing else slows down with every area on.
