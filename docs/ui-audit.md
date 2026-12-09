# CamDeck UI audit and tablet verification

This pass focused on the home grid, clock and Torah actions, settings, appearance, text sizing, and Android widget hosting. It is not a full runtime audit. GitHub Actions assembles the APK; it does not exercise the UI on a tablet.

## What changed

- Wide and tall grid clocks use a single compact shortcut next to the Hebrew date. It opens the fact directly on regular days, and offers Fact and Vort on Friday or in Vort test mode. The classic clock and calendar use smaller icon actions. Reading dialogs use Material 3 colors and preserve saved answers, request limits, and bidirectional text.
- Settings starts at Screen layout, with navigation grouped by Display, Daily information, Media & AI, and Device & maintenance. Classic card order, geometry, and widget position/height are hidden while the grid is active. The classic preferences and saved grid are retained when switching modes.
- Screen layout offers Dark, Light, and Follow device, with wallpaper colors on supported Android versions. The default is still Dark. Dashboard, Settings, Daily fact, Friday vort, and each built-in home tile have text controls. Tile scaling layers on top of dashboard scaling; it does not change grid dimensions. Third-party widgets own their own typography.
- The Android widget host reports measured width and height in dp to the provider after the layout settles. The grid resize handle changes the frame; provider support determines whether the contents reflow. No widget tap permission changes were made.
- Adding/removing Zmanim in grid edit mode no longer writes field placement immediately. Done or idle-save applies the change; Undo and Cancel do not change the stored placement. The wide clock checks the saved grid for the weather tile rather than treating the classic weather placement as authoritative.

## Follow-up findings

- `HomeLayout.place` can push a neighboring tile beyond `MAX_ROWS`, while `HomeTile.fromJson` clamps its coordinates on reload. `firstFree` also excludes the final legal starting row from its scan. Add pure layout tests before changing the bounds or migration, including an overflow layout, resize collision, and save/reload round trip.
- Audit remaining placement and height controls inside feature-specific Music, Photos, and Zmanim settings. Some values also affect classic seeding or other display paths; do not remove stored preferences until those readers are accounted for.
- The classic clock, wide grid clock, and tall grid clock still have separate date, event, and Zmanim formatting paths. Consolidate their shared presentation data and Torah action in a follow-up so future fixes cannot land on only one clock variant.
- Per-tile text sizing covers built-in grid tiles, not each individual text line or every separate dialog. Check large text on fixed-height cards, especially the clock, month grid and weather rows, before raising the available range.
- Settings and grid picker now use vector icons, but the weather condition artwork, calendar controls, and other feature-specific screens still need a consistent visual and accessibility pass. Check fixed overlay colors separately from normal Light-mode surfaces.

## Tablet smoke test

1. On a normal day, open the daily fact from both clock shapes. Turn on Settings > Zmanim > Vort test mode and confirm the same shortcut offers both choices. Verify mixed Hebrew and English, saved answer reuse, and that each reading size changes only its own dialog.
2. Test Light, Dark and Follow device. In portrait and landscape, inspect the clock with seconds, a long Hebrew date, upcoming events and Zmanim visible. Repeat with the largest dashboard and clock text settings. Check the settings rail and the full calendar for contrast and clipping.
3. Bind a Google Weather or Samsung Calendar widget in Settings > Widgets. Add it from Edit home screen, resize both axes, tap Done and reboot. Check whether the provider reflows and whether the saved size is restored. Repeat with widget tapping disabled.
4. Add and remove the Zmanim tile, then try Undo, Cancel, Done and idle-save. Confirm field placement changes only after saving. Resize neighboring tiles and check for overlap after restart.
5. Switch Grid > Classic > Grid and confirm both layouts retain their own sizing and order. Open and close grid editing while the camera is live; verify no playback restart or frozen frame. Verify the music Shabbos block and auto-return still work.
