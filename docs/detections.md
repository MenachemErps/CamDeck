# Detection pictures and saved detections

How the strip beside a camera gets its detections and pictures, and what is kept when the app restarts. Code: `protect/ProtectEvents.kt` (UniFi), `protect/EventJudge.kt` (which events count), `protect/EventTally.kt` (the live count), `protect/DetectionLimits.kt` (the limits), `motion/` (the tablet's own detection), `protect/DetectionGrouping.kt` (one picture per visit), `protect/DetectionCrossMerge.kt` (one picture per moment when UniFi and the tablet both see it), `protect/DetectionStore.kt` and `protect/DetectionIndex.kt` (saving), `ui/MotionStrip.kt` (the strip), `ui/DetectionsSettings.kt` (the settings both sources share). The settings page for all of this is **Settings → Cameras → Detections**; the connection to UniFi is on **Cameras → UniFi detections** (see `docs/detection-settings.md`).

## How CamDeck connects to UniFi Protect

Nothing is registered or paired with the console, and you don't have to press *Test connection*. CamDeck sends the API key with every request (the `X-API-Key` header), so every connection just authenticates itself. The connection is opened by the home screen (`ProtectEventsRunner`) whenever all of these are true: UniFi detections are on, the console address and the API key are set, and the home screen is showing. So it connects:

- at every app start, after an update and after a reboot (once the home screen is up);
- again by itself whenever it drops, after 5 s, then 10 s, 20 s ... never less than that and at most every 2 minutes. While the tablet has **no network** the wait ends as soon as the network is back (plus 2 s to settle), not after the full wait;
- when the console refuses the key (deleted or changed): after 30 s, then 1, 2, 4, 8 and at most every 10 minutes, since a wrong key won't get better by asking quickly;
- when the saved key can't be unlocked yet at start-up (the tablet's key store is sometimes not ready right after a boot): every 15 s for about 5 minutes, then it says so (see below).

*Test connection* only checks the address and key and loads the camera names for the "Detections on …" list; every connection also loads those names, so it is never a step that events depend on. Each connection also asks for the camera list first; if that fails the events still work, named just "Camera".

**What isn't collected:** events that happen while the home screen isn't showing (Settings open, another app in front, the tablet off or rebooting), because the feed only runs while the home screen is on screen and the integration API sends new events only (I did not find a call in what could be read to fetch past ones; if the console has one, catching up on reconnect would be a follow-up). So a day's worth is collected while the tablet is on the wall; opening Settings pauses it until you go back.

## Which events become detections

UniFi Protect sends every event over one WebSocket: motion, smart detections (person, vehicle, animal, package ...), doorbell rings, and also the events of sensors, lights and the console itself. Protect's documentation says an event has a `type` (a string) and, for smart detections, a list of kinds, but it does not list the type names, and they have differed between Protect's own interfaces. So nothing in CamDeck depends on one exact spelling (`protect/EventJudge.kt`, pure and unit tested):

- **A person** is always shown.
- **People only on** (the default): nothing else is shown.
- **People only off**: an event with any kind (vehicle, animal, package ...) is shown, and so is any type that has `motion` or `smartdetect` in it, or that has *ring* as a word of its own (`ring`, `cameraRing`, `doorbellRing`) or is a doorbell, in any capitals (`motion`, `cameraMotion`, `smartDetectZone`, `doorbellRing` ...). A word that merely ends in *ring* (`cameraTampering`, `monitoring`) is not a ring.
- A **sensor's or a light's own motion** (`sensorMotion`, `lightMotion`) is not a camera detection, and neither are the console's housekeeping events (a device disconnecting, a firmware update, a battery, a door opening ...).
- A **type nobody has heard of** is shown when it comes from a camera the console listed, and skipped otherwise: better to show something odd than to lose it silently.
- Protect only sends smart detections for the kinds switched on in each camera's own settings in Protect. If person detection is off there, no person event is ever sent.

The time of a detection is the event's own start. If that is more than 10 minutes away from the tablet's clock (either way), the tablet's time is used and Diagnostics says so once: an event "from an hour ago" used to be dropped the moment it arrived, because it was older than "Keep each detection for".

### The live status line

Settings → Cameras → UniFi detections → **Live status** says what the console is sending, for example:

`Connected. 12 events: 5 shown, 7 skipped by People only. Types: motion 7, smartDetectZone [person] 5. Last: 4:12 PM.`

- Each event is counted once (Protect sends an "add" and then updates for the same event). An event skipped at first and shown after an update (a motion event that gets a person kind) is moved from one count to the other.
- *skipped by People only*: People only is on. Switch it off to see them.
- *not camera detections*: sensor, light and housekeeping events.
- *No events received yet*: the connection works but the console has sent nothing since it connected (or the strip hasn't been on the home screen: the feed only runs while the home screen is showing).
- The first event of each combination of type and kind is also written to Diagnostics ("Event type seen: motion (shown)"), so the real names are on record.

## Where a UniFi detection's picture comes from

Two pictures are possible, and a detection can have both in turn:

1. **A live snapshot of the camera** (`/cameras/{id}/snapshot`), asked for the moment the detection arrives, so the strip shows something at once. It is what the camera sees *then*, so for a person who has only just entered it may be an empty scene. If it doesn't come, it is asked for again after 1.5 s and after 4 s (three tries).
2. **Protect's own saved picture of the event** (`/events/{id}/thumbnail`). Protect most likely does not make it until the event has ended (a long-standing observation by people using Protect's unofficial API; the official API page for this call could not be read, so this is not confirmed). So CamDeck asks for it when the event's own update message has ended (`end` is set), three times, now and after 2.5 s and 6 s. If no "ended" message ever arrives, it asks once after 45 s. When it loads it replaces the snapshot; when it doesn't, the snapshot stays.

The fallbacks, in order, when a picture is missing:

- The event's own picture fails and the snapshot is there: the snapshot stays.
- The snapshot fails but the event's own picture comes later: it is used.
- Neither came: after the event's own picture has been tried, the snapshot is tried once more.
- **Within a visit** (see below): if the detection that is shown has no picture, it shows the picture of the nearest other detection of the same visit that has one.
- **Within a moment** (UniFi and the tablet, see below): the same, from the hidden one.
- No picture anywhere: a placeholder thumbnail (a dot, or a person icon for a person).

If the console never gives an event picture (three events in a row where every try fails, and none ever worked), CamDeck stops asking for them until the connection restarts and uses snapshots only. Diagnostics says which of the two is happening ("Using Protect's saved detection pictures" or "Protect's saved detection pictures aren't available; using live snapshots only").

The public UniFi API has no cropped picture of the detected person or box coordinates (a request for them is open on Ubiquiti's community site), so the pictures are always the whole frame.

Detections from the tablet's own movement detection use a copy of the video picture taken at the moment of the detection.

## The strip: how many, how long, scrolling

All on **Settings → Cameras → Detections** (the same page for UniFi's and the tablet's detections):

- **Most shown at once**: 2 to **30** per camera (the slider). The strip is a scrolling column.
- **Keep each detection for**: 30 minutes, 1, 2, 4, 8, 12 or **24 hours** (a value saved earlier, such as 90 minutes, is kept and shown as its own choice). It is shared by UniFi's detections and the tablet's own.
- **Where it starts**: 40 dp below the top of the camera (it was 56 dp), so the newest picture sits a little higher.
- **Scrolls back by itself**: when the strip has been scrolled down and left alone for the same time the big picture takes to close (**Close the big picture after**, 30 s by default), it scrolls back to the newest. Touching or scrolling starts that wait again. While the strip is at the top nothing runs; while it is scrolled down it looks once a second.

The settings block (`ui/DetectionStripSettings.kt`) is drawn once, on the Detections page, so UniFi's and the tablet's detections can't have different settings.

## What it costs, and what stops it growing

A day of detections with up to 30 shown can be a lot of pictures, so everything is bounded (`protect/DetectionLimits.kt`, pure and unit tested):

| What | Limit |
|---|---|
| UniFi detections held in memory, per camera | twice what the strip shows, 12 to 60 |
| UniFi detections held in memory, in all | 120 |
| **Memory for UniFi pictures** | **48 MB.** If the pictures need more, the **oldest** are let go first, strictly oldest first (no gaps), and the newest is always kept. One line in Diagnostics says it the first time. |
| Size of one picture in memory | decoded at 480 to 960 px wide and held at 565 (two bytes a pixel), about 0.3 to 1 MB |
| The tablet's own detections in memory | 40 in all, each a 480 px picture (about 0.5 MB), so at most about 20 MB |
| Saved on the tablet, per camera | "Most shown" + 2 (4 to 32) |
| Saved on the tablet, in all | 120 pictures, roughly 5 to 15 MB (an estimate, not measured) |
| Time | "Keep each detection for", 10 minutes to 24 hours; older ones are dropped every minute |

So with a long keep time, many cameras or big (4K) pictures, the strip may show fewer than 30 of the oldest rather than the tablet running out of memory. After a restart the saved ones are put back newest first and **stop at the memory limit**; the rest of the saved ones are simply not put back (and are deleted at the next save). Pictures are read back at 565 as well.

With one picture per visit chosen (below), the in-memory count is of raw events (a visit is often two or three), which is why it is twice what the strip shows; what is saved is counted in visits.

## One picture per visit

Protect often sends **more than one detection of the same camera for one person walking by**, a few seconds apart, each with its own event id and its own picture. CamDeck keeps one strip entry per event id, so the strip then shows the same visit twice (or more). **Settings → Cameras → Detections → Several detections for one visit** chooses what to do:

- **Show all of them** (the default, how it always worked);
- **Show only the first** of each visit;
- **Show only the latest** of each visit.

What counts as one visit (`DetectionGrouping.collapse`, pure and unit tested):

- Detections of **the same camera** that are within a chosen time (**Count detections as one visit when they are within**, 60 seconds to start with, 10 seconds to 5 minutes) of **the first detection of the visit**. The time is counted from the first one, not from each one to the next, so a long run of detections can't grow into one endless visit.
- **Different cameras are never combined.**
- It is decided from the time and the camera only. CamDeck does not look at the type of event Protect sent (zone, line, motion), because the strip's detection doesn't keep it, so two genuinely separate visits less than the chosen time apart on one camera are shown as one. Lower the time if that happens.
- This is about **UniFi's detections among themselves**. Detections found by the tablet's own movement detection are not combined with each other here, and UniFi's against the tablet's is the next section.

**The number on screen counts visits.** The strip's *Most shown at once* limit is applied after the detections have been combined, so with one picture per visit a limit of 5 shows five visits, not five pictures (which would have been two and a half visits). The saved detections use the same rule, so what is kept is what is shown.

**A shown detection without a picture borrows one.** If the first (or the latest) detection of a visit has no picture, because the snapshot failed or the event's own picture doesn't exist, it shows the picture of the nearest other detection of the same visit that has one: for *first* the later ones, for *latest* the earlier ones. Its own time, label and id stay, and its own picture replaces the borrowed one the moment it arrives (`collapseDetections`). Nothing is borrowed from another visit or another camera, nor with *Show all of them*. The saved copy follows the same rule.

A few things that follow from this:

- With *only the first*, the entry for a visit doesn't change when more detections of it arrive (except for the picture, above). With *only the latest*, the newest one replaces the earlier one in the strip.
- If a picture is open (tapped) when a newer detection replaces it, the big picture closes.
- Changing the choice applies at once to what is on screen. The saved copy catches up the next time a detection arrives.
- The two settings are saved in the app's small settings cache (`det_group_mode`, `det_group_sec`), not in the UniFi preferences file.

## One picture per moment (UniFi and the tablet)

With UniFi detections **and** movement detection on this tablet on for a camera, the same person at the door is reported by both. **Settings → Cameras → Detections → Show one picture when both see the same moment** (on by default) shows only one of them when they are within **3 to 60 s** (10 s by default) of each other, and **Show** chooses which one stays: UniFi's (default), the tablet's, or whichever came first. If the one that stays has no picture and the hidden one has, it shows the hidden one's picture. It is applied to what a tile shows (`DetectionCrossMerge`, `MotionStrip`), after UniFi's own visits are combined and before the list is cut to *Most shown at once*, and **only when the UniFi detections on the tile are known to be that camera's**: linked to one Protect camera, or the console has exactly one. With *All cameras* and several Protect cameras nothing is compared (an event of another camera would hide this camera's detection); the Detections page says so. The saved copy keeps both; the choice is applied when they are shown. Saved in `det_cross_on`, `det_cross_sec`, `det_cross_pick`. Details and the rules: `docs/detection-settings.md`.

## What is saved

Only as many as the strip can show (see the table above). They are saved as `index.json` and one small JPEG each in `cacheDir/detections/`. A busy camera can't crowd out a quiet one, because each camera is counted on its own. That folder is part of the app's cache, so it survives app updates, is never part of Android's cloud backup, and may be cleared by Android if the tablet is very low on storage (the strip then simply starts empty). At start, those still within **Keep each detection for** are put back in the strip, with their pictures (within the memory limit); after that the folder mirrors the strip, and anything older or beyond the limit is deleted at the next pass.

It is built so it can't hurt anything else:

- it runs in its own scope on the IO threads and never on the main thread, and only reads what the strip already holds: no network, nothing asked of the camera or console;
- it does nothing unless UniFi detections or movement detection is on, and deletes what it saved when both are off;
- changes are written after two quiet seconds; a picture is written once, to a temporary file and then renamed (so is the index), so a half-written file is never read;
- every step is caught, including running out of memory or disk: a picture that can't be saved is left out, a damaged index or picture is skipped;
- five passes in a row where nothing could be written stop it, with a line in Diagnostics; switching detections off and on starts it again.

Each saved picture is the one already on screen (under about 960 px wide) at JPEG quality 80.

Not saved: the UniFi connection state, the "thumbnails work on this console" flag (learned again after a restart), the movement detector's learned background (a few seconds to learn again), which picture is enlarged, and Protect's event history (see "What isn't collected" above).

## When something doesn't show

Look at **Settings → Cameras → UniFi detections** first (the live status is there), in this order:

1. **"API key: saved, but this tablet couldn't unlock it yet"**: the tablet's key store wasn't ready (it sometimes isn't right after a boot). CamDeck tries again every 15 seconds for about five minutes and connects by itself when it works. If it never does, enter the key again.
2. **"The console refused the API key"**: the key was deleted, changed or lacks permission. It is tried again after 30 seconds, then less and less often (up to every 10 minutes).
3. **"Can't reach the console" / "Secure connection failed"**: address, network or certificate. It retries by itself (5 s, 10 s ... up to 2 minutes, or as soon as the network is back).
4. **Connected, but "No events received yet"**: the console sends nothing. Check that Protect's detections for that camera are on, and that you waited for a real event.
5. **Connected, with *skipped by People only***: switch People only off.
6. **Connected, with events shown but nothing in the strip**: the camera isn't linked to that Protect camera (**Detections on …**, *None* or another camera), the camera tile is narrower than 300 dp (the strip is hidden on small tiles), or the home screen wasn't showing when the events came.
7. **Times that look wrong or events that vanish at once**: the console's clock is far from the tablet's; Diagnostics says so. Fix the console's time zone or time source.
8. **Fewer than you asked for**: Diagnostics says "The pictures of the detections need more than 48 MB, so the oldest are dropped first" when the memory limit is reached.
9. **One thumbnail missing when both sources are on**: *Show one picture when both see the same moment* hid it (Settings → Cameras → Detections); lower the time or switch it off.

Settings → Diagnostics → **More logging** → *UniFi detection strip* writes every message and picture try in detail while it is on (see `docs/debug-log.md`).

## Picture labels in the photo viewer

Separate from all of the above: **Settings → Photos → Picture labels** adds a small info button to the photo viewer that shows what Google ML Kit's image labeling recognises in the picture. See `info/PhotoLabels.kt`.
