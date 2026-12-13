# Movement detection on this tablet

For cameras that aren't UniFi Protect. Off for every camera until switched on in Settings → Cameras → Movement detection on this tablet.

| File | What it does |
|---|---|
| `motion/MotionAnalyzer.kt` | Pure arithmetic: running-average background on a 160-wide grayscale grid, changed-pixel threshold with a noise level, light-change filter, zone share, a trip line that follows the biggest moving blob, and (when asked) the box around that blob. Unit tested. |
| `motion/MotionConfig.kt` | Per-camera settings (own file `motion_detect`), saved as JSON; detections and status shared with the screens. |
| `motion/FrameGrabber.kt` | Copies a small picture from the video surface the player already draws (PixelCopy for a SurfaceView, getBitmap for a TextureView). No second stream, no second decode. |
| `motion/MotionEngine.kt` | One coroutine per switched-on camera: waits for a live, on-screen picture, grabs, analyses, adds a detection. |
| `motion/CropMath.kt`, `protect/DetectionFocus.kt` | Which part of the picture the small thumbnail shows (pure, unit tested), and where that is remembered per detection. |
| `motion/DetectionKinds.kt`, `motion/DetectionLabeler.kt`, `motion/MotionAiConfig.kt` | Naming what moved with ML Kit (below). |
| `player/LiveSessions.kt` | The running `CameraSession`s; a session lists itself on `start()` and leaves on `stop()`. |
| `ui/MotionStrip.kt` | Starts the engine for the camera while its switch is on; shows Protect and tablet detections in one strip. |
| `ui/MotionSettings.kt` | The settings card, the zone / line editor and the "What moved" card. |

## Safety

- Nothing runs unless the camera's switch is on. The engine has its own scope with a handler that only logs.
- Every check is wrapped. Five errors in a row stop detection for that camera (status line says so); switching off and on starts it again.
- A picture that can't be read slows the checks to one every 30 s.
- The wait between checks is at least four times what the last check cost, up to 4 s.
- It waits while the app is in the background, or the camera isn't live or on screen.

## What moved (optional, off by default)

Settings → Cameras → Movement detection on this tablet → **What moved**, three separate switches. They use Google ML Kit's image labeling, which is already in the app for the Photo check (nothing is added to the app), run on the tablet, and send nothing anywhere. They apply to movement the tablet finds itself, not to UniFi detections.

1. **Tell what moved.** After a movement is found, the moving part is looked at and the detection says Person, Animal or Vehicle instead of Motion ("Person (line)" for a line crossing). It is added to the strip first and renamed a moment later, so the strip never waits for it.
2. **Zoom the small picture onto the movement.** The analyzer reports the box around the biggest moving blob (inside the zones, when zones are drawn). The thumbnail shows that box with 60% of its size added on every side, at least 40% of the picture either way, in the thumbnail's own 16:9 shape; when that would be 85% or more of the picture, the whole picture is shown. The big picture that opens on a tap is always the whole frame. Only a *view* is stored (four numbers per detection, saved with the other saved detections), never a second picture.
3. **Ignore movement that is only plants, shadows or objects.** Needs (1). Only when things were recognised in the moving part and none of them was a person, animal or vehicle is the detection dropped. If nothing was recognised, if the look failed, timed out or was skipped because another was running, the detection is kept. Dropping happens before it is shown, so it waits for the look (at most 4 s); without this switch the look never delays anything.

### How it can't hurt anything

- One look at a time. A movement that arrives while a look is running is simply not named; nothing queues.
- A look has 4 s. On a timeout, an error or running out of memory the answer is "couldn't tell", which every caller treats as "keep the detection as it is".
- The model is loaded for one look and closed after it.
- Five failures in a row switch naming off until the switch is turned on again, and Settings says so.
- The detector never recycles or alters the picture a detection shows; only its own crop is freed.
- Everything runs on the engine's own scope. With the switches off none of this code runs and ML Kit isn't started.

### Speed and weight

Google publishes no figures for ML Kit's labeling, and none were measured here. So it is timed: the first 8 looks and any look over 1.5 s are written to Settings → Diagnostics ("Looked at a movement picture: Person 91%, Hair 80% -> person (143 ms)"), and Settings shows the latest look with the average. A look is one small picture (480 px wide at most, the moving part of it when there is one), at most one at a time and at most once per detection, which the quiet time (20 s by default) already spaces out.

### What it can't do

- ML Kit labeling says what is in a picture; it does **not** box things. The box here comes from the movement itself, not from the model.
- ML Kit's own object detector only sorts things into broad groups (home goods, fashion, food, plants, places) and is not used.
- UniFi detections are not zoomed: the public UniFi API gives no box, and without a separate person detector there is nothing to draw one from. Protect already says Person, Vehicle or Animal itself.
- Faces are not detected or recognised (decided against).
- The word lists in `DetectionKinds` are educated guesses at ML Kit's label wording (there is no list that is guaranteed to hold "Person"). They are meant to be tuned from the Diagnostics lines. Night pictures from infrared cameras may be labeled poorly; check before relying on the third switch.

## Not verified on a device

PixelCopy from a hardware-decoded video surface is allowed on most tablets, but some refuse; the status line then says "Can't read the picture". The first real-tablet checks are still open, and for the ML Kit part: that the labels come back, how long a look takes, and whether the lists recognise your cameras' pictures.
