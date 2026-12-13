# Movement detection on this tablet

For cameras that aren't UniFi Protect. Off for every camera until switched on in Settings \u2192 Cameras \u2192 Movement detection on this tablet.

| File | What it does |
|---|---|
| `motion/MotionAnalyzer.kt` | Pure arithmetic: running-average background on a 160-wide grayscale grid, changed-pixel threshold with a noise level, light-change filter, zone share, and a trip line that follows the biggest moving blob. Unit tested. |
| `motion/MotionConfig.kt` | Per-camera settings (own file `motion_detect`), saved as JSON; detections and status shared with the screens. |
| `motion/FrameGrabber.kt` | Copies a small picture from the video surface the player already draws (PixelCopy for a SurfaceView, getBitmap for a TextureView). No second stream, no second decode. |
| `motion/MotionEngine.kt` | One coroutine per switched-on camera: waits for a live, on-screen picture, grabs, analyses, adds a detection. |
| `player/LiveSessions.kt` | The running `CameraSession`s; a session lists itself on `start()` and leaves on `stop()`. |
| `ui/MotionStrip.kt` | Starts the engine for the camera while its switch is on; shows Protect and tablet detections in one strip. |
| `ui/MotionSettings.kt` | The settings card and the zone / line editor. |

## Safety

- Nothing runs unless the camera's switch is on. The engine has its own scope with a handler that only logs.
- Every check is wrapped. Five errors in a row stop detection for that camera (status line says so); switching off and on starts it again.
- A picture that can't be read slows the checks to one every 30 s.
- The wait between checks is at least four times what the last check cost, up to 4 s.
- It waits while the app is in the background, or the camera isn't live or on screen.

## Not verified on a device yet

PixelCopy from a hardware-decoded SurfaceView is allowed on most tablets, but some refuse; the status line then says "Can't read the picture". The first real-tablet check is open.
