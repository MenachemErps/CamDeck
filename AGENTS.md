# AGENTS.md — notes for contributors and AI assistants

How CamDeck is put together and the conventions that keep it working. User-facing docs are in `README.md`.

## What the app is

Single-activity Android app (Kotlin, Jetpack Compose, Material 3), package `app.camdeck`. Designed for a landscape tablet that is always on, usually set as the Home app or in device-owner kiosk mode. There is no emulator or device test in CI, so a passing build only proves that it compiles; say so when reporting changes.

## Build and release

- `.github/workflows/android.yml` builds every push to `main` without `[skip ci]` in the message. With the signing secrets set (see README) it publishes a release `v1.0.N`; without them it uploads a debug-signed APK artifact only.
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
| `data/Prefs.kt` | `Prefs.settings`, `Prefs.update { it.copy(...) }`, migrations, small cache |
| `data/AutoBackup.kt` | Backup files in Download/CamDeck, restore, calendar-sync switch |
| `info/DailyZmanim.kt` | Zmanim from Chabad.org / Hebcal with fallback, cache, 8-day preload |
| `info/JewishCalendar.kt` | Hebrew date (`HebrewDate`), Hebcal month data (`HebcalMonth`) |
| `info/WeatherRepository.kt` | Weather from NWS / Google / Open-Meteo |
| `info/CalendarRepository.kt`, `info/EventStore.kt` | Tablet calendars and CamDeck's own events, calendar copies |
| `info/InviteScanner.kt`, `info/InviteDates.kt` | Invitation photo → AI → event fields; Hebrew dates parsed locally |
| `info/TorahBits.kt` | Fact of the day and Friday vort (AI), daily limits, saved answers |
| `player/` | libVLC / ExoPlayer wrappers, stall detection, LIVE / NOT LIVE |
| `kiosk/` | Device-owner receivers, keep-alive service, watchdog, `CrashGuard` |
| `update/` | In-app updater from GitHub Releases |
| `ui/Dashboard.kt`, `ui/Panels.kt` | Main screen, clock bar, cards |
| `ui/ZmanimViews.kt` | Zmanim chips and the Zmanim settings section |
| `ui/Details.kt`, `ui/EventDetail.kt` | Big weather and calendar dialogs, event card |
| `ui/SettingsScreen.kt`, `ui/SettingsComponents.kt` | Settings; reuse `SettingsCard`, `ChoiceRow`, `SliderRow`, `SwitchRow`, `Hint` |
| `ui/EventEditor.kt`, `ui/InviteScan.kt` | Event editor (review before save), scanner UI |
| `info/ImmichMemories.kt`, `ui/ImmichViews.kt` | Immich memories photo card, viewer and Settings → Photos (memories only, key encrypted) |
| `music/MusicCache.kt` | Network music saved on the tablet, next track fetched ahead, album art for network tracks |
| `util/` | `EventLog` (Diagnostics), `NetUtil`, `NetworkMonitor`, `SunCalc` |

## Conventions

- Settings live only in `AppSettings`: add a field with a default, include it in `toJson`/`fromJson`, change it through `Prefs.update`. Renamed values get a migration in `Prefs.migrate`.
- Secrets (API keys, tokens) are never exported, backed up or logged.
- Hebrew text: use `bidiStyle()` for mixed-direction strings.
- Zmanim keys are the same for every source (`alos`, `shma`, `shkiah`, `candles`, `shabbosEnds`, …). Only the first zman still ahead today is highlighted, plus "Shabbos/Yom Tov ends" while Shabbos/Yom Tov is in progress.
- Downloads go through a mutex; failures keep the last good data on screen and say it's stale.
- Calendar copies are never duplicated or silently re-created; a missing copy is reported instead.
- Pop-ups use `ReturnWhenIdle` so the camera is never left covered.
- User-facing text is plain English, short, and says where to find things ("Settings → Zmanim").
