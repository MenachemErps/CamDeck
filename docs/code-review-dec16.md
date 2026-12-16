# Code review, seventh pass (Dec 16)

Follows the six passes in [code-review.md](code-review.md). A reading review: nothing was run on a tablet, and CI is the only machine check.

## Read in full

- **Zemer copy and MP3:** `music/ZemerNasSchedule`, `music/ZemerNasPlan`, `music/Mp3Convert`, `music/Mp3Head`, `music/Id3Tag`.
- **Music helpers:** `music/CacheLimit`, `music/CacheStamp`, `music/ArtDiskCache`, `music/QueueOrder`, `music/AlbumCopies`, `music/BluetoothAudio`.
- **The lock:** `music/LockChain`, `music/YomTovChain`, `music/YomTovDays`.
- **Keys:** `data/KeyVaultCrypto`.
- **Zemer:** `zemer/ZemerAlbums` (with `ZemerNames`, `AlbumMemory`), `zemer/ZemerPlan`, `zemer/ZemerPrefs`, `zemer/ZemerSyncPlan` (with `ZemerQuiet`), `zemer/ZemerQueueRuns`, `zemer/ZemerArt`, `zemer/ZemerAlbumIds` (with `ZemerProbePlan`), `zemer/ZemerApp`.
- **Invitations:** `info/InviteOcr` (its `weekday` numbering, 1 = Sunday, agrees with `InviteScanner`).
- **Video:** `player/CameraSession` (again), `player/ExoStreamPlayer`, `player/VlcStreamPlayer`.

## Fixed

- **`YomTovChain`:** with no havdalah time known, a candle lighting up to 30 h after the estimated end joined the same lock, so a Yom Tov starting on Sunday night kept Sunday daytime locked. Now only candle lightings before the estimated end or up to 3 h after it (a second night lit after nightfall) join. Tests: `YomTovChainTest`.
- **`BluetoothAudio`:** when Bluetooth was turned off, the A2DP helper was dropped without `closeProfileProxy`, and a pair / connect spinner could stay on. It is now given back and the spinner cleared.
- **`ZemerNasPlan.plan`:** a song really titled "X (2)" next to two songs titled "X" got the same file name as the second one. Every path in a plan is now different. Test: `ZemerNasNameClashTest`.
- **`ZemerAlbums` / `AlbumMemory`:** a song only seen again moved to the newest place in memory, but that order was saved only with the next real change. A change of order is now saved too (it doesn't refile the Library). Test: `ZemerReviewPass7Test`.
- **`ZemerArt.load`:** an `OutOfMemoryError` while reading a picture's bytes wasn't caught, and pictures from the Zemer app's own resources had no size limit. Both handled (3 MB, like downloads).
- **`ZemerConfig.withApproved`:** with two old entries for one artist (one by id, one by name) only the first was replaced. All are now replaced by one, keeping the real id. Test: `ZemerReviewPass7Test`.
- **`AlbumCopies.named`:** any artist name containing the other matched ("Ari" matched "Mari"), so an album with a common title could take another artist's cover. Exact matches come first, then whole credited names ("A" and "A & B"). Test: `AlbumCopiesCreditsTest`.

## Checked and fine

- `Mp3Head`, `Id3Tag`, `Mp3Convert`, `ZemerNasSchedule`, `YomTovDays`, `LockChain`, `KeyVaultCrypto`, `CameraSession`'s progress marker.

## Still not read

The Compose screens (about 55 files under `ui/`), `lights/LightSync`, `LegacyPlan`, `SmartRules`, `TpLinkClient`, the CD ripper's drive code, `motion/FrameGrabber`, the rest of `NetShares.kt`, `zemer/ZemerRemote` and `ZemerLibrary` since their last read, `zemer/ZemerIds`, `ZemerAlbumOwner`, `ZemerQueueSettle`, `player/StreamPlayer`, `player/LiveSessions`.
