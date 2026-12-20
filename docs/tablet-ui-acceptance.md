# Samsung tablet UI acceptance

A green APK build does not verify the Samsung launcher providers, live camera, or visual layout. Record the APK version, Android version, orientation, theme, and text size for any failure. Do not include camera URLs or API keys in screenshots or logs.

- [ ] **Widget resize and reboot:** Add one Google and one Samsung widget. Resize each in both directions, save, and reopen CamDeck. Reboot and confirm each widget stays bound and in the saved tile. Confirm each provider that supports responsive layouts uses the new dimensions; note provider name and exact tile size if it does not.
- [ ] **Live camera during edits:** Start the UniFi Protect stream. Enter Edit home screen, move and resize a non-camera tile, save, and repeat with Cancel. The stream should not show Paused or require manual recovery. Repeat while resizing the camera tile and note any black frames or reconnection.
- [ ] **Largest text in small tiles:** Check both grid clock shapes with seconds, a long Hebrew date, a long event, and Zmanim. In the tall clock, scroll to the bottom and confirm the last line is reachable. Check the weather, calendar, and Photos tiles at their minimum sizes. No essential control should be unreachable.
- [ ] **Clock rollover:** Compare Classic and both grid clocks around the configured Hebrew date boundary. Check date, event visibility, weekly Zmanim, and the Fact/Vort shortcut, including Vort test mode.
- [ ] **Detail screens:** In Light and Dark, portrait and landscape, open forecast and scroll both forecasts; navigate months, select a day, and scan an invitation; open Photos and test slideshow, swipe, and zoom. At the largest text setting, verify that the event editor can still reach Save, Cancel, and the photo controls, and that native pickers remain readable.
- [ ] **Hebrew block and icons (Dec 9):** On a Friday or with Vort test mode on, the Fact and Vort buttons sit one above the other at the end of the Hebrew block with the date and parsha lines against their right edge and a clear gap. Off Fridays the lone Fact button is larger. In Light and Dark the single-color Fact and Vort icons follow the content color (including custom clock block colors); the invitation-scan icon remains colorful. On a narrow clock tile the two buttons sit side by side below the date.
- [ ] **Settings gear (Dec 9):** The gear sits in the top-right corner over the weather tile without covering text, opens Settings, shows its setup dot when setup is incomplete, and disappears in Edit home screen.
- [ ] **Weather tile (Dec 9):** The tile shows Feels, Sunrise and Sunset (and Rain when it is worth showing) on one row without scrolling, with the compact Hourly band and the Daily band under it. Resize it shorter and confirm bands drop whole rather than being cut, and narrower to confirm chips drop instead of scrolling.
- [ ] **Zmanim card (Dec 9):** With 4, 5 and 6 times (and with the Shabbos times on), the chips form a balanced grid, are centered, and the card does not scroll when everything fits. At the largest text size nothing is cut off; it scrolls only if it truly cannot fit.
- [ ] **Colors (Dec 9):** Settings → Colors: change each part (clock blocks, calendar background and holiday days, Zmanim card, boxes and next-time box) to a preset and to a hex code, and move strength from 100% down to 10% in Light and Dark. Text stays readable, the weekday band and Shabbos days follow the calendar color, Reset all colors restores the theme, and Zmanim next to the clock or under the camera are unchanged.
- [ ] **Photos by Hebrew date (Dec 9):** With an API key that has `asset.read`, switch Settings → Photos to the Hebrew-date mode, press Test and Refresh now. The Diagnostics log shows the Hebrew date line and the card shows pictures labeled with their Hebrew date. Without `asset.read` the Test button says the permission is missing. The next morning, Diagnostics shows "Preloaded N of N full-size pictures" and the photos open without waiting. After the Hebrew date changes, pictures from the previous list are gone from the tablet.

## Spotify acceptance

These checks are not yet marked passed. Timing values below are the plan's targets, not measured results. Do not share account tokens or unapproved metadata in logs or screenshots.

Do each and note the result:

- [ ] **Fresh-user test.** Use a tablet (or a reset install) and a Spotify account that has never been used with CamDeck, and follow only the in-app checklist, no other help. Write down every place you were unsure. Also try each mistake on purpose: a wrong Client ID, forgetting to add the account in User Management, a wrong redirect address, cancelling the sign-in, Spotify not installed. Each must show the appropriate plain sentence or setup hint from [the Spotify guide](spotify.md#if-setup-fails).
- [ ] Settings → Music → Spotify: connect, choose the tablet, approve two artists (one by link, one by search). The Spotify tab appears in the player and lists only those two.
- [ ] Open an artist, an album, tap a song: it plays within a few seconds with the cover, title and artist shown.
- [ ] Previous, next, pause, shuffle and repeat work.
- [ ] **Approved list is closed:** open the Spotify app on the tablet, play a song by an artist that is **not** approved. Within about 2 seconds it pauses. The CamDeck Spotify tab shows only "Stopped: that isn't on the approved list." and no name or picture. Diagnostics shows only the generic line.
- [ ] Play an approved album that contains a song with a guest artist who isn't approved (find one): the song is not in CamDeck's list, and CamDeck never starts it.
- [ ] Let an album finish. If Spotify continues into unapproved songs (autoplay), they are paused.
- [ ] Play something from a phone logged in to the same account on **another** device: the tablet is not affected and the phone isn't paused.
- [ ] Shabbos / Yom Tov lock: during a lock (or by setting the lock to cover now), playing is refused with the lock sentence and playing music is paused.
- [ ] Close Spotify's app completely, then press play in CamDeck: you get "Open the Spotify app on this tablet once, then try again."
- [ ] Turn Wi-Fi off for 30 seconds while music plays and back on: no crash, the tab recovers by itself.
- [ ] Disconnect in Settings, then try to play: the Spotify tab either hides when disabled or shows the fixed not-set-up message without playback controls; a pending command should return the generic connection message.
- [ ] Reboot the tablet: Spotify tab still works after opening Spotify once; no sign-in needed again.
- [ ] **Speed.** Switch on Settings → Diagnostics → More logging → *Spotify music*. Tap 10 different songs and read the numbers in the log: the screen changes in under 100 ms; "Play request sent after" is under 300 ms; "Song playing" is about 1 s (write down what you really get). Pause, next and previous respond on screen at once.
- [ ] **Instant screens.** Open an artist and an album, go back, open them again: they appear at once. Turn Wi-Fi off and open them again: the saved lists still show.
- [ ] **No pause-the-wrong-song race.** While an unapproved song is playing from the Spotify app, press an approved song in CamDeck: the approved song starts and keeps playing (it is not paused by the gate). Repeat 5 times.
- [ ] **Smooth.** Watch the progress bar and covers while music plays and while scrolling a big artist: no stutter, no flicker when you press buttons quickly.
- [ ] **Settings PIN:** Without a Settings PIN, management is unavailable; configure the PIN, verify management is available only after unlocking Settings, and that no search or setup is accessible in the player.
- [ ] **Handover:** Play a local or network song and start an approved Spotify song in CamDeck; the local player pauses. Start or resume local playback (also try speaker play and a queue jump); Spotify pauses. Test rapid changes and record any delay or overlap.

- [ ] **Immich video length:** In the viewer, play 60-, 61-, 90-, 180- and 300-second clips under the single-file size cap; a 301-second clip shows the duration reason. Try a slow download longer than the home-return delay (progress should keep the viewer open), cancel and retry, and check that an oversized video or full video cache shows the separate size reason rather than a duration refusal.

### Material 3 Expressive
- Upgrade with a custom theme, tile tints and both layouts saved. Confirm the mode starts off. Search for Expressive and toggle it on. Check all six presets, My colors and the preview. Restart with a preset on, then turn it off and check the previous theme, wallpaper preference, text sizes and both grids.
- On a small tablet, confirm Automatic indicates Compact. Verify the separate gear and pencil, unchanged clock and event space, thumbnail spacing and lack of entry animations. Resize the window and check both manual overrides survive restarting and toggling Expressive.
- In Standard grid mode, verify the toolbar dims, wakes and respects Settings and editing PINs. Check grid drag targets, clock with seconds, Hebrew text, and next zman override on narrow and wide tiles. In classic mode check the existing gear and camera layout.
- Focus and return from a camera. Check live, frozen and reconnecting labels. Check person, animal, vehicle and doorbell thumbnails, 12/24-hour times, motion details and calendar, weather, music and photo openings, including with system animations disabled.

- In both appearance modes, verify the monochrome calendar and scroll icons retain their familiar shape on the clock and in the fact and vort dialogs. Old backups with the retired icon switch enabled must show the same icons. The kids' star and invitation scan remain unchanged.
