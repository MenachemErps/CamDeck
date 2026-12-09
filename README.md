# CamDeck

CamDeck turns an Android tablet into an always-on wall display: one or more live security cameras, with the time, the Hebrew date, zmanim, weather and your calendar arranged around them. It's built for a tablet that stays plugged in on a wall or shelf and should never need touching.

## Features

**Home screen you arrange yourself.** Cameras, clock, weather, month calendar, upcoming events, zmanim, music, photos, the Shabbos lighting shortcut and Android widgets can be tiles. Tap the edit icon or press and hold an empty spot. Drag a tile to move it or drag its corner to resize it. Overlapping tiles move down if there's room; if a move would push another tile outside the saved grid, the layout stays unchanged. Use **Add**, **Undo**, **Tidy up**, or **Layouts** for presets (Classic, Camera focus, Balanced, Info wall, Camera only). Editing asks for the Settings PIN if you set one and saves and closes after inactivity. Switch back to the classic side panel under **Settings → Screen layout → Home screen grid**. Grid mode keeps your Classic placement and size preferences for when you switch back.

**Cameras.** RTSP streams through libVLC (default) or Media3 ExoPlayer, chosen per camera. Optional username and password, a low-resolution sub-stream for the grid, hardware or software decoding. UniFi Protect `rtsps://…:7441/…?enableSrtp` links are played as plain `rtsp://…:7447/…` automatically. Several cameras tile; tap one to enlarge it.

**Honest LIVE status.** A camera only says LIVE while new pictures are reaching the screen. A frozen picture gets a red frame and a NOT LIVE banner with the time of the last real picture. Stalled streams reconnect with backoff (2 → 4 → 8 → 16 → 30 s), wait quietly while Wi-Fi is down, and switch to software decoding if the hardware decoder keeps freezing.

**Clock and text sizing.** Grid and Classic share the time, Hebrew date, event formatting, and the Fact/Vort shortcut. Choose Hebrew or English and roll the Hebrew date at shkiah, tzeis or midnight (with an optional ליל label). Under **Settings → Screen layout → Clock text**, turn on **Show individual clock text controls** to size the time, civil date, Hebrew date, parsha and holidays, upcoming events, and zmanim separately. The camera overlay uses the same settings for the time, Hebrew date, and event text it shows, and still omits seconds. Tall Grid clocks scroll when their details don't fit. The same settings screen has separate dashboard, settings, built-in Grid tile, and detail-view text sizes. Third-party widgets draw their own text.

**Zmanim.** From Hebcal (official, free, by location) or Chabad.org (by US ZIP code), with automatic fallback to the other source and a visible note when that happens. Each zman can sit next to the time, under the camera or in its own card, with English or Hebrew names. The next zman today is highlighted with a countdown; candle lighting and the end of Shabbos/Yom Tov show all week. Today plus the next seven days are kept on the tablet, and sunset/tzeis are also calculated offline so the Hebrew date still rolls over without internet.

**Weather.** US National Weather Service (default, free), Google Weather (needs your own key) or Open-Meteo. The tile and full forecast use drawn condition icons, with scrollable hourly forecasts and daily outlooks. The compact tile suppresses low-signal rain indicators; open the full forecast for more detail.

**Calendar and events.** A month card with Hebrew dates and holidays, plus a full calendar with labeled month navigation and a selected-day schedule that sits below the grid on narrow screens. Events come from the tablet's calendars and from CamDeck's own event list, which can be synced to a tablet calendar without displaying a second copy in CamDeck. The event editor puts the invitation photo above the form on narrow screens, and its date and time pickers follow the app theme.

**Invitation scanner (optional).** Photograph an invitation and an AI model of your choice (OpenAI, Google Gemini, Anthropic or OpenRouter, with your own API key) fills in the event. Hebrew dates are converted on the tablet, not by the AI, and nothing is saved until you review it.

**Fact of the day and Friday vort (optional).** Using the same AI key: an interesting fact about the Hebrew date, and on Fridays a short vort on the parsha. Limited to two requests of each per day; answers are saved.

**Music and photos.** The music browser highlights the current folder and has labeled navigation. Immich featured memories can be shown as a tile; the viewer has a wrapping toolbar and its own text size. Set the tile's size in **Edit home screen** in Grid mode, or use the applicable Classic card controls.

**Appearance and widgets.** Choose Light, Dark or System appearance. The settings PIN keypad uses the active theme and can scroll when space is tight. CamDeck reports measured widget dimensions to Android on resize and reattach; whether a widget changes its layout is up to its provider.

**Built to stay on screen.** Can be the Home app, starts on boot, runs a foreground keep-alive service, relaunches after a crash (with back-off and a safe mode if it keeps crashing), dims at night, and locks Settings behind a PIN. Optional device-owner kiosk mode.

**Backups.** Settings and events are saved automatically to `Download/CamDeck/` on the tablet (newest seven kept) and can be restored from Settings → Backup. API keys and tokens are never included.

## Install

1. Download the latest `CamDeck-x.y.z.apk` from this repository's Releases on the tablet.
2. Allow your browser or file manager to install apps when Android asks.
3. Open CamDeck → Settings → **Cameras** → *Add camera* and paste your stream link.
4. Settings → **Always on** walks you through the permissions that keep it running (Home app, display over other apps, unrestricted battery, Samsung "Never sleeping apps", notifications).

### Optional: device-owner kiosk mode

Remove all accounts from the tablet, enable USB debugging, then:

```
adb shell dpm set-device-owner app.camdeck/.kiosk.AdminReceiver
```

Undo it from Settings → Always on, or:

```
adb shell am broadcast -a app.camdeck.CLEAR_DEVICE_OWNER -n app.camdeck/.kiosk.AdminCommandReceiver
```

Forgot the Settings PIN:

```
adb shell am broadcast -a app.camdeck.RESET_PIN -n app.camdeck/.kiosk.AdminCommandReceiver
```

These broadcasts are only accepted from the adb shell.

## Updates

Settings → **Updates** checks this repository's Releases and installs newer APKs (Android shows a confirmation unless CamDeck is device owner). You can point it at your own fork. Android only accepts an update signed with the same key as the installed app.

**UI audit release:** `v1.0.112` includes PR #51 and the preceding UI fixes. The APK build and release unit tests passed. Samsung-specific widget reflow after reboot, clipping at the largest text sizes, and camera continuity during grid edits still need the [tablet acceptance checks](docs/tablet-ui-acceptance.md).

## Building

GitHub Actions runs release unit tests and builds the APK on eligible pushes to `main` (`.github/workflows/android.yml`). Test branches (`material3`, `redesign/**`) upload artifacts only. To publish signed releases, add three repository secrets:

| Secret | Value |
|---|---|
| `CAMDECK_KEYSTORE_B64` | Base64 of a PKCS12 keystore containing a key with alias `camdeck` |
| `CAMDECK_STORE_PASSWORD` | Keystore password |
| `CAMDECK_KEY_PASSWORD` | Key password |

Create a key once and keep a copy offline:

```
keytool -genkeypair -keystore camdeck-release.jks -storetype PKCS12 -alias camdeck -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=CamDeck"
base64 -w0 camdeck-release.jks
```

Without these secrets the workflow still builds a debug-signed APK as an artifact but doesn't publish a release. Never commit a keystore; `.gitignore` excludes them.

Locally: JDK 17, Android SDK 36 and Gradle 8.14, then `gradle :app:testReleaseUnitTest :app:assembleRelease` (set `CAMDECK_KEYSTORE`, `CAMDECK_STORE_PASSWORD` and `CAMDECK_KEY_PASSWORD` to sign).

`scripts/restore-urls.py` repairs web addresses in a few XML and Kotlin files that some AI upload tools replace with a placeholder. It's harmless when nothing needs fixing.

## Privacy

No ads, no analytics, no account. Camera addresses and logins, API keys, events and invitation photos are stored on the tablet. CamDeck contacts the services you configure, including camera, weather, zmanim, network music and Immich sources, plus GitHub for update checks. If you use an AI feature, CamDeck sends the request to your chosen provider; an invitation scan sends the photo for processing. Backup files contain camera addresses and logins, so keep them private.

## Data sources and licenses

- CamDeck is licensed under the Apache License 2.0 (see `LICENSE`).
- Third-party libraries and data sources are listed in `NOTICE.md`.
- Zmanim from Chabad.org use the same unofficial service as the Chabad.org website; it may change without notice, and Hebcal is used automatically when it fails. Hebcal is the recommended source.
- AI-written facts and vorts can be wrong; check before relying on them.

## Contributing

See [AGENTS.md](AGENTS.md) for the source map, UI design decisions, and verification rules.
