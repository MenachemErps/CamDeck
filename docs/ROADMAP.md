# CamDeck roadmap

Written December 10, 2026. Status is kept up to date at the end of each work session. **CI** means the build and unit tests passed. **Tablet** means it was checked on the Samsung tablet. A step is only finished once it has been checked on the tablet.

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

## Done (CI passed, merged; not yet checked on the tablet)

- Backups no longer contain the Settings PIN; restoring keeps the current PIN, update repo and auto-update setting (PR 75).
- Backup clean-up keeps the newest backup of each of the last 7 days and never deletes the one just written (PR 75).
- The 15-minute watchdog alarm uses the same rules as the keep-alive check, so it waits the "Come back after" time and never closes CamDeck's own pop-ups (PR 75).
- The boot receiver ignores actions that are not boot or package-replaced broadcasts (PR 75).
- Safe mode ends by itself after 24 hours without a crash (PR 75).
- Zemer Play all: Next on an album's last song starts the next album, an unplayable last song moves on to the next album, Repeat All loops every album, and songs Zemer adds later from other albums are removed from the queue (PR 76).
- Zemer library: one album id per album, and a container is read for albums at most every 12 hours (PR 77).
- CI builds pull requests, has one rolling "Build failing" issue, and Dependabot watches Gradle and Actions.

## Next

1. Tapo: let Tapo open in kiosk (lock-task) mode, and warn when CamDeck cannot bring itself back. Then check on the tablet that leaving Tapo always returns.
2. Zemer: save album names with recency (not insertion order) and save them off the main thread; keep album covers on disk so they survive a restart and work offline.
3. New music home page: a scrolling grid of album tiles that combines the tablet, the NAS and Zemer, with Continue listening and Recently added rows.
4. Security: update source hardening (the PIN to change it), encrypt keys at rest, plain HTTP only for LAN addresses, one log redactor for every secret, pin GitHub Actions to commit SHAs.
5. Reliability: Exo camera catch-up to live, Yom Tov lock without a calendar download, one Wi-Fi lock, a cap on download sizes.
6. UI: run `docs/tablet-ui-acceptance.md` in Light and Dark for every layout, then the back-button and idle-return rule on every full-screen view.

## Known and not yet fixed

- Zemer albums learned from search have no track numbers, so they play in the order Zemer lists them. A real order source is needed (to be confirmed on the tablet).
- Tablet and NAS music have no track numbers in the index.
- Plain HTTP is allowed for the whole app.
- Camera passwords, AI keys and tokens are stored as readable text in the app's private storage.
- Lint does not fail the build (`abortOnError` is off).

## On hold (code stays in the app, not worked on)

- CD ripper: real-disc test, USB permission flow, the Settings path in an error message, the service-stop race, the Android 15 data-sync time limit, re-ripping an existing disc.
- Shabbos lighting: issue 45 device test, and `LightSync.refind()` using `runBlocking`.
