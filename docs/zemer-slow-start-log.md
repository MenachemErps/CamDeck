# Zemer slow start: what the Dec 13 evening log shows

The log (build 554, 21:15 to 21:33) is from **before** the stuck-start messages of #224 were installed (there is no restart after 21:16:53 and none of the new lines), so it can't show what Zemer's player was doing. This page says what it does show.

## What it shows

**No library read is visible.** There is no `Synced:` line anywhere after the update (a read writes one when it finishes), and `Zemer: Connected` at 21:17:03 is the only Zemer line until 21:20. A read that was still running would not have written its line yet, so this does not *prove* none was running, but the explanation given earlier ("a library read began after the update") **is not supported by this log**. #224's night-only reads still stand as a precaution; they are not shown to have been the cause.

**CamDeck removed hundreds of songs from Zemer's queue, three times.** The lines `Removed 211 song(s) Zemer added from other albums` (21:20:24), `Removed 352` (21:23:04) and `Removed 347` (21:33:45) are the trim that keeps an album to its own songs. The album tapped (Dus Yiddishe Gezang 2 CD2) has 5 songs; Zemer queued 211 to 352 more behind it each time (the whole of the artist's search), and CamDeck removed them, **one call to Zemer's player for each song**. Before the update the same happened (`Kept 10 of 138` at 21:15:42, then `Removed 128` at 21:16:14), and that start worked.

Two things in the after-update lines say the start was slow, not just that the queue was big:
- There is **no `Kept N of M songs of the queue` line** after the update. That line is written by the first trim, which waits up to about 12 s for the tapped song to be described (a title) and have a queue behind it. Only the later trim (`Removed ...`) ran, so the song's description and queue arrived after those 12 s.
- `Zemer's queue: 5 of 5 songs have an album` (21:23:05) is written the first time the queue read finds two or more songs with an album. Until the 352 were removed at 21:23:04, the queue had no two described songs, which fits a queue that was big but not yet described, with the tapped song as a bare item (the pause button and "Nothing playing" of the photo).

**The Front Door camera restarted seven times in 13 minutes** (`Starting VLC stream` at 21:19:57, 21:21:00, 21:24:10, 21:25:59, 21:27:19, 21:28:52, 21:32:21, and again after the display woke at 21:32:55), starting just as the Zemer attempts began. Before 21:19:57 it started once and stayed up. The log doesn't say why (the camera code restarts a stream when it freezes, and the intervals are not regular, so it is not the preventive refresh). It may be coincidence; it may mean the tablet or Wi-Fi was struggling while Zemer was busy. Not changed; worth watching.

## What I can't tell

Whether the hundreds of single removals are what stalled the start, or whether Zemer was simply slow (it has to find the song, sometimes on the internet). Both fit the log.

## What changed

The trim is gentler (`ZemerRemote`, `ZemerQueueRuns.kt`):
1. **Whole runs, not single songs.** The songs to remove are found first and removed as ranges, highest first (`QueueRuns.toRemove`, unit tested): the 347 songs of the log are **one call**.
2. **At most twice a second.** Zemer adds the container a song at a time and every addition is an event; the trim used to run at every event (`scheduleRetrim`, 500 ms, only while there is something to keep the queue to).
3. **Not while the tapped song is still loading.** The later trim now waits until Zemer has described the song that was tapped (it has a title). Before, it ran while the queue was full of songs that were not even described yet, which is the moment the player is busiest.

What stays the same: the first trim after a start, the rule that a song outside the album never stays in the queue once the tapped song is described, and every gate (approved artists, Shabbos). One effect: if Zemer never describes the tapped song, the queue is not trimmed at all until it does (the 30 s message of #224 tells you).

## If it still doesn't start

On the new build, try the same album and send the line that appears in Settings → Diagnostics after 30 s ("A song asked for N s ago has not started (Zemer's player is ..."), and switch on Settings → Diagnostics → More logging → *Zemer music* first, for the millisecond timings.
