# CamDeck

CamDeck turns an Android tablet into an always-on wall display: one or more live security cameras, with the time, the Hebrew date, zmanim, weather and your calendar arranged around them. It's built for a tablet that stays plugged in on a wall or shelf and should never need touching.

## Features

**Home screen you arrange yourself.** Cameras, clock, weather, month calendar, upcoming events, zmanim, music, photos, the Shabbos lighting shortcut and Android widgets can be tiles. Tap the edit icon or press and hold an empty spot. Drag a tile to move it or drag its corner to resize it. Overlapping tiles move down if there's room; if a move would push another tile outside the saved grid, the layout stays unchanged. Use **Add**, **Undo**, **Tidy up**, or **Layouts** for presets (Classic, Camera focus, Balanced, Info wall, Camera only). Editing asks for the Settings PIN if you set one and saves and closes after inactivity. Switch back to the classic side panel under **Settings → Screen layout → Home screen grid**. Grid mode keeps your Classic placement and size preferences for when you switch back. In Grid mode the **Settings gear sits in the top-right corner of the screen**, over whichever tile is there, so the clock tile keeps its full width; it hides while you edit.

**Cameras.** RTSP streams through libVLC (default) or Media3 ExoPlayer, chosen per camera. Optional username and password, a low-resolution sub-stream for the grid, hardware or software decoding. UniFi Protect `rtsps://…:7441/…?enableSrtp` links are played as plain `rtsp://…:7447/…` automatically. Several cameras tile; tap one to enlarge it.

**Honest LIVE status.** A camera only says LIVE while new pictures are reaching the screen. A frozen picture gets a red frame and a NOT LIVE banner with the time of the last real picture. Stalled streams reconnect with backoff (2 → 4 → 8 → 16 → 30 s), wait quietly while Wi-Fi is down, and switch to software decoding if the hardware decoder keeps freezing.

**Clock and text sizing.** The wide Grid clock is three colored blocks in one row: time and date, the Hebrew date (with the parsha or holiday under it), and your next event. The Hebrew date lines up against the right edge of its block, and the Fact and Vort buttons sit at the end of that block, one above the other (Fact on top; Vort appears on Fridays, or any day in vort test mode, and a lone Fact button is drawn larger). On a narrow tile the Hebrew block gets its own row with the two buttons side by side, and the event becomes a chip below. When the tile is taller than its content the blocks grow with it, up to 120 dp. Grid and Classic share the time, Hebrew date, event formatting, and the Fact/Vort shortcut. Choose Hebrew or English and roll the Hebrew date at shkiah, tzeis or midnight (with an optional ליל label). Under **Settings → Screen layout → Clock text**, turn on **Show individual clock text controls** to size the time, civil date, Hebrew date, parsha and holidays, upcoming events, and zmanim separately. The camera overlay uses the same settings for the time, Hebrew date, and event text it shows, and still omits seconds. Tall Grid clocks scroll when their details don't fit. The same settings screen has separate dashboard, settings, built-in Grid tile, and detail-view text sizes. Third-party widgets draw their own text.

**Colors.** **Settings → Colors** sets the color and strength of the colored parts of the home screen: the clock tile's three blocks (time and date, Hebrew date, events), the month calendar tile (its background and its holiday days) and the Zmanim card (its background, the box around each zman, and the next-time box). Pick one of nine presets or type a hex code; strength runs from 10 to 100%, and below 100% what is behind the block shows through. *Automatic* keeps the theme color. The text on a block switches between dark and light by how bright the result is, so it stays readable. The Zmanim colors apply to the Zmanim card, not to zmanim shown next to the clock or under the camera. The built-in palette uses blue, teal and slate and has no purple; wallpaper (dynamic) colors keep their own primary and secondary but get a teal third accent.

**Icons.** The Fact, Vort and invitation-scan buttons use three vector drawables (`ic_hebrew_calendar`, `ic_scroll_voice`, `ic_email`) with a pink-to-violet-to-cyan gradient. Recolor all three by editing `icon_c1`, `icon_c2` and `icon_c3` in `res/values/icon_colors.xml`. On the Light theme the buttons get a soft dark disc behind the picture so the pastel gradient stays visible.

**Zmanim.** From Hebcal (official, free, by location) or Chabad.org (by US ZIP code), with automatic fallback to the other source and a visible note when that happens. Each zman can sit next to the time, under the camera or in its own card, with English or Hebrew names. The next zman today is highlighted with a countdown; candle lighting and the end of Shabbos/Yom Tov show all week. In the Zmanim card the times are laid out in a balanced grid that fills the card (four times make 2 × 2, five make 3 + 2, six make 3 + 3), centered, and the text shrinks as far as it must so that even the Shabbos times fit. The card only scrolls when nothing fits at the smallest size. Today plus the next seven days are kept on the tablet, and sunset/tzeis are also calculated offline so the Hebrew date still rolls over without internet.

**Weather.** US National Weather Service (default, free), Google Weather (needs your own key) or Open-Meteo. The tile and full forecast use drawn condition icons. The tile measures itself and shows the most it can without cutting anything off: the temperature header with Feels, Rain (only when it is worth showing), Sunrise and Sunset chips, then a compact Hourly band, then a Daily band under it. When the tile is short, the bands lose their titles, then the chips fold into the header, then the Daily band is dropped. If the chips are too wide for the tile, the least important ones are left out (Rain, then Sunrise, then Feels) rather than scrolled. The full forecast opens from the tile; on a wide screen its banner also shows the weather numbers (rain, wind, humidity, sunrise, sunset and more) next to the temperature.

**Calendar and events.** A month card with Hebrew dates and holidays, drawn with filled tonal cells (today, holidays and Shabbos get their own fill) and a weekday band, plus a full calendar with labeled month navigation and a selected-day schedule that sits below the grid on narrow screens. Events come from the tablet's calendars and from CamDeck's own event list, which can be synced to a tablet calendar without displaying a second copy in CamDeck. The event editor puts the invitation photo above the form on narrow screens, and its date and time pickers follow the app theme.

**Invitation scanner (optional).** Photograph an invitation and an AI model of your choice (OpenAI, Google Gemini, Anthropic or OpenRouter, with your own API key) fills in the event. Hebrew dates are converted on the tablet, not by the AI, and nothing is saved until you review it. With **Settings → Calendar & events → Titles: family names only** on (the default), the title shows just the two sides' family names, groom's side first: `חתונה: כהן - לוי` or `Wedding: Cohen - Levi` (one name when both sides share it, or for a bar mitzvah or bris). The full names go in the event's notes. When no family name is printed, the AI's own title is used; turn the switch off to always use it.

**Fact of the day and Friday vort (optional).** Using the same AI key: an interesting fact about the Hebrew date, and on Fridays a short vort on the parsha. Limited to two requests of each per day; answers are saved.

**Shabbos lighting (testing).** CamDeck can run your lights from rules you make yourself, like the Smart Actions in the Kasa / Tapo apps: "turn the dining room on at candle lighting, off 2 hours after shkiah, on Shabbos and Yom Tov", with times by the clock or by zmanim and an optional brightness. It works with Kasa switches that answer on the local network (port 9999, such as the HS220 dimmer), added under **Switches** (Find switches, Add by IP, or your own subnet). CamDeck writes the next seven days onto each switch as its own schedule, plus weekly backup rules, and reads them back to check, so the lights still switch if the tablet or the internet is off. Nothing is written to a switch from an hour before candle lighting until Shabbos / Yom Tov ends. An order due within about 90 seconds of a sync is carried out by CamDeck itself instead. Brightness is set while the light is off, so it comes on at the right level. CamDeck only touches rules it made (named `camdeck:`); a schedule from another app at the same minute is reported, not removed. The rules screen shows a 3-week preview and, per switch, a Test dialog and what went wrong (for example a switch clock that is off, or a time the switch refused). Kasa-account and Tapo switches keep the older setup. This has not yet run against a real switch; details in [docs/lights.md](docs/lights.md).

**Music and photos.** The music browser highlights the current folder and has labeled navigation. The photo tile shows pictures from your Immich server in one of two ways (**Settings → Photos → Which photos**):

- *Immich's memories (default):* Immich's own "on this day" pictures, chosen by English date.
- *Same Hebrew date in earlier years:* CamDeck works out, offline, the English date of today's Hebrew date in each earlier Hebrew year and asks Immich only for the pictures taken that day (a Hebrew day runs from the evening before, following your "moves to the next day" setting). It asks once per Hebrew day, one small question per year, and each picture is labeled with its Hebrew date and "N years ago". This mode needs an Immich API key that also has the `asset.read` permission; the Test button tells you if it doesn't. Details: [docs/photos-by-hebrew-date.md](docs/photos-by-hebrew-date.md).

Small thumbnails are saved as soon as the list is built. Between **2:00 and 5:59 AM** the card also downloads the full-size picture of every photo in the list, one at a time and only while the cameras are settled, so the slideshow and viewer open instantly in the morning. Pictures that are not in the current list are deleted as soon as the list changes, so the tablet holds about one day of pictures (never more than 300 MB). The overnight download runs while the Photos card is on the home screen; Refresh now in Settings does it immediately. The viewer has a wrapping toolbar and its own text size. Set the tile's size in **Edit home screen** in Grid mode, or use the applicable Classic card controls.

**Zemer (optional).** CamDeck can be a remote control for the Zemer app on the same tablet. The songs of the artists you approve show up in the music browser under Folders (Zemer → artist → album), Artists and Albums with no PIN, and play through Zemer; everything else in Zemer needs the Zemer PIN. An album plays as that album: once Zemer has built its queue, songs from other albums are removed from it, and songs Zemer adds later are removed too. Play all moves from album to album (Next on an album's last song starts the next album, and an album whose remaining song isn't approved is skipped), and Repeat All loops the whole list of albums. Zemer gives an album for a song only when it builds the queue to play it, so CamDeck reads those albums while Zemer is idle (each artist or search at most every 12 hours) and remembers album names on the tablet. During Shabbos and Yom Tov the music lock applies to Zemer too. Details: [docs/zemer-albums.md](docs/zemer-albums.md).

**CD ripper (on hold).** The code to rip a CD from a USB drive to a network share is in the app, but it isn't being used or worked on right now.

**Appearance and widgets.** Choose Light, Dark or System appearance. Text uses the system sans-serif with bolder titles and a little extra spacing on small text. The settings PIN keypad uses the active theme and can scroll when space is tight. CamDeck reports measured widget dimensions to Android on resize and reattach; whether a widget changes its layout is up to its provider.

**Built to stay on screen.** Can be the Home app, starts on boot, runs a foreground keep-alive service, relaunches after a crash (with back-off, and a safe mode that skips Android widgets if it keeps crashing; safe mode ends by itself after 24 hours without a crash, or from its banner), dims at night, and locks Settings behind a PIN. Optional device-owner kiosk mode. Anyone who opens another app (Tapo, a browser) is brought back to CamDeck after the "Come back after" time in Settings. That is on purpose, because nobody should have to find the way back. A 15-minute backup alarm does the same, using the same rules, and never closes CamDeck's own permission pop-ups.

**Backups.** Settings and events are saved automatically to `Download/CamDeck/` on the tablet (the newest backup of each of the last seven days is kept) and can be restored from Settings → Backup. API keys, tokens and the Settings PIN are never included. Restoring keeps the tablet's current PIN and update settings, so an old or edited backup can't change them.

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

Every merge to `main` that builds publishes a new release (`v1.0.<build number>`), so the newest one is always the one to install. See the Releases page for the list. None of the recent changes (including the lighting rules and the family-name invitation titles) has been checked on the tablet yet; the checklist is in [docs/tablet-ui-acceptance.md](docs/tablet-ui-acceptance.md), and the plan for what comes next is in [docs/ROADMAP.md](docs/ROADMAP.md).

## Building

GitHub Actions runs the release unit tests and builds the APK on every pull request into `main` and on pushes to `main`, `material3` and `redesign/**` (`.github/workflows/android.yml`). Only `main` publishes a release; the other branches upload an artifact. A failing build opens (or adds to) one issue called "Build failing", and the next passing build on `main` closes it. To publish signed releases, add three repository secrets:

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

`scripts/restore-urls.py` repairs web addresses that some AI upload tools replace with a placeholder: in a few named XML and Kotlin files, and in the namespace lines of every XML file under `res/`, so a new drawable or layout needs no list entry. It's harmless when nothing needs fixing, and it fails the build if a placeholder is left anywhere else. On branch pushes the repair is committed back; a pull request build is read-only.

## Privacy

No ads, no analytics, no account. Camera addresses and logins, API keys, events and invitation photos are stored on the tablet. CamDeck contacts the services you configure, including camera, weather, zmanim, network music and Immich sources, plus GitHub for update checks. The lighting rules talk only to the switches on your own network. If you use an AI feature, CamDeck sends the request to your chosen provider; an invitation scan sends the photo for processing. Backup files contain camera addresses and logins (but no keys or PIN), so keep them private.

## Data sources and licenses

- CamDeck is licensed under the GNU General Public License, version 3 (see `LICENSE`).
- Third-party libraries and data sources are listed in `NOTICE.md`.
- Zmanim from Chabad.org use the same unofficial service as the Chabad.org website; it may change without notice, and Hebcal is used automatically when it fails. Hebcal is the recommended source.
- AI-written facts and vorts can be wrong; check before relying on them.

## Contributing

See [AGENTS.md](AGENTS.md) for the source map, UI design decisions, and verification rules.
