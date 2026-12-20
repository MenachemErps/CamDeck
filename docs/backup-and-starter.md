# Backup: what is in it, and the home screen a new install starts with

Dec 14. The owner installed CamDeck on a new tablet, restored a backup, and the home layout was not the same as on the old one ("not all config gets backed up"); they also asked that a new install start with the screen in their photo.

## What was found about the layout

**The home layout was already in the backup**: `Extras.homeTiles` (and `shabbosTiles`, `homeGrid`) are written under `extras` and read back by `restore`. So the code does not explain the difference by itself, and I could not see the old tablet's backup file. What can explain it:

1. **The backup ran only every 15 minutes** (and not until a minute after the app started), writing a file only when something had changed. A layout edited after the last check, then copied to the new tablet, was not in the file. It is now checked **every 5 minutes**; the check only builds the text and compares it, and a file is written only on a change.
2. **A different file was picked**: the folder keeps one file per day for 7 days.
3. **A backup made by a version without extras** has no layout.

So the restore now says what it did: *"Home layout: 6 tile(s)."*, or *"This backup has no saved home layout, so the screen is laid out from the classic settings."*, or *"This backup has no home layout or newer settings: it was made by an older version."* If the layout still doesn't match after a restore, that sentence says which of the cases it was.

## What was missing from a backup, and is in it now

A backup file is: `settings` (the main settings and events), `extras` (the newer settings, the layout, the colors), and, new, **`more`**:

| Part of `more` | What it holds | Applied on restore |
|---|---|---|
| `unifi` | UniFi detections: on/off, console address, People only, side, keep time, most shown, close time, self-signed certificate, which Protect camera goes with each CamDeck camera. **Never the API key.** | at once (type the key again) |
| `motion` | for each camera: movement detection on/off, sensitivity, how often, quiet time, zones, line | at once |
| `zemer` | Zemer on/off, the **approved artists**, when it locks again, "guard everything". **Never the Zemer PIN.** | at once; the PIN stays the one on this tablet |
| `spotify` | Spotify on/off, the public client id, the **approved artists**. **Never the chosen tablet device and never a token** | at once; sign in to Spotify and choose this tablet's Spotify again |
| `cache` | What moved (animals and the rest), one picture per visit, one picture per moment, brightness / saturation / text color of the colored parts, the Hebrew-date photo search width, the photo info button, the UniFi video clips switch and length (`clip_on`, `clip_sec`; never the saved UniFi user and password) | saved at once, applied when CamDeck starts (the restore says to restart) |

`BackupMore` (pure, tested) builds and reads these; `AutoBackup.moreJson` and `applyMore` do the reading and applying. Each piece is built on its own and left out when it can't be read (never replaced by defaults), and each is applied and caught on its own, so one that fails doesn't stop the others. Movement settings and camera links are restored only for cameras that are in the restored settings. An older backup has no `more` and restores exactly as before.

## What is not in a backup, and why

- **Keys and passwords**: API keys (Immich, AI, UniFi), the GitHub token, the Settings PIN, the Zemer PIN, camera, Kasa and network-share passwords. The file sits in Download/CamDeck where any file manager can open it. (The camera logins that are inside the camera list in `settings` were there before this change.)
- **The photo source choice** (Immich, a network folder, or a folder on the tablet): a folder on the tablet is a permission that does not move to another tablet. The Immich address is in `extras` and comes back; choose the source again under Settings → Photos.
- **Network share addresses and the Kasa lighting plan**: stored with their logins; not read in this pass.
- **The Kids button and other small Torah-bits choices**: their storage was not read in this pass.
- **Widgets**: bound to a tablet.
- **Caches**: learned albums, the Zemer song list, saved detections, weather.

## The home screen a new install starts with

`HomeLayout.starter()`: the screen in the owner's photo, on the 24 x 16 grid.

| Tile | Column, row, width x height |
|---|---|
| Clock (with the Hebrew date and the events block) | 0, 0, 16 x 3 |
| Camera | 0, 3, 16 x 10 |
| Music player | 0, 13, 8 x 3 |
| Zmanim card | 8, 13, 8 x 3 |
| Weather | 16, 0, 8 x 8 |
| Month calendar | 16, 8, 8 x 8 |

The six tiles fill the grid exactly. The Zmanim card shows **four times**: dawn (alos), the end of the time for the Shema, midday (chatzos) and sunset (shkiah), `STARTER_ZFIELDS`. (A new install used to show eleven next to the clock.) Names are English, as the app's default; Hebrew names and the Hebrew date in letters are a setting.

**When it applies.** Only when nothing is saved yet and no camera has been added (`ExtraPrefs`), and it is saved at once, so it can't change under you if you add a camera first. A tablet that already has saved settings keeps its layout; a tablet with a layout keeps it; a restore replaces it with the layout in the file (a file with no layout leaves the classic one). A settings file or backup that has no list of zmanim still gets the old eleven (`DEFAULT_ZFIELDS`); only `AppSettings()` itself defaults to the four.

## Not verified on a device

Built and unit-tested (the starter layout fills the grid and survives save and read, the zmanim defaults, the backup parts: known keys only, size limits, no PIN, no key, a damaged part never throws) but not run on a tablet. Check: a fresh install shows the photo's layout; Back up now, then restore on the other tablet: the message names the tile count, and after a restart the UniFi, movement, Zemer and detection choices are there.
