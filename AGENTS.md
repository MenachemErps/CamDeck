# AGENTS.md: notes for contributors and AI assistants

How CamDeck is put together and the conventions that keep it working. User-facing docs are in [README.md](README.md).

## What the app is

Single-activity Android app (Kotlin, Jetpack Compose, Material 3), package `app.camdeck`. Designed for a landscape tablet that is always on, usually set as the Home app or in device-owner kiosk mode. CI runs release JVM tests and builds the APK. It does not run an emulator or verify real tablet behavior.

## Build and release

- `.github/workflows/android.yml` builds pushes to `main`, `material3` and `redesign/**` without `[skip ci]`. It runs `:app:testReleaseUnitTest :app:assembleRelease` before uploading or publishing. With signing secrets configured, `main` publishes `v1.0.N`; other branches and builds without secrets only upload an APK artifact.
- On failure it opens an issue "Build failed: run N" with the failing step and compiler or test errors.
- Commit dependent source and settings changes together. Build on a test branch before merging risky UI changes. Don't change unrelated dependencies to add a test or fix a UI issue.
- Toolchain: JDK 17, Android SDK 36, build-tools 36.0.0, Gradle 8.14.
- Never commit a keystore or a password. Signing comes only from secrets.
- Report branch/commit, CI status, release tag and tablet test status separately. Resolve a release tag to its commit before saying an APK contains a fix. PR #51 merged as `763012d`; `v1.0.112` points to that merge.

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
| `data/Extras.kt` | `ExtraPrefs`: music, Immich, appearance, text sizes, card order and home grid |
| `data/HomeLayout.kt` | Grid model: `HomeTile`, push-down placement, tidy, presets, Classic conversion and saved layout decoding |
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
| `ui/Dashboard.kt`, `ui/Panels.kt` | Main screen, Classic clock, camera overlay and dashboard cards |
| `ui/HomeGrid.kt`, `ui/WidgetHostManager.kt` | Grid editing, tile identity and Android widget hosting |
| `ui/GridClockContent.kt`, `ui/ClockTile.kt`, `ui/BigClockTile.kt` | Shared clock content and wide/tall Grid renderers |
| `ui/Theme.kt`, `ui/TextSizing.kt`, `ui/AppRoot.kt` | Material colors, scoped typography, root navigation and PIN dialog |
| `ui/ZmanimViews.kt` | Zmanim chips and settings |
| `ui/Details.kt`, `ui/EventDetail.kt` | Full forecast, full calendar and event details |
| `ui/SettingsScreen.kt`, `ui/SettingsComponents.kt`, `ui/CardOrder.kt` | Settings, reusable controls, Screen layout and Classic card order |
| `ui/EventEditor.kt`, `ui/InviteScan.kt` | Event editor (review before save), scanner UI |
| `info/ImmichMemories.kt`, `ui/ImmichViews.kt` | Immich memories card, viewer and Photos settings; encrypted key |
| `ui/MusicBrowser.kt`, `music/MusicCache.kt` | Folder navigation and on-device network music cache |
| `util/` | `EventLog` (Diagnostics), `NetUtil`, `NetworkMonitor`, `NetBudget`, `SunCalc` |

## UI audit: what changed and why

- **Grid persistence:** `HomeLayout` uses the same bounds when editing and decoding. The expanded row limit preserves layouts that older code pushed past its old bound. Reject a move as a unit if it would push a neighbor out of bounds; repair old collisions where room permits without shifting valid saved layouts. `HomeLayoutTest` covers round trips, migration, collisions, the last legal row and presets.
- **Grid versus Classic controls:** Hide Classic-only placement and height controls when they cannot affect Grid. Keep the saved Classic preferences, and don't hide Zmanim field destinations: choosing what appears in the clock is not the same as placing a card. Saving an Immich connection should not silently change tile placement.
- **Shared clock content:** Keep time/date formatting, Hebrew rollover, event labels, Zmanim visibility and the Fact/Vort action shared where applicable so the layouts don't drift. Keep the selected Fact/Vort date stable while its dialog is open. The camera overlay deliberately omits seconds and does not gain extra lines just because a size setting exists.
- **Typography:** `ExtraPrefs.textSizes` stores non-default overrides. `DeckTextSize` starts from the device density for independent screens; built-in tile and clock-line overrides layer on the dashboard where applicable. Keep `clock:*` keys stable and reset them separately from `tile:*`. The Classic clock and both Grid shapes use the same line settings; the overlay uses the subset it renders. Tall Grid clock details can wrap and scroll so larger text doesn't hide the lower lines. `ClockTextPrefsTest` checks persistence and defaults, not visual fit.
- **Theme and navigation:** Use paired Material container and foreground colors for text and controls, including inherited root colors. Keep deliberate dark scrims on top of video and photos. The music browser's icons and selected breadcrumb are presentation changes only; stored paths and playback stay unchanged. The PIN keypad keeps its existing lockout behavior while using a scrollable, theme-aware layout.
- **Forecast and calendar:** Reuse the drawn weather glyphs and contrast-aware surfaces; keep forecast data and rain-display policy separate from the artwork. Clamp daily range-bar lengths without constructing an invalid float range near the upper bound. Use labeled month navigation and a stacked day schedule at narrow widths. Decide whether to suppress duplicate Hebrew date/parsha content from the active layout, not a stale Classic placement preference.
- **Dialogs and Photos:** Use separate reading sizes for event details, event editing, Photos, forecast, calendar, Fact and Vort. Wrap controls and stack the invitation preview above the editor at narrow widths so the form stays usable. Match native date/time pickers to the app theme. Keep photo viewing, event review-before-save and deletion confirmation intact.
- **Widget hosting:** Send the measured content area in dp, not grid cells or the legacy height setting. Debounce layout changes, cancel pending callbacks on detach and invalidate the last size on reattach. This ensures CamDeck republishes options; it does not guarantee Google or Samsung provider reflow.

## Conventions

- Keep settings in their owning model: `AppSettings` via `Prefs.update`, and newer UI preferences in `Extras` via `ExtraPrefs.update`. Give new values defaults and preserve JSON compatibility; use `Prefs.migrate` for renamed values where applicable.
- Secrets (API keys, tokens) are never exported, backed up or logged.
- Hebrew text: use `bidiStyle()` or the shared `Bidi` helpers for mixed-direction strings.
- Zmanim keys are the same for every source (`alos`, `shma`, `shkiah`, `candles`, `shabbosEnds`, …). Only the first zman still ahead today is highlighted, plus "Shabbos/Yom Tov ends" while Shabbos/Yom Tov is in progress.
- The camera video has network priority. Background requests call `NetBudget.awaitQuiet()` first; large transfers read in `NetBudget.CHUNK` pieces through `NetBudget.bulk` (or `NetBudget.playback` for music being played). Never add a full-speed bulk download.
- Main-thread cost: the display runs for days, so redraw only as often as content changes. Clocks without seconds and relative-time labels tick once a minute. No routine storage writes on the main thread. There is one shared libVLC engine (`VlcEngine`); never create a `LibVLC` per camera.
- Settings (`camdeck`), cached data (`camdeck_cache`) and the music queue (`camdeck_music`) are separate preference files, because Android rewrites a whole file on every change. Use `Prefs.putCache` for downloaded data, never the settings document.
- Downloads go through a mutex; failures keep the last good data on screen and say it's stale.
- Calendar copies are never duplicated or silently re-created; a missing copy is reported instead. Before inserting a copy, `EventStore.mirror` re-links an identical existing one; tablet events matching a CamDeck event's title and start are hidden from CamDeck's views even when the saved copy ID is missing.
- Pop-ups use `ReturnWhenIdle` so the camera is not left covered. Home screen edit mode saves and leaves on inactivity.
- A new built-in card needs a key, title, icon and sizes in `HomeLayout`, and a branch in `TileContent` (`ui/HomeGrid.kt`). If it loads data in `Dashboard`, also load it when its key is in `gridKeys`. Widget keys are `w<widgetId>`.
- Preserve the tile tree across edit mode (`key(tile.key)`, always-present scroll container) to avoid restarting camera players. Verify playback on the actual device rather than inferring continuity from Compose structure.
- User-facing text is plain English, short, and says where to find things ("Settings → Zmanim").

## Still to verify

The broader Light-mode and typography review is not closed. Follow the [Samsung tablet acceptance checklist](docs/tablet-ui-acceptance.md) for widget resize/reboot, camera continuity, clipping at maximum text size, clock rollover, and forecast, calendar, invitation and Photos interactions in both themes and orientations. A passing APK build does not close these checks.
