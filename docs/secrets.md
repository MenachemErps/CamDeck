# How CamDeck keeps your keys

Two layers, for two different problems.

## 1. Locked on the tablet (Android Keystore)

The keys listed below are saved as `enc1:` text, locked with an AES-256 key that lives in the Android Keystore. The key can be used by CamDeck on this tablet but can't be read out of it. Anyone who copies the settings file (or an Android backup of it) gets locked text.

| Key | Where it is saved |
|---|---|
| Main AI key, Google weather key, update token | the settings document (`camdeck` file) |
| Camera passwords | the settings document, inside each camera |
| Backup AI keys | `camdeck_cache` (`ai_backups`) |
| UniFi Protect API key | `protect_events` file |
| Spotify refresh token | `spotify_auth` file |

Code: `util/SecretBox.kt` (the text form, pure), `util/KeystoreCipher.kt` (the Keystore key), `data/Secrets.kt` (which fields are secret, locking and unlocking them, and the held keys below). `Prefs` locks on save and unlocks on load, so the rest of the app still sees plain values in memory.

- An older plain-text key is locked the first time the new version starts.
- If the Keystore can't lock a key, it is saved as before (a key is never lost to a Keystore problem) and the Diagnostics log says so. **Spotify is the exception:** an unlocked refresh token is kept in memory only, never saved in plain text.

### A key that can't be unlocked is kept, not blanked

The Keystore key is tied to this app on this tablet. Two different things can stop a locked key from opening:

- **A hiccup**: the key store isn't ready yet right after a boot, or a one-off error. The next start opens it.
- **A permanent loss**: a reinstall, clearing the app's data, or restoring to another tablet (Google's cloud backup restores the locked text but not the Keystore key).

CamDeck can't tell them apart, so in both cases the key comes back **blank in memory** (the feature that needs it is simply off, and Settings says so) but its locked text is **held** and written back unchanged whenever the setting is saved while the key is still blank (`SecretFields.hold` / `heldText`). A hiccup therefore can't destroy a key. Typing a new key replaces the held one. **Settings → Backup → API key backup → Forget them** drops the held keys for good. First-sight copies of the original text are also kept as `settings_locked`, `ai_backups_locked` and `apiKey_locked`.

A held **camera** password is dropped on its own when its camera no longer exists (the camera was deleted, or a restored backup has other cameras), so the warning doesn't stay on for a key that is gone (`SecretFields.pruneHeld`). The settings keys, the backup AI keys and the UniFi key are only dropped by *Forget them* or by typing a new one.

Updates keep the key as long as they are signed with the same signing key (the release workflow signs with the key from the repository secrets when they are configured; without them it signs with a debug key, and Android would refuse the update).

Not changed: the Settings PIN (compared as typed), the stream addresses (a UniFi stream address contains a token), and the logins that already have their own Keystore keys: lights (Kasa), CD ripper, music shares, Immich.

**Cloud backup trade-off.** Before this change the keys were plain text in files Google's cloud backup includes, so a reinstall with a cloud restore could bring them back. Now the restored text is locked and can't be opened on the new install, so the keys come back blank: use the key backup file below. The lighting file is already excluded from backups (`backup_rules.xml`, `data_extraction_rules.xml`).

## 2. Passphrase key backup (survives a reinstall)

Settings → Backup → API key backup. You choose a passphrase (8+ characters); CamDeck writes the keys into one file, locked with that passphrase (PBKDF2-HMAC-SHA256, 200,000 rounds, then AES-256-GCM), wherever you choose to save it (the Android file picker: Downloads, Drive, a USB stick). To restore, type the same passphrase and pick the file.

- CamDeck can't recover a forgotten passphrase.
- The file holds: the keys in the table above except camera passwords (those are in the normal settings backup) and the Spotify refresh token. Spotify auth is excluded from Android cloud and device-transfer backups as well; sign in again after reinstalling. The access token is only in memory.
- `data/KeyVaultCrypto.kt` (file format, pure), `data/KeyVault.kt` (what goes in it: one `KeySource` per kind of key; another module can add its own), `ui/KeyVaultSettings.kt` (the card).

Not verified on a tablet yet: the real Keystore (including the first-start migration of existing plain keys), the file picker in kiosk (pinned) mode, and how long the passphrase step takes on the tablet.
