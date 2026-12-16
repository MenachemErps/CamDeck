# Code review, seventh pass (Dec 16)

Follows the six passes in [code-review.md](code-review.md). A reading review only: nothing was run on a tablet, and CI is the only machine check. **No bug was found that needed a code change**, so this pass changes no code.

## Read in full

- **Zemer copy and MP3:** `music/ZemerNasSchedule`, `music/ZemerNasPlan`, `music/Mp3Convert`, `music/Mp3Head`, `music/Id3Tag`.
- **Music helpers:** `music/CacheLimit`, `music/CacheStamp`, `music/ArtDiskCache`, `music/QueueOrder`, `music/AlbumCopies`, `music/BluetoothAudio`.
- **The lock:** `music/LockChain`, `music/YomTovChain`, `music/YomTovDays`.
- **Keys:** `data/KeyVaultCrypto`.
- **Zemer:** `zemer/ZemerAlbums` (with `ZemerNames`, `AlbumMemory`), `zemer/ZemerPlan`, `zemer/ZemerPrefs`, `zemer/ZemerSyncPlan` (with `ZemerQuiet`), `zemer/ZemerQueueRuns`, `zemer/ZemerArt`, `zemer/ZemerAlbumIds` (with `ZemerProbePlan`), `zemer/ZemerApp`.
- **Invitations:** `info/InviteOcr` (its `weekday` numbering, 1 = Sunday, was checked against the prompt in `InviteScanner`: they agree).
- **Video:** `player/CameraSession` (again), `player/ExoStreamPlayer`, `player/VlcStreamPlayer`.

## Checked and fine

- `Mp3Head`: MPEG version, layer, bit-rate and sample-rate tables, frame length (144000 or 72000 x kbps / rate + padding), side-info sizes and the CRC offset all match the format; only an Info / Xing frame is dropped, and the ID3 tag is written before the filter so it can't hide the frame.
- `Id3Tag`: v2.3 header, sync-safe tag size, plain 32-bit frame sizes, UTF-16 text with a byte-order mark, the APIC layout (encoding, MIME, 0, type 3, empty description).
- `Mp3Convert`: one encoder at a time and closed exactly once; output format changes before the first sample are followed, a sample-rate change after it fails cleanly; a song that decodes under 97% of its length is refused; priority is restored.
- `ZemerNasSchedule`: 1 h, then 2, 4 and at most 6 h after runs that copy nothing; 1 h while waiting for Shabbos / Yom Tov.
- `YomTovDays`: Yom Tov days in and out of Israel; a Shabbos next to a run joins it. `LockChain` and `YomTovChain` join touching windows.
- `KeyVaultCrypto`: a wrong passphrase or a changed file is `WrongPassphrase`, a file that isn't a vault is `NotAVault`, nothing throws.
- `CameraSession` compares the progress marker with `!=`, so the ExoPlayer counter starting again from 0 after a reconnect can't make a working picture look frozen.

## Noticed and left alone

- `YomTovChain`: when no havdalah time is known, a candle lighting up to 30 h after the estimated end joins the same lock, so a Yom Tov starting on Sunday night could keep Sunday daytime locked. It locks too much, never too little, and only without Hebcal data.
- `BluetoothAudio`: when Bluetooth is turned off the A2DP helper is dropped without `closeProfileProxy`. Small, and it is asked for again when Bluetooth comes back.
- `ZemerNasPlan.plan`: a song really titled "X (2)" in the same folder as two songs titled "X" would get the same file name as the second one. Very unlikely.
- `AlbumMemory.learnAll` returns false when a song was only seen again, so its newer place in the "least recently seen" order is saved only with the next real change. Nothing is lost.
- `ZemerArt.load`: an `OutOfMemoryError` while reading the bytes (not while decoding) isn't caught. Pictures are capped at 3 MB, so this is theoretical.
- `ZemerConfig.withApproved`: with two old entries for one artist (one by id, one by name) only the first is replaced. Only possible with a hand-edited or very old list.
- `AlbumCopies.named`: the loose artist matching from the Dec 15 review is still there.

## Still not read

The Compose screens (about 55 files under `ui/`), `lights/LightSync`, `LegacyPlan`, `SmartRules`, `TpLinkClient`, the CD ripper's drive code, `motion/FrameGrabber`, the rest of `NetShares.kt`, `zemer/ZemerRemote` and `ZemerLibrary` since their last read, `zemer/ZemerIds`, `ZemerAlbumOwner`, `ZemerQueueSettle`, `player/StreamPlayer`, `player/LiveSessions`.
