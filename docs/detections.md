# Detection pictures and saved detections

How the strip beside a camera gets its detections and pictures, and what is kept when the app restarts. Code: `protect/ProtectEvents.kt` (UniFi), `protect/EventJudge.kt` (which events count), `protect/EventTally.kt` (the live count), `motion/` (the tablet's own detection), `protect/DetectionGrouping.kt` (one picture per visit), `protect/DetectionStore.kt` and `protect/DetectionIndex.kt` (saving).

## Which events become detections

UniFi Protect sends every event over one WebSocket: motion, smart detections (person, vehicle, animal, package ...), doorbell rings, and also the events of sensors, lights and the console itself. Protect's documentation says an event has a `type` (a string) and, for smart detections, a list of kinds, but it does not list the type names, and they have differed between Protect's own interfaces. So nothing in CamDeck depends on one exact spelling (`protect/EventJudge.kt`, pure and unit tested):

- **A person** is always shown.
- **People only on** (the default): nothing else is shown.
- **People only off**: an event with any kind (vehicle, animal, package ...) is shown, and so is any type that has `motion`, `smartdetect`, `ring` or `doorbell` in it, in any capitals (`motion`, `cameraMotion`, `smartDetectZone`, `doorbellRing` ...).
- A **sensor's or a light's own motion** (`sensorMotion`, `lightMotion`) is not a camera detection, and neither are the console's housekeeping events (a device disconnecting, a firmware update, a battery, a door opening ...).
- A **type nobody has heard of** is shown when it comes from a camera the console listed, and skipped otherwise: better to show something odd than to lose it silently.
- Protect only sends smart detections for the kinds switched on in each camera's own settings in Protect. If person detection is off there, no person event is ever sent.

The time of a detection is the event's own start. If that is more than 10 minutes away from the tablet's clock (either way), the tablet's time is used and Diagnostics says so once: an event "from an hour ago" used to be dropped the moment it arrived, because it was older than "Keep each detection for".

### The live status line

Settings \u2192 Cameras \u2192 UniFi detections \u2192 **Live status** says what the console is sending, for example:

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
- No picture anywhere: a placeholder thumbnail (a dot, or a person icon for a person).

If the console never gives an event picture (three events in a row where every try fails, and none ever worked), CamDeck stops asking for them until the connection restarts and uses snapshots only. Diagnostics says which of the two is happening ("Using Protect's saved detection pictures" or "Protect's saved detection pictures aren't available; using live snapshots only").

The public UniFi API has no cropped picture of the detected person or box coordinates (a request for them is open on Ubiquiti's community site), so the pictures are always the whole frame.

Detections from the tablet's own movement detection use a copy of the video picture taken at the moment of the detection.

## One picture per visit

Protect often sends **more than one detection of the same camera for one person walking by**, a few seconds apart, each with its own event id and its own picture. CamDeck keeps one strip entry per event id, so the strip then shows the same visit twice (or more). **Settings \u2192 Cameras \u2192 UniFi detections \u2192 Several detections for one visit** chooses what to do:

- **Show all of them** (the default, how it always worked);
- **Show only the first** of each visit;
- **Show only the latest** of each visit.

What counts as one visit (`DetectionGrouping.collapse`, pure and unit tested):

- Detections of **the same camera** that are within a chosen time (**Count detections as one visit when they are within**, 60 seconds to start with, 10 seconds to 5 minutes) of **the first detection of the visit**. The time is counted from the first one, not from each one to the next, so a long run of detections can't grow into one endless visit.
- **Different cameras are never combined.**
- It is decided from the time and the camera only. CamDeck does not look at the type of event Protect sent (zone, line, motion), because the strip's detection doesn't keep it, so two genuinely separate visits less than the chosen time apart on one camera are shown as one. Lower the time if that happens.
- Detections found by the tablet's own movement detection are not combined.

**The number on screen counts visits.** The strip's *Most shown at once* limit is applied after the detections have been combined, so with one picture per visit a limit of 5 shows five visits, not five pictures (which would have been two and a half visits). The saved detections use the same rule, so what is kept is what is shown.

**A shown detection without a picture borrows one.** If the first (or the latest) detection of a visit has no picture, because the snapshot failed or the event's own picture doesn't exist, it shows the picture of the nearest other detection of the same visit that has one: for *first* the later ones, for *latest* the earlier ones. Its own time, label and id stay, and its own picture replaces the borrowed one the moment it arrives (`collapseDetections`). Nothing is borrowed from another visit or another camera, nor with *Show all of them*. The saved copy follows the same rule.

A few things that follow from this:

- With *only the first*, the entry for a visit doesn't change when more detections of it arrive (except for the picture, above). With *only the latest*, the newest one replaces the earlier one in the strip.
- If a picture is open (tapped) when a newer detection replaces it, the big picture closes.
- Changing the choice applies at once to what is on screen. The saved copy catches up the next time a detection arrives.
- The two settings are saved in the app's small settings cache (`det_group_mode`, `det_group_sec`), not in the UniFi preferences file.

## What is kept

In memory, the newest detections of **every camera**: per camera 3 times *Most shown at once* (at least 12, at most 24), 40 in all. Before, one list of 12 was shared by all cameras, so one camera that reported plain motion every few seconds pushed everything else, including a quiet camera's person, out of the list within minutes; and with one picture per visit 12 events were only a few visits. Old detections still leave after *Keep each detection for*. Each detection holds a picture of roughly 0.5 to 2 MB, so a full list is a few tens of MB at the most (an estimate, not measured on the tablet).

On disk, only as many as the strip can show. **Each camera keeps its newest "Most shown at once" detections plus 2 to spare** (so 4 to 10 per camera, 7 with the default of 5), UniFi's and the tablet's own alike, and never more than 24 in all however many cameras there are. With one picture per visit chosen, the count is of visits. They are saved as `index.json` and one small JPEG each in `cacheDir/detections/`. A busy camera can't crowd out a quiet one, because each camera is counted on its own. That folder is part of the app's cache, so it survives app updates, is never part of Android's cloud backup, and may be cleared by Android if the tablet is very low on storage (the strip then simply starts empty). At start, those still within **Keep each detection for** (default 60 minutes) are put back in the strip, with their pictures; after that the folder mirrors the strip, and anything older or beyond the limit is deleted at the next pass.

It is built so it can't hurt anything else:

- it runs in its own scope on the IO threads and never on the main thread, and only reads what the strip already holds: no network, nothing asked of the camera or console;
- it does nothing unless UniFi detections or movement detection is on, and deletes what it saved when both are off;
- changes are written after two quiet seconds; a picture is written once, to a temporary file and then renamed (so is the index), so a half-written file is never read;
- every step is caught, including running out of memory or disk: a picture that can't be saved is left out, a damaged index or picture is skipped;
- five passes in a row where nothing could be written stop it, with a line in Diagnostics; switching detections off and on starts it again.

Each saved picture is the one already on screen (under about 640 px wide) at JPEG quality 80, which should be roughly 30 to 100 KB, so the folder stays within a few MB (an estimate, not measured on the tablet).

Not saved: the UniFi connection state, the "thumbnails work on this console" flag (learned again after a restart), the movement detector's learned background (a few seconds to learn again), which picture is enlarged, and Protect's event history (the integration API gives new events only, so the strip can't be refilled from the console, and events that happen while Settings is open or the app is in the background are not collected).

## When something doesn't show

Look at **Settings \u2192 Cameras \u2192 UniFi detections** first, in this order:

1. **"API key: saved, but this tablet couldn't unlock it yet"**: the tablet's key store wasn't ready (it sometimes isn't right after a boot). CamDeck tries again every 15 seconds for about five minutes and connects by itself when it works. If it never does, enter the key again.
2. **"The console refused the API key"**: the key was deleted, changed or lacks permission. It is tried again after 30 seconds, then less and less often (up to every 10 minutes).
3. **"Can't reach the console" / "Secure connection failed"**: address, network or certificate. It retries by itself (5 s, 10 s ... up to 2 minutes).
4. **Connected, but "No events received yet"**: the console sends nothing. Check that Protect's detections for that camera are on, and that you waited for a real event.
5. **Connected, with *skipped by People only***: switch People only off.
6. **Connected, with events shown but nothing in the strip**: the camera isn't linked to that Protect camera (**Detections on \u2026**, *None* or another camera), the camera tile is narrower than 300 dp (the strip is hidden on small tiles), or the home screen wasn't showing when the events came.
7. **Times that look wrong or events that vanish at once**: the console's clock is far from the tablet's; Diagnostics says so. Fix the console's time zone or time source.

Diagnostics (Settings \u2192 Diagnostics) has the rest: each kind of event seen, a picture that failed, the console's answers.

## Picture labels in the photo viewer

Separate from all of the above: **Settings \u2192 Photos \u2192 Picture labels** adds a small info button to the photo viewer that shows what Google ML Kit's image labeling recognises in the picture. See `info/PhotoLabels.kt`.
