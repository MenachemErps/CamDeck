# AGENTS.md: notes for contributors and AI assistants

How CamDeck is put together and the conventions that keep it working. User-facing docs are in [README.md](README.md).

## What the app is

Single-activity Android app (Kotlin, Jetpack Compose, Material 3), package `app.camdeck`. Designed for a landscape tablet that is always on, usually set as the Home app or in device-owner kiosk mode. CI runs release JVM tests and builds the APK. It does not run an emulator or verify real tablet behavior.

## Build and release

- `.github/workflows/android.yml` builds pushes to `main`, `material3` and `redesign/**` without `[skip ci]`. It runs `:app:testReleaseUnitTest :app:assembleRelease` before uploading or publishing. With signing secrets configured, `main` publishes `v1.0.N`; other branches and builds without secrets only upload an APK artifact. Other branch names (such as `feature/**` or `docs/**`) do not get a PR build, so for them the merge to `main` is the first build.
- On failure it opens an issue "Build failed: run N" with the failing step and compiler or test errors.
- Commit dependent source and settings changes together. Build on a test branch before merging risky UI changes. Don't change unrelated dependencies to add a test or fix a UI issue.
- Toolchain: JDK 17, Android SDK 36, build-tools 36.0.0, Gradle 8.14.
- Never commit a keystore or a password. Signing comes only from secrets.
- Report branch/commit, CI status, release tag and tablet test status separately. Resolve a release tag to its commit before saying an APK contains a fix. PR #61 merged as `2943177`; `v1.0.141` points to that merge. (Earlier: PR #51 merged as `763012d`, `v1.0.112`.)
- Release numbers are not one per PR: a failed run publishes nothing and the next successful one takes the next number (run 139 failed, so PR #58's changes first shipped in `v1.0.140`). Check the release list, not the run number.
- The PR check is a single job named `apk`. Its result alone doesn't show which unit tests ran; open the run's log before saying a new test passed.

## Web addresses in source files

Some AI upload tools replace web-address host names with a placeholder. This is not hypothetical: it broke the build on Dec 9 when three new drawables went up with their `xmlns` lines scrubbed. To stay safe:

- In Kotlin, build hosts from pieces, e.g. `"https://" + listOf("www", "hebcal", "com").joinToString(".")`. A single constant such as `SCHEME_SEP` is built the same way.
- Avoid literal scheme-plus-host addresses in any file.
- `scripts/restore-urls.py` runs first in the workflow. Its `FIXES` table repairs named files whose placeholders must be restored one by one in order (the manifest, Kotlin endpoints). It also walks every `*.xml` under `app/src/main/res/` and repairs the `android`, `aapt` and `tools` namespace addresses, so a new drawable, layout or values file needs no entry. The script then fails the build if a placeholder remains in any `.xml`, `.kt` or `.kts` file. Only the Android namespace addresses are repaired generically; a res file that must hold any other literal host needs a `FIXES` entry.
- The script's own host names are built from pieces for the same reason. Read a pushed copy of it back from the repository before trusting it.

## Source map (`app/src/main/java/app/camdeck/`)

| Path | Role |
|---|---|
| `CamDeckApp.kt`, `AppState.kt` | Application start, activity and touch state |
| `data/Models.kt` | `AppSettings` (one JSON document: `toJson` / `fromJson`) and enums |
| `data/Prefs.kt` | `Prefs.settings`, `Prefs.update { it.copy(...) }`, migrations; cache in its own file (`getCache`/`putCache`) |
| `data/Extras.kt` | `ExtraPrefs`: music, Immich (including `immichMode`, `immichHebYears`, `immichHebPerYear`), appearance, text sizes, tile colors (`tintColors`, `tintStrength`), card order and home grid |
| `data/HomeLayout.kt` | Grid model: `HomeTile`, push-down placement, tidy, presets, Classic conversion and saved layout decoding |
| `data/AutoBackup.kt` | Backup files in Download/CamDeck, restore, calendar-sync switch |
| `info/DailyZmanim.kt` | Zmanim from Chabad.org / Hebcal with fallback, cache, 8-day preload |
| `info/JewishCalendar.kt` | Hebrew date (`HebrewDate`: parts, `civilDate`, `monthIn`, `label`), Hebcal month data (`HebcalMonth`) |
| `info/WeatherRepository.kt` | Weather from NWS / Google / Open-Meteo |
| `info/CalendarRepository.kt`, `info/EventStore.kt` | Tablet calendars and CamDeck's own events, calendar copies |
| `info/InviteScanner.kt`, `info/InviteDates.kt` | Invitation photo → AI → event fields; Hebrew dates parsed locally; family-name titles (`familiesTitle`, `cleanFamily`) |
| `info/TorahBits.kt` | Fact of the day and Friday vort (AI), daily limits, saved answers |
| `player/` | libVLC (one shared `VlcEngine`) / ExoPlayer wrappers, stall detection, LIVE / NOT LIVE |
| `kiosk/` | Device-owner receivers, keep-alive service, watchdog, `CrashGuard` |
| `update/` | In-app updater from GitHub Releases |
| `ui/Dashboard.kt`, `ui/Panels.kt` | Main screen, Classic clock, camera overlay, weather tile, month calendar tile and the other dashboard cards |
| `ui/HomeGrid.kt`, `ui/WidgetHostManager.kt` | Grid editing, tile identity, the top-right settings gear and Android widget hosting |
| `ui/GridClockContent.kt`, `ui/ClockTile.kt`, `ui/BigClockTile.kt` | Shared clock content and wide/tall Grid renderers; the Fact/Vort buttons |
| `ui/ColorSettings.kt` | `TintSlot` (the colorable parts), `blockColors`, `CalendarTint` and the Settings → Colors screen |
| `ui/InviteIcon.kt` + `res/drawable/ic_*.xml`, `res/values/icon_colors.xml` | `FactIcon`, `VortIcon`, `InviteScanIcon` drawn from the vector drawables |
| `ui/Theme.kt`, `ui/TextSizing.kt`, `ui/AppRoot.kt` | Material colors, type scale, scoped typography, root navigation and PIN dialog |
| `ui/ZmanimViews.kt` | Zmanim chips, the card's grid planner and settings |
| `ui/Details.kt`, `ui/EventDetail.kt` | Full forecast, full calendar and event details |
| `ui/SettingsScreen.kt`, `ui/SettingsComponents.kt`, `ui/CardOrder.kt` | Settings, reusable controls, Screen layout and Classic card order |
| `ui/EventEditor.kt`, `ui/InviteScan.kt` | Event editor (review before save), scanner UI |
| `info/ImmichMemories.kt`, `ui/ImmichViews.kt` | Immich photo list (memories or Hebrew-date mode), overnight preload, viewer and Photos settings; encrypted key |
| `ui/MusicBrowser.kt`, `music/MusicCache.kt` | Folder navigation and on-device network music cache |
| `lights/` | Shabbos lighting (testing phase): legacy port-9999 Kasa client (`LegacyKasa.kt`), Smart-Action-style rules and compiler (`SmartRules.kt`), what each switch should hold (`LegacyPlan.kt`), sync (`LightSync.kt` → `RuleSync.kt`), zmanim and the write lock (`LightPlanner.kt`), storage (`LightStore.kt`). The older Kasa-account path (`TpLinkClient.kt`) stays for rules mode off. See `docs/lights.md` |
| `ui/KasaTile.kt`, `ui/LightRulesScreen.kt` | Lighting tile, rules screen, rule editor, switch Test dialog, 3-week preview |
| `util/` | `EventLog` (Diagnostics), `NetUtil`, `NetworkMonitor`, `NetBudget`, `SunCalc` |

Docs: `docs/photos-by-hebrew-date.md` (how the Hebrew-date search, the preload and the colors work), `docs/lights.md` (the lighting rules and how they reach the switches) and `docs/tablet-ui-acceptance.md` (the on-device checklist).

## UI audit: what changed and why

- **Grid persistence:** `HomeLayout` uses the same bounds when editing and decoding. The expanded row limit preserves layouts that older code pushed past its old bound. Reject a move as a unit if it would push a neighbor out of bounds; repair old collisions where room permits without shifting valid saved layouts. `HomeLayoutTest` covers round trips, migration, collisions, the last legal row and presets.
- **Grid versus Classic controls:** Hide Classic-only placement and height controls when they cannot affect Grid. Keep the saved Classic preferences, and don't hide Zmanim field destinations: choosing what appears in the clock is not the same as placing a card. Saving an Immich connection should not silently change tile placement.
- **Shared clock content:** Keep time/date formatting, Hebrew rollover, event labels, Zmanim visibility and the Fact/Vort action shared where applicable so the layouts don't drift. Keep the selected Fact/Vort date stable while its dialog is open. The camera overlay deliberately omits seconds and does not gain extra lines just because a size setting exists.
- **Typography:** `ExtraPrefs.textSizes` stores non-default overrides. `DeckTextSize` starts from the device density for independent screens; built-in tile and clock-line overrides layer on the dashboard where applicable. Keep `clock:*` keys stable and reset them separately from `tile:*`. The Classic clock and both Grid shapes use the same line settings; the overlay uses the subset it renders. Tall Grid clock details can wrap and scroll so larger text doesn't hide the lower lines. `ClockTextPrefsTest` checks persistence and defaults, not visual fit. `Theme.kt` sets one type scale (system sans-serif, so Hebrew falls back to the tablet's own Hebrew font); a different typeface needs a font file in the app and a change of the family there.
- **Theme and navigation:** Use paired Material container and foreground colors for text and controls, including inherited root colors. Keep deliberate dark scrims on top of video and photos. The music browser's icons and selected breadcrumb are presentation changes only; stored paths and playback stay unchanged. The PIN keypad keeps its existing lockout behavior while using a scrollable, theme-aware layout.
- **No purple:** Wallpaper (dynamic) colors derive the third accent by shifting the hue, which lands on mauve for many wallpapers. `withTealAccent` in `Theme.kt` replaces tertiary and its container with teal for both themes; the built-in dark scheme uses a slate secondary. Don't reintroduce a purple preset in `ColorSettings.kt`.
- **Forecast and calendar:** Reuse the drawn weather glyphs and contrast-aware surfaces; keep forecast data and rain-display policy separate from the artwork. Clamp daily range-bar lengths without constructing an invalid float range near the upper bound. Use labeled month navigation and a stacked day schedule at narrow widths. Decide whether to suppress duplicate Hebrew date/parsha content from the active layout, not a stale Classic placement preference. The calendar dialog keeps the selected day outlined so "today" stays visible against a holiday fill, and a timed event keeps its time in its own slot so a long Hebrew title is cut at its end, not through the time.
- **Dialogs and Photos:** Use separate reading sizes for event details, event editing, Photos, forecast, calendar, Fact and Vort. Wrap controls and stack the invitation preview above the editor at narrow widths so the form stays usable. Match native date/time pickers to the app theme. Keep photo viewing, event review-before-save and deletion confirmation intact.
- **Widget hosting:** Send the measured content area in dp, not grid cells or the legacy height setting. Debounce layout changes, cancel pending callbacks on detach and invalidate the last size on reattach. This ensures CamDeck republishes options; it does not guarantee Google or Samsung provider reflow.

## Dec 9 redesign: what changed and why

- **Measure, don't estimate.** Fixed height thresholds ("show the Daily band above 310 dp") were wrong on the real tablet, so layouts that must not clip now measure their children. `WeatherStack` (`Panels.kt`) measures the header, both Hourly versions and both Daily versions and picks the richest tier that fits whole; `FitChips` drops the least important chips instead of scrolling them; `planGrid` (`ZmanimViews.kt`) tries every column count and text size against the card's real width and height. Prefer this pattern over adding another threshold. The estimates inside `planGrid` (character widths, line heights) are still rough and are the first thing to tune from a tablet screenshot.
- **Weather tile order.** Each band exists in a titled and a compact version, wrapped in its own `Box` so the stack can address them by index; keep that order if you add a band. Hourly has no rain line (that reserved an empty line on every cell and made the band tall on dry days); rain chance lives in the Rain chip and the Daily band. The Sunrise and Sunset chips are shown only for today's date.
- **Zmanim card.** Balanced rows (`balanced`) so a lone chip never sits by itself. Text shrinks to 7 sp, then the countdown line is dropped, and only then does the card scroll. The plan decides whether to scroll; the card must not scroll while everything fits. Colors apply only on the card (`spot == CARD`), never on the clock or camera overlay.
- **Tile colors.** `TintSlot` lists every colorable part, with its group, theme default and backdrop (what the part is drawn over, which decides dark or light text when the fill is see-through). `blockColors(slot)` is the only place that resolves fill and ink. `tintCustom(slot)` is true when a color or a strength below 100% was chosen; code that has its own theme-based look (the calendar tile, the Zmanim chips) only changes when it is true. To make a new part colorable, add a `TintSlot` entry and read `blockColors` where it is drawn; nothing else needs registering. `CalendarTint` re-themes only the calendar tile (not its dialogs) by copying the color scheme, so the weekday band and Shabbos cells follow the tile color. Text inside it must use `MaterialTheme.colorScheme`, not `Palette`, or it will ignore the tint.
- **Fact and Vort buttons.** Material's `IconButton` always reserves a 48 dp touch area, which pushed two stacked buttons far apart and against the date. `TorahActionButton` (`GridClockContent.kt`) is a plain clickable circle of exactly its size. Pair icons are 28 dp, a lone Fact icon 38 dp. The Hebrew block lays out its text by layout (end- or start-aligned column plus a fixed gap) rather than by `textAlign` alone, and sizes itself from its content; it must not use `BoxWithConstraints`, because the row it sits in is sized from its children's minimum heights.
- **Icons.** `InviteIcon.kt` keeps `FactIcon`, `VortIcon` and `InviteScanIcon` as thin `Image(painterResource(...))` wrappers around the vector drawables. Use `Image`, never `Icon`, which would paint the whole picture one flat tint. The gradients need API 24 (minSdk is 26). The Hebrew date drawn inside the calendar icon is a shape, not text, and is too small to read at button size.
- **Settings gear.** In Grid mode `HomeGrid` draws a single `GearButton` in the top-right corner above the tiles (`zIndex(4f)`, 75% opacity) and hides it while editing. The clock tiles no longer draw one; they keep the unused `setupIncomplete` parameter so callers don't change. The Classic layouts still draw theirs. If you change the weather header, keep its top-right free of controls.
- **Photos by Hebrew date.** `HebrewDate.civilDate(year, month, day)` returns the civil date of a Hebrew date in a given year (or null when it does not exist that year); `monthIn` maps Adar I and Adar between leap and plain years. `ImmichMemories.downloadHebrew` asks Immich for one day's window per earlier year (`POST` to the metadata search with only `takenAfter`, `takenBefore`, `withExif`, `order`, `size`), skips years before the oldest picture (checked weekly), sleeps 150 ms between questions, and refreshes once per Hebrew day. The window runs from the previous evening's shkiah or tzeis, or midnight, following `hebChange`. This mode needs `asset.read` on the key and returns a 403 hint if it is missing. The request and response shapes follow Immich's documented search API and were never run against a live server by the author of this change; the first thing to check on a failure is the Diagnostics line "Hebrew date … asked Immich about N days".
- **Overnight preload and cleanup.** `ImmichMemories.refresh` is `refreshList` then `preloadPreviews`. Thumbnails are saved when a list is built. Full-size pictures are downloaded only between `NIGHT_START` (2) and `NIGHT_END` (5) o'clock, or immediately for a forced refresh, once per list (marker `immich_preloaded` keyed on the list's `updatedAt`), one at a time behind `NetBudget.awaitQuiet`, and stop early if the list changes. `prune` deletes everything not in the new list straight away, plus stale `.tmp` files, and keeps the folder under 300 MB. The preload runs from the Photos card's 30-minute loop, so it only runs while that card is on the home screen. Known gap: the list for the next Hebrew date is built when the date changes (at shkiah), so those pictures are fetched on first view, not overnight.
- **Build step names.** `restore-urls.py` is the first step (`urls`); a failure there skips java, sdk, gradle, build, upload and release, which is easy to mistake for a compile error. Read the step outcomes first.

## Dec 10–11: lighting rules, invitation titles, bug review

Work merged to `main` in this stretch, by PR. CI passed on each before merging. **None of it has been run on the tablet or against a real switch.** Release tags for these merges were not resolved; check the release list before saying an APK has a given fix.

- **#149–#155, lighting rewrite (HS220, port 9999).** Rules are wired from the rules screen through `LightSync` into `RuleSync`. Each switch gets the next 7 days as one-time rules plus weekly backup rules (`LegacyPlan.want`), written, read back and re-diffed up to `ROUNDS` times; stale or spent `camdeck:` rules are deleted, other apps' rules are never touched. Brightness is preset while the light is off (`presetPlan`, `litRetryUntil`). The Kasa-account and Tapo setup is kept for rules mode off.
- **#156, legacy flag.** `LightDevice.legacy` (persisted) marks port-9999 switches; rules mode uses only those. Older entries are probed once on port 9999 per sync (`markLegacy`) and marked when they answer, so a Kasa-account / Tapo device never triggers a network scan.
- **#160, #161, sync fixes.** The photographed `schedule.add_rule` error -12 ("rule is conflict": the switch already holds a rule at that weekday/minute) no longer stops the rest of that switch's sync; the refused time is reported (`refusalText`, `ERR_CONFLICT`). Also: removing a switch during a sync (`guard()` checks the list before every write), sync vs "Remove CamDeck's rules" (`exclusive`), brightness retries (`BACKOFF`), the same switch listed twice (`distinctSwitches`, by MAC or IP), the Test dialog, and the reminder to turn off a matching Tapo / Kasa Smart Action.
- **#162, cleanup.** Removed the dead `SmartLightModel.kt` and its test; fixed the `SmartRuleJson.kt` comment; updated `docs/lights.md`; removing every rule now tells the user it also turns off "Keep the switches up to date" instead of doing it silently.
- **#163, near-immediate orders and clock drift.** An order due within `SOON_SEC` (90 s) of a sync is carried out by CamDeck directly (`splitSoon`, `runDirect`) instead of written as a rule, except inside the Shabbos / Yom Tov window. `clockProblem` gives a specific message for a switch clock about an hour off (time zone / daylight saving).
- **#164, invitation titles: both sides' family names only.** The AI prompt now asks for `families` (family name only, groom's side first, no משפחת / Family / titles, never invented). `InviteScanner.familiesTitle` builds `חתונה: כהן - לוי` / `Wedding: Cohen - Levi`; the same name twice shows once; it falls back to the honorees' `last_name`, then to the model's own title. Full names go into the notes. The existing setting `AppSettings.inviteLastFirst` (default true) now means "family names only" (label in `InviteScannerOptions`); the key was kept so saved settings carry over. Its comment in `Models.kt` still describes the old full-name format and should be updated. Tests: `InviteFamiliesTitleTest`.
- **#165, direct-order fixes from reviewing #163.** (1) A sync starting just after a direct order's time cancelled the old job, and the new plan (which starts at "now") no longer listed the order, so it was lost. `carryOver` now keeps due-but-not-done orders (at most `CARRY_MAX_MIN` = 10 minutes late, rule still enabled, switch still listed); `directPending` tracks them under `presetLock`. (2) Retries (up to about 85 s) could run after Shabbos / Yom Tov began; every attempt now checks `planner.locked` and drops the order with a log line. `cancelPresets` clears the pending list. Tests: `RuleSyncCarryOverTest`.
- **Open drafts.** #158 (CameraX 1.7.0) and #159 (libVLC 3.7.8) are test builds kept up to date with `main`; both build. Merge only after camera playback is checked on the tablet.

Known review leads not yet done: the rest of the lighting code beyond `RuleSync`'s direct orders, and invitation date handling (`InviteDates`, the evening rule, year guessing).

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
- Lighting: CamDeck only ever touches switch rules whose name starts with `camdeck:`. Never write to a switch, and never switch a light directly, during `LightPlanner.locked` (from an hour before candle lighting until after Shabbos / Yom Tov); check it again right before each write or attempt, not only when planning. A switch refusal is reported per rule and must not stop that switch's other rules; only a lost connection ends its turn, and only network failures start a search for a moved switch. Lighting logic that can be pure (`RuleCompiler`, `LegacyPlan`, `LegacyRules`, `RuleSync.presetPlan`, `litRetryUntil`, `splitSoon`, `carryOver`, `distinctSwitches`, `macKey`, `clockProblem`) stays pure and unit-tested with a fake `HolyCalendar`.
- Invitation scanner: the AI only copies text; it never converts Hebrew dates or invents a missing field (null instead). Title building and other post-processing live in `InviteScanner` as pure functions with tests.
- User-facing text is plain English, short, and says where to find things ("Settings → Zmanim").
- Don't claim a UI change works because it compiled. Say "built, not seen on the tablet" until it has been.

## Still to verify

The broader Light-mode and typography review is not closed. Follow the [Samsung tablet acceptance checklist](docs/tablet-ui-acceptance.md) for widget resize/reboot, camera continuity, clipping at maximum text size, clock rollover, and forecast, calendar, invitation and Photos interactions in both themes and orientations. A passing APK build does not close these checks.

Specifically not yet seen on a tablet from the Dec 9 work: the spacing and size of the Fact/Vort buttons in the Hebrew block; the new vector icons; the Zmanim grid's text-fit estimates (including six Shabbos times in the small card); the weather tile's tier choice on the real tile height; the gear over the weather tile; the Colors screen and its contrast at low strength, on Light and Dark; the Hebrew-date photo search against a live Immich server; and an actual overnight preload (check Diagnostics for "Preloaded N of N full-size pictures" the next morning). Still open from earlier: the edit pencil overlaps the calendar tile's corner, and the hourly forecast row shows a cut-off item at its right edge.

Lighting (rules mode) has never run against a real switch from the tablet: the HS220 hardware tests in the handoff (internet unplugged, power cut, weekly and sunset rules firing, brightness coming up at the preset level) and one real rule end to end are still open, as is checking the Yom Tov preview in a leap year. From Dec 10–11 also check: a rule set 1–2 minutes ahead is switched by CamDeck directly (lights log: "turned on by CamDeck"); the error -12 case reports the refused time and still writes the switch's other rules; a switch clock an hour off shows the time-zone message.

Invitation titles (#164): scan a real Hebrew wedding invitation and check the title has both families, groom's side first, with the full names in the notes; also a bar mitzvah (one family) and a card where both sides share a name.

Camera library updates #158 and #159 need playback checked on the tablet before they're merged.
