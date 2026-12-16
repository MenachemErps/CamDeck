# Music UI: Material 3 pass (Dec 16)

A review of the music screens against Material 3 (m3.material.io), and what was changed. Files read for the review: `MusicHome.kt`,
`MusicBrowser.kt`, `MusicNav.kt`, `MusicStrip.kt`, `MusicViews.kt` and `Theme.kt`. Not reviewed yet: `MusicLibrary.kt`,
`MusicRows.kt` (only its use of `EqBars`), `MusicQueue.kt`, `ZemerBrowse.kt`, `ZemerNasViews.kt`.

## Changed

1. **Spoken labels on the media buttons.** Previous / play / pause / next were drawn shapes, so TalkBack read them as just "button"
   on the tile, the strip and the big player. They are Material Symbols now (`MusicIcons` in `MusicUi.kt`, vectors in the app so no
   icon library is added) with labels: Previous, Play, Pause, Next, Volume up / down, Shuffle, the repeat mode, Sleep timer.
2. **48 dp touch areas.** The strip's shuffle / repeat pills (about 24 dp), the Go to Album / Artist / Folder links (32 dp) and the
   dense pane's chips (the 48 dp minimum was switched off) all keep the 48 dp area now. The dense pane gets the room back by putting
   shuffle and repeat in the row with previous / play / next, and the sleep timer beside "Plays on"; `PANE_FIXED` is 316.
3. **Playing bars.** `EqBars` (and the strip's copy) recomposed every frame while music played. Now they step about nine times a
   second and only redraw.
4. **Portrait player.** A one-row mini player (cover, title, previous / play / next, a thin progress line) sits above the tabs; tap it
   or the arrow for the full controls, and the up arrow goes back. The library keeps most of the screen.
5. **Icons instead of emoji.** Lock (was a candle), sleep timer, network share, speaker, folder and pin are Material Symbols in the
   theme's colours. The library rows still use `trackSub` (with the globe) as before; they weren't reviewed.
6. **One set of parts.** The strip used its own copies of the icons, bars, cover tint, time and lock-time formats and subtitle. It uses
   the shared ones (`MusicUi.kt`, `MpArt`, `mpTime`, `mpWhen`) now.
7. **Type roles.** The tile, strip, home grid, times and Bluetooth tab use the theme's roles (titleMedium / titleSmall, bodyMedium /
   bodySmall, labelMedium / labelSmall) instead of fixed sizes.
8. **Shapes.** The theme's shape tokens: extraLarge for the tile, strip and player window, large for the pane, big covers, the mini
   player and Bluetooth rows, medium for the lock banner and album tiles, small for small covers.
9. **Colours.** The strip is a filled card in surfaceContainer with no outline. The lock is a banner with a lock on the
   tertiaryContainer (it isn't an error); player messages keep the warning colour because they report problems.
10. **Shuffle / repeat.** Icon toggle buttons (filled while on; Repeat one has its own symbol) in the player and the strip.
11. **Tabs.** A scrollable tab row, so the labels aren't cut short in portrait.
12. **Volume.** - and + buttons with a slider that has no tick marks (one tick per volume step was a row of dots).
13. **Cover colour.** `MusicArtSeed` picks the cover's most colourful hue (the old one-pixel average came out grey-brown) and the now-
    playing pane, the mini player and their buttons use a scheme made from it, at tones that keep 4.5:1 contrast at every hue
    (`MusicArtSeedTest`). Grey covers keep the app's colours.
14. **Home grid.** A play button on the cover instead of a Play text button under every tile, a visible More button (the menu was
    long-press only; long-press still works), a pin icon, and the same 150 dp width in Continue listening and the grid.

Not changed: a lock icon on the Zemer tab (couldn't confirm a PIN is always set, so it could say "locked" when it isn't).

## Not verified

No Kotlin compiler or Gradle in the environment these were written in: nothing here was compiled or run before pushing. CI is
the first build. Check on the tablet: the dense pane on the shortest window, the mini player in portrait, TalkBack labels.
