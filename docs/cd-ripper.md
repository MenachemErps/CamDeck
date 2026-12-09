# CD ripper: status and design

Status on the branch `redesign/cd-ripper-core`: the engine is in (`app/src/main/java/app/camdeck/rip/`), the app around it is
not built yet. Nothing here is reachable from the UI, and none of it has been run on a tablet or with a real disc.

## What is in
| File | What it does | Origin |
|---|---|---|
| `ScsiDrive.kt` | Talks to a USB optical drive with SCSI/MMC commands over USB Bulk-Only: table of contents, READ CD, speed, eject | Adapted from the Uyatame CD Ripping Tool (UCRT), GPL-3.0. Burning commands removed, messages in English |
| `CdRipper.kt` | Rip loop with retries, C2 error flags, read offset, cancel | Adapted from UCRT, GPL-3.0 |
| `Flac.kt` | Pure Kotlin FLAC encoder, tags, embedded cover, retag | Adapted from UCRT, GPL-3.0 |
| `DiscId.kt` | MusicBrainz disc ID from the table of contents | New |
| `Meta.kt` | `AlbumMeta`, where names came from, file and folder naming | New |
| tests | `DiscIdTest`, `NamesTest`, `FlacTest` | New |
| `scripts/discid_check.py` | Reference disc-ID calculation behind the expected test values | New |

## Licence: do this before merging
The three adapted files are GPL-3.0 and say so in their headers. CamDeck is still Apache-2.0, which is not compatible with
shipping them. Before this branch is merged:
1. Replace `LICENSE` with the unmodified GPL-3.0 text.
2. Update `NOTICE.md` (the project is GPL-3.0; keep the library table; add the UCRT credit).
3. Update the licence line in `README.md` and the mention in `AGENTS.md`.
Commit the new `LICENSE` from a computer with git, not through the AI connector: the GPL text contains web addresses and the
connector replaces those with a placeholder. The libraries CamDeck uses (Apache-2.0, LGPL-2.1-or-later) can be used in a GPL-3.0 app.

## Not built yet
- Rip service: a foreground service so ripping continues while the dashboard shows or the screen is off.
- Photo step: before the disc goes in, ask for a photo of the CD or case (optional).
- Identification: MusicBrainz by disc ID first (no AI when it matches); otherwise the photo goes to the AI key already set up
  in Settings (main key, then backups) to read artist, album, year and any printed track list; then MusicBrainz by name for
  the real track list; otherwise "Track 01" and so on. Names from an AI guess ask for confirmation before upload.
- Cover art: the AI cannot fetch pictures, so its answer is used to look up the front cover in the Cover Art Archive;
  the user's own photo of the cover is the fallback.
- NAS output: a separate write-enabled share (its own login) with `Artist/Album (Year)/NN - Title.flac` and `cover.jpg`.
  The existing music shares stay read-only. Uploads are paced like other background transfers so the camera stream stays smooth;
  the temporary copy is deleted only after the upload is confirmed.
- USB flash drives with music files: pick the drive, group by folder, name from tags or from the photo and AI, copy to the same layout.
- Hardware notes: a SATA drive on a SATA-to-USB adapter needs an adapter that is not UAS-only (the driver says so if it is) and
  enough power; a powered hub that passes charging through is likely needed.

## Unverified
- The Kotlin has never been compiled by the author of this change before this branch's first CI run.
- The disc-ID value for the documented 6-track example is not independently confirmed (see `scripts/discid_check.py`).
- No drive, disc or Android device was used.
