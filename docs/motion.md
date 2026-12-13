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
| `motion/PictureGrabRules.kt`, `ui/MotionPictureGrab.kt` | "Get a picture now" in the zone and line editor: the pure limits and decisions (unit tested) and the short-lived player that takes the picture in Settings (below). |
| `player/LiveSessions.kt` | The running `CameraSession`s; a session lists itself on `start()` and leaves on `stop()`. |
| `ui/MotionStrip.kt` | Starts the engine for the camera while its switch is on; shows Protect and tablet detections in one strip. |
| `ui/MotionSettings.kt` | The settings card, the zone / line editor and the "What moved" card. |

## Safety

- Nothing runs unless the camera's switch is on. The engine has its own scope with a handler that only logs.
- Every check is wrapped. Five errors in a row stop detection for that camera (status line says so); switching off and on starts it again.
- A picture that can't be read slows the checks to one every 30 s.
- The wait between checks is at least four times what the last check cost, up to 4 s.
- It waits while the app is in the background, or the camera isn't live or on screen.

## Drawing zones and the line

The zone and line editor draws on a small picture of the camera. **Settings replaces the home screen, so no camera is playing while Settings is open**, and the detector (which only runs on the home screen) has nothing to give. So the editor has its own way to get a picture:

- **Get a picture now** (or **Get a fresh picture** when there already is one) opens that one camera inside the card for a few seconds, waits until pictures are arriving, takes one with the same `FrameGrabber` the detector uses, saves it where the editor looks for it, and closes the camera again. The little live box shows "Connecting to …" and then "Taking the picture…". **Cancel** stops it at any time.
- It uses the camera's low-res stream when it has one (a picture to draw on doesn't need more), has its own player and no sound (the same kind of player as the small second camera), and only one camera is opened at a time from Settings: the other cards' buttons are switched off meanwhile.
- It gives up after **25 seconds** and says why in plain words ("The camera didn't give a picture in 25 seconds (connecting).", "This camera has no stream address.", "the video surface isn't ready", "Can't …"). A black picture (a video surface that hasn't been drawn yet) isn't taken; it just waits for the next one. The player is released however the attempt ends or if the screen is left, and the picture is written to a temporary file and then renamed, so the editor never reads half of it. The result is also a line in Settings → Diagnostics.
- The detector also saves a picture by itself at its first successful check and then once a minute **while the camera is on the home screen**. The editor looks for that file every 3 seconds until there is one, so a picture saved that way appears without pressing anything.

A tablet that refuses to hand over a hardware-decoded picture (see below) will refuse here too: the message then says so, and the zone editor can't be used on that tablet until that is solved.

The README still says to leave the camera on the display for a minute before drawing zones; that is no longer needed.

## What moved (optional, off by default)

Settings → Cameras → Movement detection on this tablet → **What moved**, three separate switches. They use Google ML Kit's image labeling, which is already in the app for the Photo check (nothing is added to the app), run on the tablet, and send nothing anywhere. They apply to movement the tablet finds itself, not to UniFi detections.

1. **Tell what moved.** After a movement is found, the moving part is looked at and the detection says Person, Animal or Vehicle instead of Motion ("Person (line)" for a line crossing). It is added to the strip first and renamed a moment later, so the strip never waits for it.
2. **Zoom the small picture onto the movement.** The analyzer reports the box around the biggest moving blob (inside the zones, when zones are drawn). The thumbnail shows that box with 60% of its size added on every side, at least 40% of the picture either way, in the thumbnail's own 16:9 shape; when that would be 85% or more of the picture, the whole picture is shown. The big picture that opens on a tap is always the whole frame. Only a *view* is stored (four numbers per detection, saved with the other saved detections), never a second picture.
3. **Ignore movement that is only plants, shadows or objects.** Needs (1). Only when things were recognised in the moving part and none of them was a person, animal or vehicle is the detection dropped. If nothing was recognised, if the look failed, timed out or was skipped because another was running, the detection is kept. Dropping happens before it is shown, so it waits for the look (at most 4 s); without this switch the look never delays anything. **An ignored movement does not start the quiet time**: the next movement may be looked at about 3 seconds later, so a person arriving right after a shadow is still reported. The log says the first ignored movement and then every 25th ("movement ignored … 25 so far"), so a swaying branch doesn't fill Diagnostics.

### How the labels become Person, Animal or Vehicle

`DetectionKinds.classify`, in this order, from the label words (case and spaces don't matter):

1. a **strong** person word (Person, People, Human, Selfie, Crowd, Face, Beard, Smile) → Person;
2. an animal word (Dog, Cat, Bird, Fur, Carnivore, …) → Animal. A body-part or clothing word (Leg, Hand, Arm, Clothing, Jacket, Hat …) is only a **weak** person word, because a dog can be labeled "Leg", so a weak word alone does not beat an animal word;
3. a weak person word → Person;
4. a vehicle word (Car, Wheel, Truck, …) → Vehicle;
5. only words that say nothing about what is there (Darkness, Night, Black, Monochrome, Black and white, Blur, Pattern, Texture, Light, …) → *nothing recognised*, so the detection is kept (an infrared night picture of a person can come back as just these);
6. anything else (Tree, Grass, Sky, Leaf, …) → *only plants, shadows or objects*, the one case the third switch drops.

The lists are educated guesses at ML Kit's wording and are meant to be tuned from the Diagnostics lines.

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
- Night pictures from infrared cameras may be labeled poorly; check before relying on the third switch.

## Not verified on a device

PixelCopy from a hardware-decoded video surface is allowed on most tablets, but some refuse; the status line then says "Can't read the picture". The first real-tablet checks are still open: that "Get a picture now" connects and takes a picture in Settings on your tablet (both with libVLC and with ExoPlayer cameras), how long it takes, and, for the ML Kit part, that the labels come back, how long a look takes, and whether the lists recognise your cameras' pictures.
