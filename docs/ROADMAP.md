# CamDeck roadmap

Updated December 10, 2026. **CI** means the build and unit tests passed. **Tablet** means it was checked on the Samsung tablet. A step is only finished once it has been checked on the tablet. Nothing below has been checked on the tablet yet.

## Direction

| Area | Status |
|---|---|
| Cameras and dashboard | Core |
| Music and Zemer | Main focus |
| Tapo app, and always returning to CamDeck | Main use |
| Calendar, zmanim, weather, Immich photos | Keep working |
| CD ripper | On hold |
| Shabbos lighting (Kasa) | On hold |

Pulling the tablet back to CamDeck from other apps is on purpose (nobody should have to find the way back). It is not a bug.

## Done (CI passed and merged; not yet checked on the tablet)

- Backups no longer contain the Settings PIN; restoring keeps the current PIN, update repo and auto-update setting.
- Backup clean-up keeps the newest backup of each of the last 7 days and never deletes the one just written.
- The 15-minute watchdog alarm uses the same rules as the keep-alive check (waits the "Come back after" time, never closes CamDeck's own pop-ups, never wakes a screen that is off).
- The boot receiver ignores actions that are not boot or package-replaced broadcasts.
- Safe mode ends by itself after 24 hours without a crash.
- Tapo is allowed in kiosk lock-task mode, and the keep-alive notification says when CamDeck cannot bring itself back.
- Zemer Play all: Next on an album's last song starts the next album, an unplayable last song moves on, Repeat All loops every album, songs Zemer adds later from other albums are removed.
- Zemer library: one album id per album, each album filed under one artist, a search for the rest of each known album, albums read only after Zemer's queue stops growing, album memory forgets the least recently seen song first and saves off the main thread.
- Music library: open an artist to see its albums and singles, open an album to pick a song; a new Home page with every album from every source as cover tiles.
- Every log line passes through a redactor (camera logins, API keys, tokens).
- Yom Tov lock: when a havdalah is missing from the calendar data, the candle lightings that follow within about a day are chained into one run, so no day of a two-day Yom Tov is left unlocked.
- CI builds pull requests, one rolling "Build failing" issue, Dependabot for Gradle and Actions, README and NOTICE brought up to date.

## Next

1. Tablet checks for everything above (see the checklist in each pull request).
2. Zemer: albums learned from search have no track numbers. After a Sync with Zemer idle, the event log says whether Zemer sends them; if it does, use them to order those albums.
3. Music home page: Continue listening row, saved album covers (see the covers pull request), "Recently added" (needs a date per song), a letter jump bar, one tile per album when it exists in two sources.
4. Security that needs a tablet test first: encrypt camera passwords and keys at rest (a bad migration would make cameras lose their logins), update source hardening (Android already refuses an update signed with another key).
5. Reliability that touches the camera player: Exo catch-up to live (VLC has it), one Wi-Fi lock instead of two, a size cap on HTTP downloads.
6. UI: run `docs/tablet-ui-acceptance.md` in Light and Dark for every layout, then the back-button and idle-return rule on every full-screen view.

## Known and not yet fixed

- Tablet and NAS music have no track numbers in the index.
- Plain HTTP is allowed for the whole app (Android cannot limit it to a range of local addresses).
- Camera passwords, AI keys and tokens are stored as readable text in the app's private storage.
- A first run with no internet has no Yom Tov data at all; only Shabbos is locked until the calendar has downloaded once.
- Lint does not fail the build (`abortOnError` is off).

## On hold (code stays in the app, not worked on)

- CD ripper: real-disc test, USB permission flow, the Settings path in an error message, the service-stop race, the Android 15 data-sync time limit, re-ripping an existing disc.
- Shabbos lighting: issue 45 device test, and `LightSync.refind()` using `runBlocking`.
