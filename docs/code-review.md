# Code review, Dec 13

The owner asked for a review of the whole app for bugs and stability. This page says what was actually read and what was not, so the next review can pick up where this one stopped. It is a reading review: nothing here was run on a tablet, and the compiler and unit tests (CI) are the only machine checks. There have been six passes (after #204, after #208, after #210, after #211, after #212 and after #213).

The owner said on Dec 13 that for now the lights are still run from the Tapo / Kasa app (its shortcut and its own settings), not from CamDeck's lighting rules. So the fourth, fifth and sixth passes left the lighting code alone and went to what is in daily use.

## First pass (#205)

### Read in full

- **Always-on core:** `CamDeckApp`, `MainActivity`, `kiosk/` (`CrashGuard`, `Watchdog`, `Receivers`, `KeepAliveService`), `player/CameraSession`, `util/` (`NetBudget`, `EventLog`, `NetworkMonitor`).
- **Data:** `data/Models` (all of `AppSettings` and its JSON), `data/AutoBackup`, `data/Secrets`. (`Prefs`, `AiKeys` and `KeyVault*` were listed here too, but the notes of that pass don't show that they were opened; the third pass read them.)
- **Network and updates:** `update/UpdateManager`, `music/NetShares`, `music/SmbDataSource` (see the correction in the second pass).
- **Shabbos and dates:** `lights/LightPlanner` (Yom Tov days, candle lighting, the write lock, the update freeze), `info/InviteDates` (Hebrew date parsing, civil conversion, time parsing, sunset).
- **CD ripper:** `rip/RipRunner` (on hold, read for safety only).
- **Everything written that day (#193 to #204)**, re-read for logic and failure handling.

### Not read in the first pass

The music player and library (`music/MusicPlayer`, `ui/Music*`, Zemer), weather and zmanim (`info/WeatherRepository`, `info/DailyZmanim`), the invitation scanner and OCR (`info/InviteScanner`, `InviteOcr`), the calendar and events (`info/CalendarRepository`, `EventStore`), `info/TorahBits`, the lighting sync (`lights/LightSync`, `RuleSync`, `LegacyKasa`, `LegacyPlan`, `TpLinkClient`; reviewed in earlier sessions, #160 to #165), the CD ripper's drive code (`rip/ScsiDrive`, `CdRipper`, `Flac`), `player/VlcStreamPlayer` and `ExoStreamPlayer`, `motion/MotionAnalyzer` and `MotionEngine` beyond the re-read above, and the Compose screens (`ui/`, about 60 files).

### Found and fixed

1. **A held camera password outlived its camera.** Since #197 a key that can't be unlocked is kept and written back. For a camera that was then deleted (or replaced by a restored backup) the locked text stayed held forever, so Settings kept saying "N saved key(s) couldn't be unlocked" for a key that no longer exists, until *Forget them* was pressed. `SecretFields.sealSettings` now drops held camera passwords whose camera is not in the document (`pruneHeld`).
2. **Backup restore read the whole file before checking its size.** `AutoBackup.restore` read the file into memory and then refused one over 10 MB. It now reads in pieces and refuses as soon as the file grows past the limit (`readBackup`).

### Checked and fine (no change)

- Crash loop protection, the relaunch alarm and the Doze handling; the watchdog's rules against reopening over the display's own pop-ups; the keep-alive tick.
- `CameraSession`: reconnect back-off, the port probe, stall and lag handling, the hardware-to-software fallback, stale player callbacks (`awaitingPlayer`), and that stop, start and release leave nothing running.
- `EventLog`: the lock order, the crash path, the size limit. `NetBudget` token bucket arithmetic. `NetworkMonitor`'s handling of a late "lost" event.
- `UpdateManager`: version checks both ways, the redirect without the token, the cut-off download check, abandoned install sessions.
- `LightPlanner`: Yom Tov days in and out of Israel, which night lighting is by sunset and which by tzeis, the write lock, and the update freeze from Thursday noon.
- `InviteDates`: prefix handling for Hebrew days and months, the year with a leading ה, the leap-year Adar rule, 30-day months that don't exist, and 12 am / 12 pm.

## Second pass (after #208)

The owner asked for everything added that day to be looked over again for bugs and for improvements.

### What was checked, and how

- **Rewrites from memory.** Three pull requests re-sent whole files that had been written in earlier sessions: #203 (`ImmichMemories.kt`), #206 (the motion files and `MotionAnalyzerTest`) and #207 (`ProtectSettings.kt`). The risk is silently dropping something that was there. The pull requests' own diffs were read: #206's changes to `MotionAnalyzer` (+85 −12), `MotionEngine` (+60 −8), `MotionStrip` (+33 −5), `MotionConfig` (+12), `MotionSettings` (+41) and `MotionAnalyzerTest` (+103 −1) are exactly the intended additions; #207's change to `ProtectSettings.kt` is **3 added lines and nothing removed**, so the file re-sent from memory matched the original. #203's totals (548 added, 68 removed over 12 files) fit its stated changes. This is evidence from the diffs, not a line-by-line comparison of `ImmichMemories.kt`.
- **The photo folder reader against the music share code.** The first pass recorded `NetShares.kt` and `SmbDataSource.kt` as read in full, and #204 said they had been checked; those reads had come back as truncated previews, so that was not established. This pass read `SmbDataSource.kt` in full and the `NetShare.cleanPath` line: the address is `smb://<share id>/<path>` with the path as URL segments joined by backslashes, `openRemote` returns the open file and its size and retries once on a stale connection, `isFileProblem` is what the folder walk uses, and the file read call (`read(buffer, fileOffset, bufferOffset, length)`) is used in the same argument order; `cleanPath` turns `/` into `\` and trims the ends, which is what the reader passes to `list` and builds addresses from. All match. **The rest of `NetShares.kt` has still not been read in full.**
- **Everything else written that day** was re-read from the code as written (UniFi pictures, saved detections, one picture per visit, movement detection and what moved, the photo sources, the week fallback, picture labels, the key locking), looking for failure paths and for work done more often than needed.

### Found and fixed

1. **An ignored movement started the quiet time** (`MotionEngine`). With *Ignore movement that is only plants, shadows or objects* on, a shadow that was dropped still set the quiet time (20 s by default), so a person arriving in the next 20 seconds was missed. An ignored movement now doesn't start it; the next one may be looked at about 3 seconds later. The "movement ignored" log line is written for the first one and then every 25th, so a swaying branch can't fill the log.
2. **"Person" for a dog** (`DetectionKinds`). A body-part word such as *Leg* or *Hand* counted as a person word with the same weight as *Face*, so a dog labeled "Dog, Leg" came out as Person. Body-part and clothing words are now *weak*: they count only when no animal word is present. Strong words (Person, Face, Smile …) still win over an animal.
3. **Night pictures could be dropped** (`DetectionKinds`). A picture whose only labels were *Darkness*, *Night*, *Black*, *Monochrome* … was classed "only plants, shadows or objects", so the third switch would have ignored an infrared picture of a person. Labels that say nothing about what is there now count as "nothing recognised", and the detection is kept.
4. **Held camera passwords could all be dropped by mistake** (`SecretFields.sealSettings`). The pruning added in #205 treated a document with no `cameras` list as having no cameras. It now prunes only when the list is present. (The real settings document always has it, so this is a guard, not something that was happening.)
5. **The zone editor didn't update by itself and explained the wait badly** (`MotionSettings`, `MotionEngine`). It now looks for the picture every 3 seconds until there is one, says why it is waiting and shows the detector's status line. The picture is also written to a temporary file and renamed, so the editor never reads half of it. (#210 then added *Get a picture now*, because Settings replaces the home screen, so no camera plays while Settings is open and the detector has nothing to give.)
6. **The only saved share wasn't chosen for you** (`PhotoSourceSettings`). With exactly one network share saved and none chosen, that one is now chosen. If the chosen share is deleted later, Settings says so.
7. **Docs showed `\u2192` instead of an arrow** in `docs/photo-sources.md` and `docs/pins.md` (a doubled escape in earlier pushes). Fixed.

### Looked at and left alone

- `DetectionStore` with one picture per visit: a visit whose latest detection has no picture yet is represented by the earlier ready one until the latest arrives, then the next save replaces it. Nothing is lost.
- `DetectionLabeler`: closing the model while a timed-out look is still finishing is harmless; the lock is always released.
- `PhotoFiles.makeCopies`: if a decode fails halfway, the half-made bitmap is left for the garbage collector instead of recycled; it is small and rare.
- Mirrored EXIF orientations (rare) are not turned; the picture shows as stored.

## Third pass (after #210)

The owner asked to continue the full review. This pass went to the code that does things on a schedule or with secrets, because that is where a mistake costs the most.

### Read in full this pass

`data/Prefs`, `data/AiKeys`, `data/KeyVault` (so the key-locking code from #196 and #197 has now been read as it is in `main`, not just as written), `info/DailyZmanim`, `lights/RuleSync`, `lights/LegacyKasa`, `lights/LegacyTools`, `docs/lights.md`; and, from the search results, the signatures `LightPlanner(lat, lon, candleMinutes)`, `LightPlanner.locked(LocalDateTime)`, `LightSync.planner()`, `LightSync.setPower`, `RuleEvent(at, deviceId, on, brightness, ruleId)` and the callers of `LegacyTools.setPower` / `clearDevice` / `forget`.

### Found and fixed

1. **Brightness presets wrote to the switches during Shabbos / Yom Tov** (`RuleSync`). The README, AGENTS.md and the planner say CamDeck writes nothing to the switches from an hour before candle lighting until Shabbos ends. The presets did: one is made a minute after every OFF, so a rule such as "off 2 hours after shkiah" put a write inside the window, and the retries while a light was on kept going. A preset is now planned only outside the window (`RuleSync.outsideLock`), and every attempt, retry included, checks the window again right before it writes (it logs "brightness not set … because Shabbos / Yom Tov has started"). The cost: an ON inside the window comes up at the level last set before it. One comment on `ensurePresets` described the old behaviour as deliberate ("the brightness changes still need to run"); it is rewritten. This is a policy choice, made in favour of the documented rule; if the owner wants presets to keep running during Shabbos, it is one condition to remove. Tests: `RuleSyncPresetLockTest`.
2. **The Test dialog's On, Off and Remove buttons ignored the lock** (`LegacyTools`). A press on Friday afternoon wrote to the switch or switched the light. `setPower`, `clearDevice` and `forget` now refuse inside the window with a plain sentence (`LegacyTools.lockRefusal`; the refusal is the exception's message, which the screen already shows). `forget` checks before it takes the switch off the list, so a refused press never leaves a switch off the list with its rules still on it. `check` and `dump` only read and stay allowed. Tests: `LegacyToolsLockTest`.
3. **A key restore could report more keys than it kept** (`KeyVault`). The backup AI list holds at most `AiKeys.MAX` (6) keys and `AiKeys.update` drops the rest, but the restore counted everything in the file and released the held copies of keys that were then dropped. It now works out which incoming keys fit first and counts and releases only those.

### Checked and fine (no change)

- `Prefs`: the old cache entries move only after their copies are committed; an unreadable settings document is kept as `settings_corrupt`, never overwritten, and pauses automatic backups; the settings file is only rewritten when something changed.
- `AiKeys`: a locked key that can't be opened is held as a whole entry and written back with the others; rest periods and the scan limits (reserved before sending, refunded when no service answered).
- `DailyZmanim`: one mutex for every download; cancellation is not logged as a source failure; a location or source change empties the preload; the cache keeps yesterday through a month ahead.
- `LegacyKasa`: a change whose answer is lost is reported as ambiguous and read back, never repeated; frame length is capped; the preset-while-off check turns the light back off if a firmware turns it on.
- `RuleSync`: only network failures start a search for a moved switch; before every write the switch must still be on the list; a sync and "Remove CamDeck's rules" take turns.

### Not fixed, and why

- **The older Kasa-account path.** `LightSync.setPower` (used by `ui/ShabbosLightingScreen.kt`, only with rules mode off) has no lock check on its Test buttons. `LightSync.kt` (about 44 KB) was not read in this pass, so it was left alone rather than edited blind. The owner is still using the Tapo / Kasa app for the lights, so this has no effect for now.
- **`DailyZmanim` state writes.** `_state.value = _state.value.copy(...)` is a read-then-write; a download for another day finishing at the same moment as a refresh could in theory undo the other's change. The downloads take turns (mutex) but the state updates after them don't. It is rare, self-correcting at the next refresh, and fixing it means re-sending a 22 KB file full of Hebrew text.
- **Mirrored EXIF orientations**, and the other items under "Looked at and left alone" above.

## Fourth pass (after #211)

The owner said to carry on, "whatever you think is better", and that the lights are still run from the Tapo / Kasa app for now. This pass read the things that are in daily use.

### Read in full

`info/WeatherRepository`, `music/ShabbosGuard` (the lock that stops music, and that the Shabbos home layout uses), `zemer/ZemerRemote`, `music/MusicPlayer`, `info/EventStore`. The places that ask the lock (`ShabbosGuard.blockedNow`: `MusicPlayer`, `ZemerRemote`, `ZemerBrowse`, `AutoBackup`) were found by code search.

### Found and fixed (all in `EventStore`, the code that writes into the tablet's calendar)

1. **It could delete real events in a calendar the owner chose** (`EventStore.mirror`). After linking a CamDeck event to a calendar entry it removes "extra identical copies" (same title, same start, same place and notes), meant for duplicates older versions made in CamDeck's own calendar. With a calendar chosen in Settings (Google, Samsung …) the same rule would delete a second event that looks identical but is a real one: two children's appointments with the same title and time, for example. It now only deletes in the local calendar CamDeck made itself (`ownsCalendar`: account "CamDeck", type local); any doubt (a failed query) counts as not owned. In a calendar it doesn't own it still links to an identical event that is already there, but leaves any others alone and says so once in Diagnostics.
2. **An event starting late in the evening counted as over at once** (`EventStore.isOver`, now `EventTiming`). With no end time, an event lasts one hour; one hour after 11:30 PM wraps to 12:30 AM, which is before the start, so the clock reminders treated it as over the moment it began (and the same for any start from 11:00 PM). An end that isn't after the start now counts as one hour like the calendar copy does, and one that would pass midnight lasts to the end of the day. The rule is a small pure object (`EventTiming`) with tests (`EventTimingTest`).
3. **A removed calendar copy filled the log** (`EventStore.mirror`, `syncAll`). A copy removed in the calendar app is deliberately never recreated, so the sync stays "incomplete" and is tried again every 15 minutes, each time writing two log lines (about 190 a day), which pushes everything useful out of Diagnostics. Each is now written once (per event, and once a day). The behaviour itself is unchanged.

### Checked and fine (no change)

- `ShabbosGuard`: the cache is keyed on the date, the location, the candle-lighting minutes, both margins and the identity of the Hebcal data, and is replaced as a whole; "last Friday" is right on every day of the week; a failed full calculation falls back to this week's and next week's Shabbos from sunset, then to Friday noon to Saturday 11:59 PM; an unreadable setting counts as locked. Yom Tov without internet is not known (as documented).
- `MusicPlayer`: every control refuses during the lock, including the Bluetooth speaker and headphone buttons (a guarded media session), and a second check runs the moment playback starts (audio focus coming back); an active player is stopped (not just paused) within half a second; the queue and the position survive; a file that can't be played is skipped up to 5 in a row and never while locked; the resume files are written on a background thread, the queue only when it changes; the watcher loop slows to every 5 seconds when nothing plays.
- `ZemerRemote`: the lock is checked on every control and every 5 seconds and also stops what was started inside the Zemer app; the PIN gate, the skip limit (25), the chain's hop limit, the trim of the queue to the picked album, and the probing that reads album names without ever making a sound; everything runs on the main thread as Media3 needs, with the player callback and the 5-second check wrapped; the poll can't run twice.
- `WeatherRepository`: a cancelled refresh isn't treated as a failure; a failing source falls back to Open-Meteo and says so; the saved copy works for every source and a failed save doesn't throw the forecast away; rain icons need a real chance and amount; day or night is judged by the calculated sun.

### Not fixed, and why

- **`ZemerRemote`: the "Moving on to the next album" notice is lost.** When the rest of an album can't play and Play all moves on, `enforce` sets that notice and `play()` (called by `advanceChain`) then clears every notice, so it never shows. Cosmetic. Fixing it means re-sending the 40 KB file, which is more risk than the notice is worth.
- **`WeatherRepository`: a day whose temperature is missing from Open-Meteo's answer would show "NaN".** `optDouble` gives NaN for a null. Rare; it would need a 32 KB re-send.
- **`EventStore.delete` leaves the calendar copy when calendar sync is off.** The event is removed from CamDeck but its copy stays in the calendar (and isn't found again later). It looks deliberate (nothing is written to the calendar while sync is off), so it was left.
- **A calendar copy that was removed can never be recreated.** Once an event's link points at a missing copy, even editing the event can't make a new one, and there is no "unlink" in the code that was read. That is the stated design ("never silently recreate"), but it means an event whose copy was lost for another reason (a calendar account reset) stays unsynced for good. Worth a decision from the owner: an "unlink and copy again" button.
- `harvest()` in `ZemerRemote` reads up to 800 queue items on every queue or metadata change on the main thread; fine for normal albums, not measured on a big queue.

## Fifth pass (after #212)

The owner said to continue. Two small files in daily use were read; one of them had two real problems.

### Read in full

`zemer/ZemerRules` (who may play what, the PIN hash, the wrong-PIN lockout) and `info/CalendarRepository` (what the calendar card and the month view read from the tablet's calendars).

### Found and fixed (`CalendarRepository`, now with the pure `CalendarRules`)

1. **Yesterday's all-day events showed in the upcoming list until about 7 AM** (`refresh`). The list asks the calendar for everything from 12 hours back, so a timed event that began earlier and is still going is found. A timed event is then dropped once its end has passed, but an all-day event was kept whenever it was all-day, with no check that its day had passed. Android stores an all-day event as midnight to midnight in UTC, which in New York is the evening before, so yesterday's all-day event (a birthday, a holiday) was still inside the look-back until about 7 AM local time (8 AM in summer) and stayed on the card. `CalendarRules.stillUpcoming` keeps an all-day event until its last day has passed. This was found by reading the code and working it through; it has not been seen on the tablet.
2. **Month-grid dots covered only the first day of a multi-day event** (`eventDays`). It marked the day the event began and nothing else, so a three-day trip had one dot while the month list (`monthEvents`) listed it on all three days, and an event that began before the month, such as a long holiday, had no dot in the month at all. It now marks every day of the month the event covers (`CalendarRules.daysIn`), reading all-day events in UTC and others in the tablet's zone, with an event's end excluded (one that ends at midnight doesn't mark the next day). Tests: `CalendarRulesTest` (including yesterday's all-day event, an event across the turn of the year, a Jan 1 event in a December query, an event that began months earlier, and a damaged event whose end is before its start).

### Checked and fine (no change)

- `ZemerRules`: an empty artist never plays on the strength of the approved list; a credit with several artists needs every one approved (or the whole credit to be an approved name); names are compared without direction marks and extra spaces; `mayPlay` is true when the guard is off, the PIN is in, the PIN holder started it, or the artist is approved. The PIN is only kept as a salted PBKDF2 hash, compared in constant time; the lockout steps match the docs (30, 60, 120, 240, then 300 s, counted per five wrong tries, and not counted while locked).
- `CalendarRepository`: one refresh at a time (a slower, older one can't overwrite a newer list); a failed query is logged and leaves what was read; a tablet copy of a CamDeck event is hidden by its saved id and by title and start (by design); the month list reads all-day events in UTC and walks only the month's own days.

### Left alone

- `monthEvents` can add an event that begins the day after the month under that next day's date (the query window is a day wider on each side). It is harmless for the month list. It was left unchanged so the list's behaviour stays exactly as it was.
- `ZemerRules.credits` splits on ", ", so an artist whose own name contains a comma and a space counts as two artists. It only makes the rule stricter (both parts must be approved), never looser.
- The PBKDF2 hash uses 20,000 rounds, lower than today's advice for passwords, but the PIN is 4 to 8 digits, so its small number of possibilities dominates, and the keypad lockout is the real protection. The hash is only in the app's private storage.

## Sixth pass (after #213)

The owner said to continue. Four more files in daily use were read in full. **No code change was needed in any of them**, so this pass changes only this page.

### Read in full

`info/InviteScanner` (the photo-to-event scanner), `info/TorahBits` (the Fact, Vort and Kids buttons), `zemer/ZemerLibrary` (the approved artists' songs and how they are filed) and `ui/Dashboard` (the home screen: camera tiles, status overlays and the background refresh loops).

### Checked and fine (no change)

- `InviteScanner`: the scan is taken from the daily / monthly limit before anything is sent and given back when no service answered (also when the scan is cancelled or the photo can't be read); a very large photo that runs the tablet out of memory becomes a plain message instead of closing the app; every key in use is scrubbed from every log line and error; a busy or failing service is skipped at once when backups remain, and only the last one is retried; the Hebrew date is converted on the tablet (the model only copies text), including the evening rule, a date that doesn't exist in that year, a printed weekday that disagrees with the date, an unprinted year (recomputed locally, never the model's), and a card whose Hebrew and civil dates disagree (the civil one is used and the review list says so); times with no AM/PM are flagged, a start before 7 AM is flagged, an end that is missing gets a default length by event type, and an event that would end after midnight is cut to 11:59 PM; nothing is saved until the user presses Save.
- `TorahBits`: the daily limit is taken before the request and refunded on any failure including a cancelled one, so two quick taps can't both get through; the count and the saved answers are kept per day (fact by Hebrew date, vort by week, kids by day); an empty or unreadable answer is refunded and says so; recent titles are sent so the same fact isn't repeated; every provider is tried in order and a busy one is skipped at once when backups remain. The kids' prompt keeps its content rules.
- `ZemerLibrary`: the list is changed by atomic updates on the newest list from every job (the sync, filing of learned albums, un-approving), saves are one at a time and write the newest list, a saved list is filtered by the approved list when loaded, switching Zemer back on shows the saved copy, an artist un-approved loses its songs at once on screen and on disk, and a sync that fails for part of Zemer keeps the last songs for those parts. Probing and album searches are capped per sync and per container (6 probes, 4 album searches, each container at most every 12 hours and each album search every 3 days).
- `Dashboard`: each refresh loop (weather every 20 minutes, calendar every 5, zmanim checked every minute and downloaded every 6 hours or on a new day, Hebcal every 3 hours, update check every 6 hours or hourly while an update waits for Shabbos to end) runs its step inside `guarded`, so one failure is logged and retried and never ends the loop; each waits for the cameras to settle first (`NetBudget.awaitQuiet`); coming back from Settings or a network blip doesn't re-download fresh data; a new player is made after the app has been in the background (the old surface is dead); the LIVE dot blinks once a second only while live, and the frozen frame's pulse is read only while drawing.

### Small things noticed and left alone

None is worth re-sending a large file for.

- `InviteScanner.resolve`: the review line "It ends after midnight" is also shown when the printed end time is exactly the start time. The event is still saved correctly (end set to 11:59 PM); only the sentence is slightly wrong.
- `InviteScanner.prepareImage`: if the second, smaller copy can't be made after the stored copy was written, the stored copy stays as an orphan until `cleanupOrphans` removes it (it removes any invitation photo no event uses that is older than an hour). The same cleanup would also remove the photo of an unsaved draft that has been open for more than an hour if another scan starts.
- `TorahBits.vortKey` files a vort under the Friday on or before the date, while the vort is written for the coming Shabbos. On a Friday (the normal case) these agree. On another weekday in vort test mode the vort is saved under the previous Friday and is replaced on the next one. Harmless.
- `Dashboard`: the Hebcal loader tries to download even when the tablet is offline, writing one failure line every 3 hours (and after each network change). Harmless.

### Still not read

The rest of the Compose screens (about 55 files; the largest are `Panels` 51 KB, `SettingsScreen` 50 KB, `LightRulesScreen` 43 KB, `MusicViews` 39 KB, `InviteScan` 37 KB, `MusicLibrary` 37 KB, `ShabbosLightingScreen` 36 KB, `Details` 35 KB, `HomeGrid` 33 KB, `ZmanimViews` 32 KB, `ZemerBrowse` 29 KB; `ImmichViews` was rewritten on Dec 13 and re-read then), the OCR reader (`info/InviteOcr`), `zemer/ZemerAlbums`, `ZemerPlan`, `ZemerPrefs`, `music/MusicCache`, `NetTags`, `BluetoothAudio`, `lights/LightSync`, `LegacyPlan`, `SmartRules`, `TpLinkClient`, `KeyVaultCrypto`, the CD ripper's drive code, the video player wrappers, `motion/FrameGrabber`, and the rest of `NetShares.kt`. Nothing here was run on a tablet or against a console, a share, a switch or an Immich server.
