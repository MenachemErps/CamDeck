# UI audit follow-up

This supplements `ui-audit.md`.

## Landed

- Grid placement and reload use the same bounds, repair saved collisions where space permits, and reject moves that would push another tile out of bounds. The release workflow runs JVM grid regression tests before publishing.
- Grid mode hides classic placement selectors and the Photos height control without deleting classic preferences. Photos, event details, full forecast, and full calendar have separate detail-view text sizes.
- Wide and tall grid clocks, the Classic bar, and the camera-only clock overlay share time, Hebrew date, and event formatting. The Classic bar and grid clocks share Zmanim visibility and the Fact/Vort action. The camera-only overlay still omits seconds.
- The weather card and full forecast use drawn condition icons, improved contrast, and layouts that account for available space. The full forecast retains hourly scrolling and daily temperature ranges.
- Month navigation has labeled buttons. The full calendar puts the schedule below the grid at narrow widths and beside it on wider displays. Month navigation moves the selected day into the new month. The dashboard month tile uses the active layout to decide whether the clock already shows the Hebrew date and parsha.

## Still open

- Independent sizing for individual clock lines and other feature screens, plus an app-wide Light-mode review beyond the changed weather and calendar surfaces.
- Tablet: resize Google/Samsung widgets and reboot; check largest text in small tiles; enter and exit edit mode while a camera is live.
- Tablet: compare Classic, wide, and tall clocks around Hebrew date rollover, with seconds, a long event name, Zmanim, and Vort test mode. Check Photos toolbar, slideshow, swipe, and zoom.
- Tablet: check forecast scrolling and daily range bars, calendar month navigation and selected-day schedule, invitation scan, and the largest forecast/calendar text sizes in portrait and landscape in both themes.
