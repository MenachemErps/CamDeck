# CD ripper: status and design

Status on the branch `redesign/cd-ripper-core`: the engine, the album identification and the network writer are in
(`app/src/main/java/app/camdeck/rip/`). The service that runs a rip in the background and the screens are not built yet.
Nothing here is reachable from the UI, and none of it has been run on a tablet or with a real disc.

## What is in
| File | What it does | Origin |
|---|---|---|
| `ScsiDrive.kt` | Talks to a USB optical drive with SCSI/MMC commands over USB Bulk-Only: table of contents, READ CD, speed, eject | Adapted from the Uyatame CD Ripping Tool (UCRT), GPL-3.0. Burning commands removed, messages in English |
| `CdRipper.kt` | Rip loop with retries, C2 error flags, read offset, cancel | Adapted from UCRT, GPL-3.0 |
| `Flac.kt` | Pure Kotlin FLAC encoder, tags, embedded cover, retag | Adapted from UCRT, GPL-3.0 |
| `DiscId.kt` | MusicBrainz disc ID from the table of contents | New |
| `Meta.kt` | `AlbumMeta`, where names came from, file and folder naming | New |
| `MusicBrainz.kt`, `RipHttp.kt` | MusicBrainz and Cover Art Archive lookups: one request a second, a User-Agent, waits for the camera video to settle, https only | New |
| `AiVision.kt` | Reads a photo of a CD case (or guesses from a folder name) with the AI key already set up, main key then backups, same rest rules as the invitation scanner | New |
| `Identify.kt` | Finds the album: disc ID first (no AI), then photo + AI + MusicBrainz by name, then what the AI read | New |
| `PhotoPrep.kt` | Turns the case photo upright and shrinks it for the AI | New |
| `RipPrefs.kt`, `RipNas.kt` | The write-enabled rip destination with its own login (password encrypted with the Android Keystore), and a writer that saves each file as `.part`, checks its size and then renames it | New |
| tests | `DiscIdTest`, `NamesTest`, `FlacTest`, `MusicBrainzTest`, `IdentifyTest`, `AiVisionTest`, `RipNasPathTest` | New |
| `scripts/discid_check.py` | Reference disc-ID calculation behind the expected test values | New |

## How a disc is identified
1. The table of contents gives a disc ID; MusicBrainz is asked about it. An exact match needs no AI and no question.
2. Otherwise the photo goes to the AI key already set up (main key, then backups), which reads artist, album, year and any printed
   track list. MusicBrainz is then searched by that name; a hit is only used when it scores 60 or more and has exactly as many
   tracks as the disc. The real track list and the front cover come from there.
3. The AI cannot fetch pictures, so the front cover always comes from the Cover Art Archive; the user's own photo is the fallback.
4. Anything that did not come from an exact disc-ID match asks the user to confirm the names before anything is saved.
5. If nothing is found, tracks are named "Track 01" and so on and the user types the names.

## Where files go
`Artist/Album (Year)/NN - Title.flac` and `cover.jpg` on the rip destination (Settings, not built yet): a separate share with its
own write login. The music-library shares stay read-only. Each file is written as `name.part`, checked against the size sent, and
renamed only then; writes are paced like other background transfers so the camera stream stays smooth.

## Licence
The three adapted files are GPL-3.0 and say so in their headers. CamDeck was switched to GPL-3.0 on 2026-12-09 (`LICENSE`,
`NOTICE.md`). Do not commit `LICENSE` through the AI connector: the GPL text contains web addresses and the connector replaces
them with a placeholder. If `LICENSE` ever shows the wrong text, restore it from a computer with git.

## Not built yet
- Rip service: a foreground service so ripping continues while the dashboard shows or the screen is off, with a notification,
  retries, and temporary files deleted only after the upload is confirmed.
- Rip screen and settings: take a photo first (optional), insert the disc, see the names, confirm, watch progress; the rip
  destination and its Test button.
- USB flash drives with music files: pick the drive, group by folder, name from tags or from the AI, copy to the same layout.
- Hardware notes: a SATA drive on a SATA-to-USB adapter needs an adapter that is not UAS-only (the driver says so if it is) and
  enough power; a powered hub that passes charging through is likely needed.

## Unverified
- None of the Kotlin has been run on a device. The build only proves it compiles and that the unit tests pass.
- The disc-ID value for the documented 6-track example is not independently confirmed (see `scripts/discid_check.py`).
- The request and answer shapes of MusicBrainz and the AI services follow their documentation and the app's existing AI code;
  they were not run against the live services from here.
- No drive, disc or Android device was used. The only drive the UCRT project says it tested is a Pioneer BDR-XS07JL.
