# AGENTS.md — notes for contributors and AI assistants

How CamDeck is put together and the conventions that keep it working. User-facing docs are in `README.md`.

## What the app is

Single-activity Android app (Kotlin, Jetpack Compose, Material 3), package `app.camdeck`. Designed for a landscape tablet that is always on, usually set as the Home app or in device-owner kiosk mode. There is no emulator or device test in CI, so a passing build only proves that it compiles; say so when reporting changes.

## Build and release

- `.github/workflows/android.yml` builds every push to `main` (and to `material3` and `redesign/**` test branches) without `[skip ci]` in the message. With the signing secrets set (see README) a push to `main` publishes a release `v1.0.N`; other branches and builds without secrets only upload an APK artifact.
- On failure it opens an issue "Build failed: run N" with the failing step and compiler errors.
- Multi-file changes: push the parts with `[skip ci]` and let only the final commit build.
- Toolchain: JDK 17, Android SDK 36, build-tools 36.0.0, Gradle 8.14.
- Never commit a keystore or a password. Signing comes only from secrets.

## Web addresses in source files

Some AI upload tools replace web-address host names with a placeholder. To stay safe:

- In Kotlin, build hosts from pieces, e.g. `"https://" + listOf("www", "hebcal", "com").joinToString(".")`.
- Avoid literal scheme-plus-host addresses in any file.
- `scripts/restore-urls.py` runs first in the workflow and repairs the known XML and Kotlin files. If you add a file that must contain a literal host (XML namespaces), add it there.

## Source map (`app/src/main/java/app/camdeck/`)

| Path | Role |
|---|---|
| `CamDeckApp.kt`, `AppState.kt` | Application start, activity and touch state |
| `data/Models.kt` | `AppSettings` (one JSON document: `toJson` / `fromJson`) and enums |
| `data/Prefs.kt` | `Prefs.settings`, `Prefs.update { it.copy(...) }`, migrations; cache in its own file (`getCache`/`putCache`) |
| `data/Extras.kt` | Newer settings (`ExtraPrefs`): music, Immich, card order, home screen grid |
| `data/HomeLayout.kt` | Home screen grid model: `HomeTile`, push-down placement, tidy, presets, classic → grid |
| `data/AutoBackup.kt` | Backup files in Download/CamDeck, restore, calendar-sync switch |
| `info/DailyZmanim.kt` | Zmanim from Chabad.org / Hebcal with fallback, cache, 8-day preload |
| `info/JewishCalendar.kt` | Hebrew date (`HebrewDate`), Hebcal month data (`HebcalMonth`) |
| `info/WeatherRepository.kt` | Weather from NWS / Google / Open-Meteo |
| `info/CalendarRepository.kt`, `info/EventStore.kt` | Tablet calendars and CamDeck's own events, calendar copies |
| `info/InviteScanner.kt`, `info/InviteDates.kt` | Invitation photo → AI → event fields; Hebrew dates parsed locally |
| `info/TorahBits.kt` | Fact of the day and Friday vort (AI), daily limits, saved answers |
| `player/` | libVLC (one shared `VlcEngine`) / ExoPlayer wrappers, stall detection, LIVE / NOT LIVE |
| `kiosk/` | Device-owner receivers, keep-alive service, watchdog, `CrashGuard` |
| `update/` | In-app updater from GitHub Releases |
| `ui/Dashboard.kt`, `ui/Panels.kt` | Main screen (grid or classic), clock bar, cards |
| `ui/HomeGrid.kt` | Home screen grid: tiles, edit mode (drag, resize, add, remove, undo, layouts), big clock tile |
| `ui/ZmanimViews.kt` | Zmanim chips and the Zmanim settings section |
| `ui/Details.kt`, `ui/EventDetail.kt` | Big weather and calendar dialogs, event card |
| `ui/SettingsScreen.kt`, `ui/SettingsComponents.kt` | Settings; reuse `SettingsCard`, `ChoiceRow`, `SliderRow`, `SwitchRow`, `Hint` |
| `ui/CardOrder.kt` | Settings → Screen layout: home screen switch and the classic card order |
| `ui/EventEditor.kt`, `ui/InviteScan.kt` | Event editor (review before save), scanner UI |
| `info/ImmichMemories.kt`, `ui/ImmichViews.kt` | Immich memories photo card, viewer and Settings → Photos (memories only, key encrypted) |
| `music/MusicCache.kt` | Network music saved on the tablet, next track fetched ahead, album art for network tracks |
| `util/` | `EventLog` (Diagnostics), `NetUtil`, `NetworkMonitor`, `NetBudget` (network priority for the video), `SunCalc` |

## Conventions

- Settings live only in `AppSettings`: add a field with a default, include it in `toJson`/`fromJson`, change it through `Prefs.update`. Renamed values get a migration in `Prefs.migrate`.
- Secrets (API keys, tokens) are never exported, backed up or logged.
- Hebrew text: use `bidiStyle()` for mixed-direction strings.
- Zmanim keys are the same for every source (`alos`, `shma`, `shkiah`, `candles`, `shabbosEnds`, …). Only the first zman still ahead today is highlighted, plus "Shabbos/Yom Tov ends" while Shabbos/Yom Tov is in progress.
- The camera video has network priority. Background requests call `NetBudget.awaitQuiet()` first; large transfers read in `NetBudget.CHUNK` pieces through `NetBudget.bulk` (or `NetBudget.playback` for music being played). Never add a full-speed bulk download.
- Main-thread cost: the display runs for days, so anything drawn on it should only redraw as often as it changes. Clocks without seconds and cards that show "minutes ago" tick once a minute (`rememberNow()` in `ui/Panels.kt`), not once a second. No storage writes on the main thread for routine work (the event log writes on its own thread). There is one shared libVLC engine (`VlcEngine`); never create a `LibVLC` per camera.
- Settings (`camdeck`), cached data (`camdeck_cache`) and the music queue (`camdeck_music`) are separate preference files, because Android rewrites a whole file on every change. Use `Prefs.putCache` for downloaded data, never the settings document.
- Downloads go through a mutex; failures keep the last good data on screen and say it's stale.
- Calendar copies are never duplicated or silently re-created; a missing copy is reported instead. Before inserting a copy, `EventStore.mirror` re-links an identical existing one; tablet events matching a CamDeck event's title and start are hidden from CamDeck's views even when the saved copy ID is missing.
- Pop-ups use `ReturnWhenIdle` so the camera is never left covered. Home screen edit mode does too (it saves and leaves).
- Home screen tiles use the same card keys as the classic layout (`camera`, `clock`, `weather`, `month`, `agenda`, `zmanim`, `music`, `photos`, `w<widgetId>`). A new card needs a key in `HomeLayout.BUILT_IN`, a title, icon and sizes there, and a branch in `TileContent` (`ui/HomeGrid.kt`). If it loads data in `Dashboard`, also load it when its key is in `gridKeys`.
- The tile tree keeps the same shape in and out of edit mode (`key(tile.key)`, always-present scroll container) so camera players are never restarted by editing.
- User-facing text is plain English, short, and says where to find things ("Settings → Zmanim").
