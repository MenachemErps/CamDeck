# Code review, Dec 13 (after #204)

The owner asked for a review of the whole app for bugs and stability, then a merge. This page says what was actually read and what was not, so the next review can pick up where this one stopped. It is a reading review: nothing here was run on a tablet, and the compiler and unit tests (CI) are the only machine checks.

## Read in full this time

- **Always-on core:** `CamDeckApp`, `MainActivity`, `kiosk/` (`CrashGuard`, `Watchdog`, `Receivers`, `KeepAliveService`), `player/CameraSession`, `util/` (`NetBudget`, `EventLog`, `NetworkMonitor`).
- **Data:** `data/Models` (all of `AppSettings` and its JSON), `data/AutoBackup`, `data/Secrets` (and, from the same day, `Prefs`, `AiKeys`, `KeyVault*`).
- **Network and updates:** `update/UpdateManager`, `music/NetShares`, `music/SmbDataSource`.
- **Shabbos and dates:** `lights/LightPlanner` (Yom Tov days, candle lighting, the write lock, the update freeze), `info/InviteDates` (Hebrew date parsing, civil conversion, time parsing, sunset).
- **CD ripper:** `rip/RipRunner` (on hold, read for safety only).
- **Everything written today (#193 to #204)**, re-read for logic and failure handling: UniFi pictures and saved detections, movement detection and its picture grab, the small camera, the photo sources and the week fallback, picture labels, the key locking and backup.

## Not read in this pass

The music player and library (`music/MusicPlayer`, `ui/Music*`, Zemer), weather and zmanim (`info/WeatherRepository`, `info/DailyZmanim`), the invitation scanner and OCR (`info/InviteScanner`, `InviteOcr`), the calendar and events (`info/CalendarRepository`, `EventStore`), `info/TorahBits`, the lighting sync (`lights/LightSync`, `RuleSync`, `LegacyKasa`, `LegacyPlan`, `TpLinkClient`; reviewed in earlier sessions, #160 to #165), the CD ripper's drive code (`rip/ScsiDrive`, `CdRipper`, `Flac`), `player/VlcStreamPlayer` and `ExoStreamPlayer`, `motion/MotionAnalyzer` and `MotionEngine` beyond the re-read above, and the Compose screens (`ui/`, about 60 files).

## Found and fixed

1. **A held camera password outlived its camera.** Since #197 a key that can't be unlocked is kept and written back. For a camera that was then deleted (or replaced by a restored backup) the locked text stayed held forever, so Settings kept saying "N saved key(s) couldn't be unlocked" for a key that no longer exists, until *Forget them* was pressed. `SecretFields.sealSettings` now drops held camera passwords whose camera is not in the document (`pruneHeld`). It only touches camera entries, never the settings keys, the backup AI keys or the UniFi key. Tests: `SecretFieldsTest` (a deleted camera's held password is dropped while another camera's is kept; pruning touches only the given kind).
2. **Backup restore read the whole file before checking its size.** `AutoBackup.restore` read the file into memory and then refused one over 10 MB, so a huge file picked by mistake could run the tablet out of memory first. It now reads in pieces and refuses as soon as the file grows past the limit (`readBackup`).

## Checked and fine (no change)

- Crash loop protection, the relaunch alarm and the Doze handling; the watchdog's rules against reopening over the display's own pop-ups; the keep-alive tick (every step guarded).
- `CameraSession`: reconnect back-off, the port probe, stall and lag handling, the hardware-to-software fallback, stale player callbacks (`awaitingPlayer`), and that stop, start and release leave nothing running.
- `EventLog`: the lock order (the file lock is always taken before the list lock, never the other way round), the crash path, the size limit.
- `NetBudget` token bucket arithmetic and the "video struggling" rules; `NetworkMonitor`'s handling of a late "lost" event.
- `UpdateManager`: version checks both ways (tag and the APK's own version code), the redirect without the token, the cut-off download check, abandoned install sessions.
- `LightPlanner`: Yom Tov days in and out of Israel, which night lighting is by sunset and which by tzeis, the write lock from an hour before candle lighting to 20 minutes after tzeis (including Yom Tov into Shabbos), and the update freeze from Thursday noon.
- `InviteDates`: the prefix handling for Hebrew days and months, the year with a leading ה, the leap-year Adar rule, 30-day months that don't exist, and 12 am / 12 pm.
- **The photo folder reader against the real music share code.** In #204 the pull request said the music code had been opened and checked, but that check had come back truncated, so it had not really been seen. This review read `NetShares` and `SmbDataSource` in full: the address format (`smb://<share id>/<path>` with backslash paths), `NetShare.cleanPath`, `NetShares.disk` / `invalidate`, `SmbDataSource.openRemote` / `isFileProblem` and the file read call all match how `PhotoFiles` uses them.

## Notes for whoever reads next

- Held-key paths are `camera:<id>:password`, `ai:<id>` and `protect:apiKey`; a camera's JSON always has its `id` (`CameraConfig.toJson`), so the path is stable when cameras are reordered.
- `RipRunner.drain` picks the first `uploadable` job in a loop; if `RipJob.uploadable` could stay true for a job that `uploadOne` does nothing for, that would spin. `RipJob` was not read, and the ripper is on hold, so this is only a lead.
- `MainActivity.onCreate` starts `RipRunner.resume` on every launch although the ripper is on hold; it only scans a folder and does nothing when empty.
