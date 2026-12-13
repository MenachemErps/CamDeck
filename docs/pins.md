# The three PINs

CamDeck has three separate PINs. Each one has its own storage and its own keypad, and none of them opens the others' things.

| PIN | Opens | Kept in | How | Set in |
|---|---|---|---|---|
| Settings PIN | Settings, and editing the home screen | main settings (`Prefs`, `AppSettings.pin`) | plain text in the app's private storage | Settings → Always on → Pin & lock |
| Lighting PIN | The Set Shabbos lighting tile (`ui/KasaTile.kt`) | `camdeck_lights` file (`lights/LightPin.kt`), kept out of Android backups | salted PBKDF2 hash only | Settings → Always on → Pin & lock |
| Zemer PIN | The Zemer tab of the music player | music cache (`zemer/ZemerPrefs.kt`) | salted PBKDF2 hash only | Settings → Music → Zemer |

The Settings PIN and the lighting PIN are each typed twice (a second field, *Type it again*) and only saved when the two match, so a mistyped digit can't lock you out.

## Lighting PIN

- Code: `lights/LightPin.kt` (hash, lockout and storage; no Android in the hash and lockout, so they are unit tested), `ui/LightPinDialog.kt` (keypad), `ui/LightPinSettings.kt` (the card in Settings).
- The lights code has its own copy of the hashing and lockout on purpose, so it doesn't depend on the music or settings code.
- Until a lighting PIN is set, the tile keeps asking for the Settings PIN (so an update changes nothing). Once one is set, the Settings PIN no longer opens the lights.
- Five wrong tries lock the keypad for 30 s, then 60 s, 120 s, 240 s, at most 5 min. The count lives as long as the app runs.
- It is not in settings exports or automatic backups.
- Forgot it: Settings is behind the Settings PIN, so set a new lighting PIN there.
