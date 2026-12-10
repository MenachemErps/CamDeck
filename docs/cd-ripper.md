# CD ripper

Rips audio CDs from a USB CD drive straight to the network storage, in the background, with the album name and cover filled in.
It compiles and its unit tests pass (see the pull requests). The first real test on the tablet (2026-12-10) found problems that are now addressed
(see "Found in the first test"); the rest is still unproven with a real disc.

## Where things are
- **Ripping** is a tab of the music player: tap the music tile, then **Rip CDs**. It holds the photo step, the drive, the disc list and the name check.
- **Settings → Rip CDs** (under Media & AI) holds only what it uses: where the ripped music is saved (server, share, folder, a login that is allowed to write,
  with a Test button) and how discs are read (speed, error checking, tray, cover, file size).

## Using it
1. Settings → Rip CDs: enter the server, share, an optional folder, and a login that is allowed to write. Press **Test**: it connects, writes a tiny file and
   removes it, so a read-only login is caught straight away. Then **Save**.
2. Music player → **Rip CDs**. Take a photo of the case (optional; the camera opens on the front camera, with a button to switch), plug in the drive, allow
   access when Android asks, put the disc in, press **Start ripping**.
3. You can close the player. The tablet keeps ripping and saving (a notification shows progress). If the names weren't an exact match, the disc waits
   under **Check the names**; fix anything, press **Save to the network**. Discs that matched exactly save by themselves.

## Found in the first test
- **The case-photo camera opened the back camera.** It now opens the front camera first (switch button as before).
- **The USB permission request could hang.** After allowing the drive, leaving the screen and coming back, the button showed again and pressing it did nothing
  because Android showed no box. The request now gives up after 8 seconds with a message (unplug the drive, plug it in again, press the button again) and
  can be pressed again; a box answered late still takes effect, because the drive list is read every two seconds. CamDeck also declares a USB attach
  filter (`usb_device_filter.xml`: mass storage, SCSI, Bulk-Only), so when the drive is plugged in Android can offer "Always open CamDeck for this USB device"
  and then remembers the permission. **That this removes the loop on your tablet is not verified.** A side effect: Android may offer CamDeck whenever a matching drive is plugged in.
- **Ripping was in Settings.** It is now a tab of the music player; Settings keeps only its settings.

## What happens to a disc
1. **Read.** The drive's table of contents gives the track list and a MusicBrainz disc ID.
2. **Rip.** One track after another to a FLAC file in the tablet's private storage, at background priority so the camera stream isn't disturbed.
   Retries and (optionally) C2 error flags handle scratches; the screen says how many spots could not be read.
3. **Identify** (while ripping): MusicBrainz by disc ID first, an exact match needs no AI and no question. Otherwise the photo goes to the AI key set up in
   Settings → AI & API keys (main key, then backups, the same rest rules as the invitation scanner) to read artist, album, year and any printed track list; then
   MusicBrainz is searched by that name for the real track list. A hit is used only when it scores 60 or more and has exactly as many tracks as the disc.
   The AI cannot fetch pictures, so the front cover always comes from the Cover Art Archive, with your photo as the fallback.
4. **Check** (only if it wasn't an exact match): names, year and every track title can be edited first.
5. **Save.** Each finished track is written to the network as `Artist / Album (Year) / 01 - Title.flac` (plus `cover.jpg`), tagged with title, artist, album,
   year, track and disc numbers and the MusicBrainz IDs, with the cover embedded. A file is written as `name.part`, checked to be exactly the size that was sent and
   only then renamed, so a dropped connection never leaves a half track that looks finished. Writes are paced like the other background transfers.
6. **Clean up.** A temporary track is deleted from the tablet only after the server confirmed it. A failed upload is retried (30 s, 1 min, 2 min, then 5 min);
   after five failures in a row the disc stops with a message and a **Retry saving** button. Discs still on the tablet when CamDeck is closed or the tablet restarts are picked up
   again at the next start. A disc that was only partly ripped when CamDeck stopped cannot be continued; remove it and rip again.

## The separate login
The network music shares in Settings → Music stay read-only: the music player never writes anything. The ripper has its own destination with its own login, locked
with the Android Keystore like the other passwords, never logged, exported or backed up. Give that login write access to one folder only.

## Files (`app/src/main/java/app/camdeck/rip/`)
| File | What it does | Origin |
|---|---|---|
| `ScsiDrive.kt` | Talks to a USB optical drive with SCSI/MMC commands over USB Bulk-Only: table of contents, READ CD, speed, eject | Adapted from the Uyatame CD Ripping Tool (UCRT), GPL-3.0. Burning commands removed, messages in English |
| `CdRipper.kt` | Rip loop with retries, C2 error flags, read offset, cancel | Adapted from UCRT, GPL-3.0 |
| `Flac.kt` | Pure Kotlin FLAC encoder, tags, embedded cover, retag | Adapted from UCRT, GPL-3.0 |
| `DiscId.kt`, `Meta.kt` | MusicBrainz disc ID; album model; file and folder names (Hebrew kept, characters a share refuses removed) | New |
| `MusicBrainz.kt`, `RipHttp.kt` | MusicBrainz and Cover Art Archive lookups: one request a second, a User-Agent, waits for the camera video to settle, https only | New |
| `AiVision.kt`, `PhotoPrep.kt`, `Identify.kt` | Reads the photo with the AI key already set up; turns the photo upright and smaller; decides which source wins | New |
| `RipPrefs.kt`, `RipNas.kt` | The write-enabled destination and options; the SMB writer | New |
| `RipJob.kt`, `RipPlan.kt`, `RipEdit.kt` | The saved state of a disc; where files go, tags, retry timing; what the name editor does | New |
| `RipRunner.kt`, `RipService.kt`, `RipUsb.kt` | The background work, the foreground service and notifications, finding and opening the USB drive | New |
| `ui/RipDialog.kt` (the `RipPanel` tab), `ui/RipSettings.kt` | The Rip CDs tab of the player and its settings | New |
| tests | `DiscIdTest`, `NamesTest`, `FlacTest`, `MusicBrainzTest`, `IdentifyTest`, `AiVisionTest`, `RipNasPathTest`, `RipPlanTest`, `RipJobTest`, `RipEditTest` | New |
| `scripts/discid_check.py` | Reference disc-ID calculation behind the expected test values | New |

## Licence
The three adapted files are GPL-3.0 and say so in their headers. CamDeck is GPL-3.0 (`LICENSE`, `NOTICE.md`). Do not commit `LICENSE` through
the AI connector: the GPL text contains web addresses and the connector replaces them with a placeholder. If `LICENSE` ever shows the wrong text, restore it from a computer with git.

## Not built
- Importing music from USB flash drives ("audio USBs"). The drive list already shows any USB mass-storage device, but ripping refuses a flash drive with a clear message.
- Ripping several discs from a changer, and a read offset for drives that need one (the option exists in the code, the value is 0).
- Continuing a partly ripped disc after a restart.

## Known leftovers
- One message in `RipRunner` (shown when no network destination is set) still says "Settings → Music → Rip CDs"; the place is Settings → Rip CDs.

## Unverified
- Nothing has run with a real disc. The only drive the UCRT project says it tested is a Pioneer BDR-XS07JL.
- A SATA drive on a SATA-to-USB adapter needs an adapter that is not UAS-only (the screen says so if it is) and enough power; a powered USB hub that passes charging
  through is likely needed.
- Ripping runs in a foreground service of the data-sync kind. On Android 15 that kind is limited to about six hours in a day.
- The disc-ID value for the documented 6-track example is not independently confirmed (see `scripts/discid_check.py`).
- The request and answer shapes of MusicBrainz and the AI services follow their documentation and the app's existing AI code; they were not run against the live services.
- Photo reading and the "is this the right album" check are only as good as the AI model; that is why anything but an exact disc-ID match asks you first.
