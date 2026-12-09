# UI audit follow-up

This supplements `ui-audit.md`.

## Landed

- Home grid placement and decoding use the same bounds. Older layouts can retain tiles below the previous row limit. A move that would push a neighbor out of bounds leaves the layout unchanged. The add scan includes the last legal row. Saved collisions are repaired where there is room.
- JVM regression tests cover resize and save/reload, legacy migration, collisions, the final row, and all presets. The APK workflow runs release unit tests before publishing.
- Classic placement choices are replaced by edit-home guidance in grid mode. Zmanim field destinations remain available. Shared settings headings and wrapping controls have improved accessibility and RTL layout.
- Calendar event details use labeled Material controls, responsive sizing, and a separate reading text size under Settings > Screen layout.
- Photos setup no longer changes classic placement when saving the server. Grid mode directs users to Edit home screen. The default classic side-panel height is shown only when it applies and no custom card height overrides it. The photo viewer uses a wrapping toolbar and independent text sizing under Screen layout > Detail view text.
- Wide and tall grid clocks share date and event formatting, the Zmanim visibility rule, and the Fact/Vort action. The action holds the selected date while the dialog is open, including across Hebrew date rollover. The classic clock remains separate.

## Still open

- Finish the full calendar and weather icon pass, remaining feature-specific Light-mode contrast, and independent typography for other screens and individual clock lines.
- Bring the classic clock onto the shared formatting without changing its layout or Hebrew date rollover, event visibility, or Zmanim behavior.
- On the tablet, resize Google/Samsung widgets and reboot, check the largest text settings in small tiles, and enter and exit edit mode while a camera is live. A passing build and JVM tests do not verify these behaviors.
- On the tablet, test the Photos toolbar at the largest text setting in portrait and landscape, and verify slideshow, swipe, and zoom. Check both grid clock shapes with seconds, long Hebrew dates, and Vort test mode.
