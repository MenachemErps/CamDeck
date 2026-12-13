# Code review, Dec 13

The owner asked for a review of the whole app for bugs and stability. This page says what was actually read and what was not, so the next review can pick up where this one stopped. It is a reading review: nothing here was run on a tablet, and the compiler and unit tests (CI) are the only machine checks. There have been two passes (after #204, and after #208).

## First pass (#205)

### Read in full

- **Always-on core:** `CamDeckApp`, `MainActivity`, `kiosk/` (`CrashGuard`, `Watchdog`, `Receivers`, `KeepAliveService`), `player/CameraSession`, `util/` (`NetBudget`, `EventLog`, `NetworkMonitor`).
- **Data:** `data/Models` (all of `AppSettings` and its JSON), `data/AutoBackup`, `data/Secrets` (and, from the same day, `Prefs`, `AiKeys`, `KeyVault*`).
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
5. **The zone editor didn't update by itself and explained the wait badly** (`MotionSettings`, `MotionEngine`). *Add a zone* and *Add a line* stay greyed out until the detector has saved a picture, which it does at its first successful check, but the editor only looked once when opened, said "leave it a minute", and showed nothing when the detector wasn't running. It now looks for the picture every 3 seconds until there is one, says why it is waiting and shows the detector's status line. The picture is also written to a temporary file and renamed, so the editor never reads half of it.
6. **The only saved share wasn't chosen for you** (`PhotoSourceSettings`). With exactly one network share saved and none chosen, nothing happened until one was picked. That one is now chosen. If the chosen share is deleted later, Settings says so.
7. **Docs showed `\u2192` instead of an arrow** in `docs/photo-sources.md` and `docs/pins.md` (a doubled escape in earlier pushes). Fixed. Code comments in a few Kotlin files have the same literal text; they are comments only, so they were left. `docs/pins.md` now also says the PINs are typed twice.

### Looked at and left alone

- `DetectionStore` with one picture per visit: a visit whose latest detection has no picture yet is represented by the earlier ready one until the latest arrives, then the next save replaces it. Nothing is lost.
- `DetectionLabeler`: closing the model while a timed-out look is still finishing is harmless; the lock is always released.
- `PhotoFiles.makeCopies`: if a decode fails halfway, the half-made bitmap is left for the garbage collector instead of recycled; it is small and rare.
- Mirrored EXIF orientations (rare) are not turned; the picture shows as stored.
- README says to "leave the camera on the display for a minute" before drawing zones; the real wait is a few seconds. It is conservative, so it was left.

### Still not read

Everything in the first pass's "not read" list, and the rest of `NetShares.kt`. Nothing here was run on a tablet or against a console, a share or an Immich server.
