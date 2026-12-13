# CamDeck

CamDeck turns an Android tablet into an always-on wall display: one or more live security cameras, with the time, the Hebrew date, zmanim, weather and your calendar arranged around them. It's built for a tablet that stays plugged in on a wall or shelf and should never need touching.

## Features

**Home screen you arrange yourself.** Cameras, clock, weather, month calendar, upcoming events, zmanim, music, photos, the Shabbos lighting shortcut and Android widgets can be tiles. Tap the edit icon or press and hold an empty spot. Drag a tile to move it or drag its corner to resize it. Overlapping tiles move down if there's room; if a move would push another tile outside the saved grid, the layout stays unchanged. Use **Add**, **Undo**, **Tidy up**, or **Layouts** for presets (Classic, Camera focus, Balanced, Info wall, Camera only). Editing asks for the Settings PIN if you set one and saves and closes after inactivity. Switch back to the classic side panel under **Settings → Screen layout → Home screen grid**. Grid mode keeps your Classic placement and size preferences for when you switch back. In Grid mode the **Settings gear sits in the top-right corner of the screen**, over whichever tile is there, so the clock tile keeps its full width; it hides while you edit.

**Separate Shabbos & Yom Tov layout (optional).** **Settings → Appearance → Home screen** can give the home screen a second layout that is shown only during Shabbos and Yom Tov (the same window the music lock uses, with its margins shown in the hint). It starts as a copy of the weekday layout. While editing, a *Weekday / Shabbos & Yom Tov* switch above the toolbar chooses which one you are changing; **Reset Shabbos layout** starts it over. It is saved in backups.

**Cameras.** RTSP streams through libVLC (default) or Media3 ExoPlayer, chosen per camera. Optional username and password, a low-resolution sub-stream for the grid, hardware or software decoding. UniFi Protect `rtsps://…:7441/…?enableSrtp` links are played as plain `rtsp://…:7447/…` automatically. Several cameras tile; tap one to enlarge it. Pictures are decoded in full (no partial decoding of late frames, which smeared movement until the next keyframe) with a larger network buffer for big frames; if the tablet can't keep up, expect an occasional stutter instead of ghosting.

**Small second camera (optional).** **Settings → Cameras → Small second camera** shows another camera live in a corner of the main one, for example a side camera over the front door. Choose the corner, the size (15–45% of the main picture's width) and whether to use its low-res stream (on by default). Tap it to enlarge, tap again to shrink. It appears only when one camera fills the camera area, it has no sound, and any configured camera can be used, even one with *Show on display* off. It runs separately from the main camera, so if it fails it just shows a small "connecting" box and the main camera is not affected.

**UniFi detections (optional).** **Settings → Cameras → UniFi detections** puts a strip of recent UniFi Protect detections along the left or right side of the camera, newest on top, like Protect's timeline. You enter the console address and an API key; options are people only, side, how many to show, how long to keep them, which Protect camera belongs to which CamDeck camera, and a Test button. Each detection uses Protect's saved picture for that event when the console offers it, otherwise a live snapshot. Tap a thumbnail to see it larger; the big picture closes by itself after 30 seconds (**Close the big picture after**, 5 seconds to 5 minutes) or when you tap it. **Add cameras from Protect** lists the console's cameras and adds one for you: CamDeck asks the console for that camera's stream addresses (the sharp one for the big view, the light one for the grid, asking the console to make a stream if there isn't one) and links the new camera to its Protect camera, so its detections show on it. Off by default; when it's off CamDeck doesn't connect to Protect at all, and nothing in it can stop the video. Built, not tried against a real console yet.

**Movement detection on this tablet (optional).** For cameras that aren't UniFi Protect. **Settings → Cameras → Movement detection on this tablet** has a switch per camera, off by default; nothing is analysed until it is on. CamDeck takes a small copy (160 pixels wide) of the picture that is already on screen a few times a second, so there is no second stream and no second decoding. It learns what the scene normally looks like and reports when something changes: anywhere in the picture, inside up to four zones you draw, or across a line you draw (both ways, one way or the other). Lighting changes, such as lights going on or the camera switching to night mode, are ignored. Detections appear in the same strip as UniFi's, with a bigger picture of the moment. You can set the sensitivity (1–5), how often to check and the quiet time after a detection. It is built not to cause trouble: it has its own error handling, five errors in a row stop it for that camera (Settings says so), a picture the tablet won't hand over slows it to one check every 30 seconds, it slows itself down when a check is slow, and it waits while the app is in the background or the camera isn't live on screen. The zones and line are drawn on a picture the detector saves, so leave the camera on the display for a minute after switching it on. Not seen on a tablet yet: some tablets may refuse to hand over a hardware-decoded picture, and Settings then says "Can't read the picture". Details: [docs/motion.md](docs/motion.md).

**Honest LIVE status.** A camera only says LIVE while new pictures are reaching the screen. A frozen picture gets a red frame and a NOT LIVE banner with the time of the last real picture. Stalled streams reconnect with backoff (2 → 4 → 8 → 16 → 30 s), wait quietly while Wi-Fi is down, and switch to software decoding if the hardware decoder keeps freezing. If the picture falls well behind live, CamDeck reconnects to catch up; a camera's clock drifting against the tablet, or its timestamp wrapping around (which used to show as "89478 s behind live" every two minutes), no longer counts as delay.

**Clock and text sizing.** On the wide Grid clock the time stands on its own, then a thin divider, then a date column: the English date on top, the Hebrew date on its own line under it, and the parsha, holiday and Chanukah labels together on their own row below (wrapping from the left edge if they don't fit). The column shrinks as a whole on a short tile. The Fact, Vort and (if turned on) Kids buttons sit at the end of the block; Vort appears on Fridays, or any day in vort test mode. On a narrow tile the labels sit in a row under the time, starting at the left and wrapping. The tall clock tile keeps its own layout. Grid and Classic share the time, Hebrew date, event formatting, and the Fact/Vort shortcut. Choose Hebrew or English and roll the Hebrew date at shkiah, tzeis or midnight (with an optional ליל label). Under **Settings → Screen layout → Clock text**, turn on **Show individual clock text controls** to size the time, civil date, Hebrew date, parsha and holidays, upcoming events, and zmanim separately. The camera overlay uses the same settings for the time, Hebrew date, and event text it shows, and still omits seconds. The same settings screen has separate dashboard, settings, built-in Grid tile, and detail-view text sizes. Third-party widgets draw their own text.

**Colors.** **Settings → Colors** sets the color and strength of the colored parts of the home screen: the clock tile's blocks, the month calendar tile (its background and its holiday days) and the Zmanim card (its background, the box around each zman, and the next-time box). Pick one of nine presets or type a hex code; strength runs from 10 to 100%, and below 100% what is behind the block shows through. *Automatic* keeps the theme color. The text on a block switches between dark and light by how bright the result is, so it stays readable. The Zmanim colors apply to the Zmanim card, not to zmanim shown next to the clock or under the camera. The built-in palette uses blue, teal and slate and has no purple; wallpaper (dynamic) colors keep their own primary and secondary but get a teal third accent.

**Icons.** The Fact, Vort and invitation-scan buttons use three vector drawables (`ic_hebrew_calendar`, `ic_scroll_voice`, `ic_email`) with a pink-to-violet-to-cyan gradient. Recolor all three by editing `icon_c1`, `icon_c2` and `icon_c3` in `res/values/icon_colors.xml`.

**Zmanim.** From Hebcal (official, free, by location) or Chabad.org (by US ZIP code), with automatic fallback to the other source and a visible note when that happens. Each zman can sit next to the time, under the camera or in its own card, with English or Hebrew names. The next zman today is highlighted with a countdown. In the Zmanim card the times are laid out in a balanced grid that fills the card (four times make 2 × 2, five make 3 + 2, six make 3 + 3), centered, and the text shrinks as far as it must so that even the Shabbos times fit. The card only scrolls when nothing fits at the smallest size. Today plus the next seven days are kept on the tablet, and sunset/tzeis are also calculated offline so the Hebrew date still rolls over without internet.

*Candle lighting and Shabbos ends.* Candle lighting and "Shabbos ends" show all week in their own colored box. During the week "Shabbos ends" is the coming Shabbos only; a weekday Yom Tov's end ("Yom Tov ends") shows only while that Yom Tov is in progress. The box is highlighted for all of Shabbos or Yom Tov, from candle lighting to the end. **Settings → Zmanim → Shabbos ends, minutes after shkiah** sets the time to your custom: *Source* (what Hebcal or Chabad.org gives, the default) or 40, 42, 45, 50, 60 or 72 minutes. This changes the time shown; the music lock and the lighting still use their own times.

**Weather.** US National Weather Service (default, free), Google Weather (needs your own key) or Open-Meteo. The tile and full forecast use drawn condition icons; a clear night shows a moon, decided by the real sunrise and sunset for your location (the Weather Service's own day/night flag follows fixed 6-to-6 periods). The tile measures itself and shows the most it can without cutting anything off: the temperature header with Feels, Rain (only when it is worth showing), Sunrise and Sunset chips, then a compact Hourly band, then a Daily band under it. When the tile is short, the bands lose their titles, then the chips fold into the header, then the Daily band is dropped. If the chips are too wide for the tile, the least important ones are left out (Rain, then Sunrise, then Feels) rather than scrolled.

The full forecast opens from the tile. Its first page has the banner (condition, high and low, rain in the next 12 hours), a sideways-scrolling hourly forecast, and one row of iOS-style boxes: Sunrise/Sunset with the sun's arc and the length of daylight (after sunset it shows tomorrow's sunrise), Moon (a drawn moon, % lit, days to the next full and new moon, worked out on the tablet), Feels like, Precipitation, Humidity with dew point, UV with a scale bar, and Wind with gusts. The boxes share the width when they fit and scroll sideways when they don't. **Tap any day** in the daily forecast for that day's view: a temperature graph, chance-of-rain bars, the day's figures and an hour-by-hour strip with sunrise and sunset between the hours. The **View** button chooses graphs, the hourly list or both, and the size of the detail boxes (Small, Medium, Large). Hourly data reaches as far as the source gives: about 10 days from Open-Meteo, about 7 from the Weather Service and 24 hours from Google. Pressure, visibility, wind direction and moonrise aren't shown because not every source has them.

**Calendar and events.** A month card with Hebrew dates and holidays, drawn with filled tonal cells (today, holidays and Shabbos get their own fill) and a weekday band, plus a full calendar with labeled month navigation and a selected-day schedule that sits below the grid on narrow screens. Events come from the tablet's calendars and from CamDeck's own event list, which can be synced to a tablet calendar without displaying a second copy in CamDeck. The event editor puts the invitation photo above the form on narrow screens, and its date and time pickers follow the app theme.

**Invitation scanner (optional).** Photograph an invitation and an AI model of your choice (OpenAI, Google Gemini, Anthropic or OpenRouter, with your own API key) fills in the event. Hebrew dates are converted on the tablet, not by the AI, and nothing is saved until you review it. With **Settings → Calendar & events → Titles: family names only** on (the default), the title shows just the two sides' family names, groom's side first: `חתונה: כהן - לוי` or `Wedding: Cohen - Levi` (one name when both sides share it, or for a bar mitzvah or bris). The full names go in the event's notes. When no family name is printed, the AI's own title is used; turn the switch off to always use it.

*Test: English reader on the tablet.* **Settings → Calendar & events → Invitation scanner → Test: English reader on the tablet (Aa)** (off by default) adds an **Aa** button to the scan screen. When it's lit, the next photo is read on the tablet with Google ML Kit instead of the AI: no API key, no scan limit, nothing sent anywhere. It reads English only (not Hebrew) and picks out the fields with simple rules, so check everything before saving.

**Fact of the day, Friday vort and kids' facts (optional).** Using the same AI key: an interesting fact about the Hebrew date, and on Fridays a short vort on the parsha. Limited to two requests of each per day; answers are saved. **Settings → Zmanim** can also turn on a **Kids** button (off by default): a short fact for children of about 5 to 12 in a frum home (a Chumash or Midrash story, a mitzvah or bracha, the Yom Tov, the Aleph-Beis or a wonder of Hashem's world), with sources for Torah content and a question to ask the children at the end. It is told to leave out evolution and the age of the world, other religions, pop culture and anything scary or immodest. Up to five a day.

**Shabbos lighting (testing).** CamDeck can run your lights from rules you make yourself, like the Smart Actions in the Kasa / Tapo apps: "turn the dining room on at candle lighting, off 2 hours after shkiah, on Shabbos and Yom Tov", with times by the clock or by zmanim, on chosen days or a date you pick, and an optional brightness. It works with Kasa switches that answer on the local network (port 9999, such as the HS220 dimmer), added under **Switches** (Find switches, Add by IP, or your own subnet). CamDeck writes the next seven days onto each switch as its own schedule, plus weekly backup rules, and reads them back to check, so the lights still switch if the tablet or the internet is off. Nothing is written to a switch from an hour before candle lighting until Shabbos / Yom Tov ends. An order due within about 90 seconds of a sync is carried out by CamDeck itself instead. Brightness is set while the light is off, so it comes on at the right level. CamDeck only touches rules it made (named `camdeck:`); a schedule from another app at the same minute is reported, not removed. The rules screen shows a 3-week preview and, per switch, a Test dialog and what went wrong (for example a switch clock that is off, or a time the switch refused). Kasa-account and Tapo switches keep the older setup, which opens in a rounded window like the others, sets times with a clock picker (AM/PM) plus ±5 / ±15 minute nudges, and warns about any time within 30 minutes of midnight so you can check it falls on the day you meant. This has not yet run against a real switch; details in [docs/lights.md](docs/lights.md).

**Lighting PIN.** The **Set Shabbos lighting** tile has its own PIN, separate from the Settings PIN and the Zemer PIN: **Settings → Always on → Pin & lock → Lighting PIN**. Until you set one, the tile keeps asking for the Settings PIN, so nothing stops working after an update; once you set one, the Settings PIN no longer opens the lights. Only a scrambled copy of it is kept, and five wrong tries lock the keypad for 30 seconds, then for longer. The lighting code keeps its own PIN logic and storage, apart from the music and settings code. Details: [docs/pins.md](docs/pins.md).

**Music and photos.** The music browser highlights the current folder and has labeled navigation. The photo tile shows pictures from your Immich server in one of two ways (**Settings → Photos → Which photos**):

- *Immich's memories (default):* Immich's own "on this day" pictures, chosen by English date.
- *Same Hebrew date in earlier years:* CamDeck works out, offline, the English date of today's Hebrew date in each earlier Hebrew year and asks Immich only for the pictures taken that day (a Hebrew day runs from the evening before, following your "moves to the next day" setting). The pictures change at midnight, not at shkiah. It asks once per day, one small question per year, and each picture is labeled with its Hebrew date and "N years ago". This mode needs an Immich API key that also has the `asset.read` permission; the Test button tells you if it doesn't. Details: [docs/photos-by-hebrew-date.md](docs/photos-by-hebrew-date.md).

Keeping pictures off the dashboard (for example swimming or bath-time pictures that are for the family only). Nothing here changes anything in Immich:

- **Hide** in the picture viewer removes that picture from the dashboard for good (it asks first). **Settings → Photos → Hidden pictures** shows the count and can show them all again.
- **Private album:** choose one Immich album (for example "Not on dashboard") whose pictures are never shown. CamDeck reads it before every list update (the key needs `album.read`). Until it has been read once, no photos are shown at all; if it is later deleted, the last known list keeps those pictures off and Settings says what to do.
- **Photo check** (off by default) labels each thumbnail on the tablet with Google ML Kit and keeps off pictures it recognises as swimwear, bathing, bathrooms, wetsuits or underwater at or above a "how sure" level (40–90%). A picture that can't be checked isn't shown. Nothing is sent anywhere. It is a safety net, not a guarantee: use Hide or the private album for anything it misses. It adds about 5.7 MB to the app.
- Pictures Immich itself marks as hidden or locked are not shown.

Small thumbnails are saved as soon as the list is built. Between **2:00 and 5:59 AM** the card also downloads the full-size picture of every photo in the list, one at a time and only while the cameras are settled, so the slideshow and viewer open instantly in the morning. Pictures that are not in the current list are deleted as soon as the list changes, so the tablet holds about one day of pictures (never more than 300 MB). The overnight download runs while the Photos card is on the home screen; Refresh now in Settings does it immediately. The viewer has a wrapping toolbar and its own text size. Set the tile's size in **Edit home screen** in Grid mode, or use the applicable Classic card controls.

**Zemer (optional).** CamDeck can be a remote control for the Zemer app on the same tablet. The songs of the artists you approve show up in the music browser under Folders (Zemer → artist → album), Artists and Albums with no PIN, and play through Zemer; everything else in Zemer needs the Zemer PIN. An album plays as that album: once Zemer has built its queue, songs from other albums are removed from it, and songs Zemer adds later are removed too. Play all moves from album to album (Next on an album's last song starts the next album, and an album whose remaining song isn't approved is skipped), and Repeat All loops the whole list of albums. Zemer gives an album for a song only when it builds the queue to play it, so CamDeck reads those albums while Zemer is idle (each artist or search at most every 12 hours) and remembers album names on the tablet. During Shabbos and Yom Tov the music lock applies to Zemer too. Details: [docs/zemer-albums.md](docs/zemer-albums.md).

**CD ripper (on hold).** The code to rip a CD from a USB drive to a network share is in the app, but it isn't being used or worked on right now.

**Appearance and widgets.** Choose Light, Dark or System appearance. Text uses the system sans-serif with bolder titles and a little extra spacing on small text. The settings PIN keypad uses the active theme and can scroll when space is tight. CamDeck reports measured widget dimensions to Android on resize and reattach; whether a widget changes its layout is up to its provider.

**About and feedback.** **Settings → About** says what CamDeck is, shows the version, and has a **Send feedback** button that opens your email app already addressed, with the version and tablet model filled in (**Copy email address** if there is no email app). It also lists what CamDeck is built on and what it contacts.

**Built to stay on screen.** Can be the Home app, starts on boot, runs a foreground keep-alive service, relaunches after a crash (with back-off, and a safe mode that skips Android widgets if it keeps crashing; safe mode ends by itself after 24 hours without a crash, or from its banner), dims at night, and locks Settings behind a PIN (the lights have their own). Optional device-owner kiosk mode. Anyone who opens another app (Tapo, a browser) is brought back to CamDeck after the "Come back after" time in Settings. That is on purpose, because nobody should have to find the way back. A 15-minute backup alarm does the same, using the same rules, and never closes CamDeck's own permission pop-ups. Because it runs for days at a time, CamDeck avoids redrawing anything more often than it changes (for example the LIVE dot blinks once a second rather than animating every frame) and keeps network work off the thread that draws the screen.

**Backups.** Settings and events are saved automatically to `Download/CamDeck/` on the tablet (the newest backup of each of the last seven days is kept) and can be restored from Settings → Backup. API keys, tokens and the Settings PIN are never included. Restoring keeps the tablet's current PIN and update settings, so an old or edited backup can't change them. The UniFi detection settings, the movement-detection settings and the small-camera setting are kept in their own files and are not part of the backup. API keys have their own backup file (see **Saved keys**).

**Saved keys.** API keys (the AI keys, the Google weather key, the update token and the UniFi Protect key) and camera passwords are saved locked with the tablet's key store (Android Keystore), so a copy of the settings file is useless without the tablet. Keys you already have are locked the first time the new version starts; you don't enter them again. The lock is tied to this app on this tablet, so a reinstall or a new tablet can't open them (a restore from Google's cloud backup brings back only the locked text). **Settings → Backup → API key backup** saves the keys in one file locked with a passphrase you choose (CamDeck can't recover a forgotten one) and restores them from it. A key that can't be unlocked is kept, not erased, so a hiccup right after a boot can't destroy it; the next start opens it, and **Forget them** drops it for good. The Kasa, CD ripper, music share and Immich logins keep their own locks and aren't in the key backup file yet. Details: [docs/secrets.md](docs/secrets.md).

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

These broadcasts are only accepted from the adb shell. (A forgotten lighting PIN is simply set again in Settings, which is behind the Settings PIN.)

## Updates

Settings → **Updates** checks this repository's Releases and installs newer APKs (Android shows a confirmation unless CamDeck is device owner). You can point it at your own fork. Android only accepts an update signed with the same key as the installed app. Before you install, a **What's new** list shows the changes in that release (the first 8, with Show all).

Every merge to `main` that builds publishes a new release (`v1.0.<build number>`), so the newest one is always the one to install. See the Releases page for the list. Most recent changes (from the lighting rules to the weather pages, the small camera, the UniFi strip, movement detection, the lighting PIN and the locked keys) have not been checked on the tablet yet; the checklist is in [docs/tablet-ui-acceptance.md](docs/tablet-ui-acceptance.md), and the plan for what comes next is in [docs/ROADMAP.md](docs/ROADMAP.md).

## Building

GitHub Actions runs the release unit tests and builds the APK on pushes to `main`, `material3` and `redesign/**`, and on pull requests into `main` (`.github/workflows/android.yml`). A pull request from a `redesign/**` branch is not built a second time: its push build is the check. Only `main` publishes a release, with release notes listing the change titles since the previous release; the other branches upload an artifact. A failing build opens (or adds a comment to) one issue called "Build failing", and the next passing build on `main` closes it. To publish signed releases, add three repository secrets:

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

Locally: JDK 17, Android SDK 36 and Gradle 8.14.3, then `gradle :app:testReleaseUnitTest :app:assembleRelease` (set `CAMDECK_KEYSTORE`, `CAMDECK_STORE_PASSWORD` and `CAMDECK_KEY_PASSWORD` to sign).

`scripts/restore-urls.py` repairs web addresses that some AI upload tools replace with a placeholder: in a few named XML and Kotlin files, and in the namespace lines of every XML file under `res/`, so a new drawable or layout needs no list entry. It's harmless when nothing needs fixing, and it fails the build if a placeholder is left anywhere else. On branch pushes the repair is committed back; a pull request build is read-only.

## Privacy

No ads, no analytics, no account. Camera addresses and logins, API keys, events and invitation photos are stored on the tablet; API keys and camera passwords are saved locked with the tablet's key store. CamDeck contacts the services you configure, including camera, weather, zmanim, network music, Immich and UniFi Protect sources, plus GitHub for update checks. The lighting rules talk only to the switches on your own network. If you use an AI feature, CamDeck sends the request to your chosen provider; an invitation scan sends the photo for processing. The on-tablet features (Photo check, the English invitation reader and movement detection) send nothing. Backup files contain camera addresses and logins (but no keys or PIN), so keep them private. A key backup file is locked with your passphrase.

## Data sources and licenses

- CamDeck is licensed under the GNU General Public License, version 3 (see `LICENSE`).
- Third-party libraries and data sources are listed in `NOTICE.md`.
- Zmanim from Chabad.org use the same unofficial service as the Chabad.org website; it may change without notice, and Hebcal is used automatically when it fails. Hebcal is the recommended source.
- AI-written facts, kids' facts and vorts can be wrong; check before relying on them.

## Contributing

See [AGENTS.md](AGENTS.md) for the source map, UI design decisions, and verification rules.
