# Detection pictures and saved detections

How the strip beside a camera gets its pictures, and what is kept when the app restarts. Code: `protect/ProtectEvents.kt` (UniFi), `motion/` (the tablet's own detection), `protect/DetectionStore.kt` and `protect/DetectionIndex.kt` (saving).

## Where a UniFi detection's picture comes from

Two pictures are possible, and a detection can have both in turn:

1. **A live snapshot of the camera** (`/cameras/{id}/snapshot`), asked for the moment the detection arrives, so the strip shows something at once. It is what the camera sees *then*, so for a person who has only just entered it may be an empty scene.
2. **Protect's own saved picture of the event** (`/events/{id}/thumbnail`). Protect most likely does not make it until the event has ended (a long-standing observation by people using Protect's unofficial API; the official API page for this call could not be read, so this is not confirmed). So CamDeck asks for it when the event's own update message says it has ended (`end` is set), three times, now and after 2.5 s and 6 s. If no "ended" message ever arrives, it asks once after 45 s. When it loads it replaces the snapshot; when it doesn't, the snapshot stays.

If the console never gives a saved picture (three events in a row where all the tries fail and none has ever worked), CamDeck stops asking for them until the connection restarts and uses snapshots only. Diagnostics says which of the two is happening ("Using Protect's saved detection pictures" or "Protect's saved detection pictures aren't available; using live snapshots only").

The public UniFi API has no cropped picture of the detected person or box coordinates (a request for them is open on Ubiquiti's community site), so the pictures are always the whole frame.

Detections from the tablet's own movement detection use a copy of the video picture taken at the moment of the detection.

## What is saved

Only as many as the strip can show. **Each camera keeps its newest "Most shown at once" detections plus 2 to spare** (so 4 to 10 per camera, 7 with the default of 5), UniFi's and the tablet's own alike, and never more than 24 in all however many cameras there are. They are saved as `index.json` and one small JPEG each in `cacheDir/detections/`. A busy camera can't crowd out a quiet one, because each camera is counted on its own. That folder is part of the app's cache, so it survives app updates, is never part of Android's cloud backup, and may be cleared by Android if the tablet is very low on storage (the strip then simply starts empty). At start, those still within **Keep each detection for** (default 60 minutes) are put back in the strip, with their pictures; after that the folder mirrors the strip, and anything older or beyond the limit is deleted at the next pass.

It is built so it can't hurt anything else:

- it runs in its own scope on the IO threads and never on the main thread, and only reads what the strip already holds: no network, nothing asked of the camera or console;
- it does nothing unless UniFi detections or movement detection is on, and deletes what it saved when both are off;
- changes are written after two quiet seconds; a picture is written once, to a temporary file and then renamed (so is the index), so a half-written file is never read;
- every step is caught, including running out of memory or disk: a picture that can't be saved is left out, a damaged index or picture is skipped;
- five passes in a row where nothing could be written stop it, with a line in Diagnostics; switching detections off and on starts it again.

Each saved picture is the one already on screen (under about 640 px wide) at JPEG quality 80, which should be roughly 30 to 100 KB, so the folder stays within a few MB (an estimate, not measured on the tablet).

Not saved: the UniFi connection state, the "thumbnails work on this console" flag (learned again after a restart), the movement detector's learned background (a few seconds to learn again), which picture is enlarged, and Protect's event history (the integration API gives new events only, so the strip can't be refilled from the console).

## Picture labels in the photo viewer

Separate from all of the above: **Settings \u2192 Photos \u2192 Picture labels** adds a small info button to the photo viewer that shows what Google ML Kit's image labeling recognises in the picture. See `info/PhotoLabels.kt`.
