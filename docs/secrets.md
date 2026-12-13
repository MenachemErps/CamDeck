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

Code: `util/SecretBox.kt` (the text form, pure), `util/KeystoreCipher.kt` (the Keystore key), `data/Secrets.kt` (which fields are secret, locking and unlocking them). `Prefs` locks on save and unlocks on load, so the rest of the app still sees plain values in memory.

- An older plain-text key is locked the first time the new version starts.
- If the Keystore can't lock a key, it is saved as before (a key is never lost to a Keystore problem) and the Diagnostics log says so.
- The Keystore key is tied to this app on this tablet. After a reinstall, clearing the app's data, or restoring to another tablet, the locked text can't be opened: those keys come back blank, Settings says so, and the original locked text is kept (`settings_locked`, `ai_backups_locked`, `apiKey_locked`).
- Updates keep the key as long as they are signed with the same signing key (CI signs every release with the one in the repository secrets).

Not changed: the Settings PIN (compared as typed), the stream addresses (a UniFi stream address contains a token), and the logins that already have their own Keystore keys: lights (Kasa), CD ripper, music shares, Immich.

## 2. Passphrase key backup (survives a reinstall)

Settings \u2192 Backup \u2192 API key backup. You choose a passphrase (8+ characters); CamDeck writes the keys into one file, locked with that passphrase (PBKDF2-HMAC-SHA256, 200,000 rounds, then AES-256-GCM), wherever you choose to save it (the Android file picker: Downloads, Drive, a USB stick). To restore, type the same passphrase and pick the file.

- CamDeck can't recover a forgotten passphrase.
- The file holds: the keys in the table above except camera passwords (those are in the normal settings backup).
- `data/KeyVaultCrypto.kt` (file format, pure), `data/KeyVault.kt` (what goes in it: one `KeySource` per kind of key; another module can add its own), `ui/KeyVaultSettings.kt` (the card).

Not verified on a tablet yet: the file picker in kiosk (pinned) mode, and how long the passphrase step takes on the tablet.
