# How Settings is organised

Settings is a list of **pages** on the left, a **search** above the list, and the chosen page on the right. A small line above the page says where you are (for example `Cameras → UniFi detections`).

**The list (Dec 14).** Every page is a **colored tile**, and every group of pages has its own color, so a group reads as a block of one color with a little space above it. There are **no group headings** (they were small grey labels with an icon). The page that is open is a stronger shade of its color with a solid border. The tiles are **plain rectangles with 8 dp corners**, like the other tiles of the app (they were pill-shaped at first), and the colors are **toned down**: the colors of the Colors page without purple, with 45% less saturation, as a light tint over the list (16%; 38% for the open page). The colors (`ui/SettingsTiles.kt`): Display blue, Cameras teal, Calendar & events green, Zmanim & weather amber, Media & AI orange, Always on pink, Device & maintenance slate. Search results use the same colors. A test (`SettingsTilesTest`) fails if a group is added without a color of its own.

Code: `ui/SettingsLayout.kt` (the groups and pages, the search index and the ranking; pure and unit tested in `SettingsSearchTest`), `ui/SettingsTiles.kt` (the group colors and the look of a tile) and `ui/SettingsScreen.kt` (the screen, and the pages that are small enough to live there).

## The pages

| Group (color) | Pages |
|---|---|
| **Display** (blue) | Screen layout · Clock & Hebrew date · Colors · Widgets |
| **Cameras** (teal) | Your cameras · **Detections** · UniFi detections · Movement detection on this tablet · Small second camera |
| **Calendar & events** (green) | Month calendar · Your events · Invitation scanner · Tablet calendar |
| **Zmanim & weather** (amber) | Zmanim · Weather · Location |
| **Media & AI** (orange) | Music · Photos · AI & API keys |
| **Always on** (pink) | Stay on screen · Pin & lock · Device owner |
| **Device & maintenance** (slate) | Updates · Backup · Diagnostics · Paused features · About |

Before this, there were 17 sections in 4 groups. What was cut out of the long ones, and where it went:

- **Cameras** used to show the camera list, UniFi detections, movement detection and the small second camera one under the other. Each of the last three has its own page now (the same card, unchanged).
- **Detections** (Dec 14) holds what the UniFi page and the movement page used to share or repeat: the strip's side, keep time, how many are shown and the close time (they were on the UniFi page, and repeated on the movement page only while UniFi was off), the "one visit" option (UniFi page only), and the new choice for the same moment seen by both. The UniFi page keeps the connection (console, key, status, certificate, camera links, People only); the movement page keeps the per-camera settings and *What moved*. See `docs/detection-settings.md`.
- **Calendar & events** used to be one long page: it is split into the month tile's options, your events, the invitation scanner and the tablet calendar (access, which calendar copies go to, sync).
- **Weather** used to hold the town search too. The town search is now on **Location** (the town also drives holidays, candle lighting, zmanim and the Shabbos music lock, not only the weather) **and is also shown at the end of the Weather page**, because several texts say "Settings → Weather" for choosing the town (see below). It is the same card and the same setting in both places.
- **Always on** used to hold the "stay in front" permissions, the PINs and the device-owner kiosk in one page; those are three pages now.
- Everything else (Screen layout, Clock, Colors, Widgets, Zmanim, Music, Photos, AI, Updates, Backup, Diagnostics, Paused features, About) is the same page as before, with the same content.

## The names are a contract

Many texts in the app tell people where something is: "Settings → Cameras → UniFi detections", "Settings → Always on → Pin & lock", "Settings → Calendar & events → Invitation scanner" and more (about 60 files mention a Settings path). The first name is a **group** and the second a **page**, so those texts stay true. **Before renaming a group or a page, or moving a setting to another page, search the app for the old path** and change every text that uses it, or keep the setting on the page the text names. `SettingsSearchTest` keeps the paths that are known today (and the page titles the texts use on their own).

With the group headings gone, **a group's name is only visible in the line above a page and under a search result**. Every path in those texts still resolves, because the page names are on the tiles and the group is the line above the page; a person following "Settings → Cameras → UniFi detections" finds the *UniFi detections* tile in the teal block.

Texts known to depend on a setting being on a page (check these if you move the setting):

| Text (file) | Says | So it must be on |
|---|---|---|
| "Pick your town in Settings → Weather" (`ui/Panels.kt`, the weather tile) | the town search | **Weather** (it is also on Location) |
| "Set your town in Settings → Weather…" (`lights/RuleSync.kt`, `lights/LightSync.kt`, `ui/LightRulesScreen.kt`, `ui/ShabbosLightingScreen.kt`) | the town search | **Weather** |
| "Settings → Cameras → Movement detection on this tablet" (README, `ui/MotionSettings.kt`) | the movement page | the page is titled exactly that |
| "Settings → Cameras → UniFi detections", "→ Small second camera" | those pages | the page titles |
| "Settings → Always on → Pin & lock" | PINs | the page title |

Older docs and the README may still say that the strip's settings (keep time, how many, close time, one visit) are under *UniFi detections*; they are on **Cameras → Detections** now. The live status and the connection are still on *UniFi detections*.

**Texts that name only a group.** A few say just "Settings → Always on" (`kiosk/KioskPolicy.kt`: *Display over other apps*; `ui/ZemerSettings.kt`: set a Settings PIN) or "Settings → Calendar & events" (`ui/Panels.kt`, the upcoming-events card: allow calendar access). Before Dec 14, tapping the group heading opened its first page. **The headings are gone, so there is nothing to tap:** the person looks for the pink block (Always on) or the green block (Calendar & events) and chooses the page. For the first of these that is *Stay on screen*, which is where *Display over other apps* is; for the PIN it is *Pin & lock* (the second tile of the pink block) and for calendar access *Tablet calendar* (the last of the green block). The search finds both by their words ("pin", "calendar access"). Naming the page in those three texts would be the tidy fix; they are in large files that were left alone.

## The search

The field at the top of the list. Type a word or two, and the list is replaced by what matches, each with the page it is on (colored like the page's group); tapping one opens the page and clears the search.

- It looks in `SettingsIndex`: every page by its name, and the settings people look for (by the words the screen shows, plus extra words such as "rtsp" for the stream address or "tapo" for the bring-me-back setting).
- **Every word typed must be found** in an entry. A word counts most when a word of the entry's label starts with it, then when it is anywhere in the label, then in the extra words or the name of the page or group. The best come first; equals stay in the order of the list (pages first). At most 14 are shown.
- It finds the **page**, not the exact row: a setting that isn't in the index is still on its page. It doesn't scroll to or highlight the setting.
- Capitals and punctuation don't matter. Nothing is searched until something is typed. Nothing is stored.
- The index is a hand-written list. A setting added later is found only once it is added to the list (see below). Settings in a page that I have not read in full (Music, Photos, Zmanim, Backup, Diagnostics) were indexed from their labels as listed in the README and the code I could see, so a few of their rows may be missing; the page names always work.

## Adding a setting or a page

- **A setting on an existing page:** put it in that page's composable, and add one `e(SettingsPage.X, "Label as shown", "extra words")` line to `SettingsIndex` so it can be found.
- **A new page:** add an entry to the `SettingsPage` enum (key, group, title; keep the keys unique and never reuse a key for something else, a saved key that isn't known falls back to Screen layout), put its composable in the `when (page)` in `SettingsScreen.kt` (the compiler refuses a `when` that misses a page), and add index entries. A group's pages must stay together in the enum.
- **A new group:** add a color to `SettingsTiles.GROUP_COLORS` (the test fails until there is one for every group), and keep the group's name in the pages' `group` text, since it is shown above the page.
- **Don't** put state in a page that another page needs; each page keeps its own.

## The month calendar's background

The month calendar tile now has the theme's accent as its background by default (the theme's secondary container, the same as the Zmanim card), instead of the plain grey surface. The text on it, the band behind the weekday names and the Shabbos days follow it, as they already did when a color was chosen. Change it, or get a neutral tile back (choose *Gray*), in **Display → Colors → Month calendar tile**. A color or strength you already chose is used as before. Holiday cells keep the theme's tertiary container, and the tile's own dialogs (the full calendar) are not re-colored. The colors of every part (transparency, shade, text color) are described in `docs/calendar-colors.md`.

**The buttons on the tile.** The previous / next month arrows and the scan button are "tonal" buttons, which take their background from the secondary container, the very color the tile now has by default, so right after the change they would have had no visible shape. Inside the tile the secondary container is a soft shade of the text color (`CalendarTint`), so the buttons are visible on the default and on any chosen color.

## What the reviews of this reorganisation found (after #219)

Read against the merged code; nothing was run on a tablet.

1. **Five texts still sent people to the wrong page for the town.** The weather tile ("Pick your town in Settings → Weather") and four lighting messages say "Settings → Weather", but the town search had moved to Location. Fixed by showing the town search on the Weather page too (not by editing those five large files).
2. **The tile's tonal buttons would have blended into the new background** (above). Fixed in `CalendarTint`.
3. **The movement page was titled "Movement detection"**, while the app and README say "Movement detection on this tablet". The page now has that name, and the search finds it, and "What moved", there.
4. **A group name was a dead end.** Texts that say "Settings → Always on" named a heading that did nothing when tapped; it was made tappable (#221). On Dec 14 the headings were removed at the owner's request (see "The list" above), so that is moot: the colored blocks replace them.

Checked and fine: every call site of the cards that moved (`MotionDetectionSettings`, `PipSettings`, `ProtectEventsSettings` have no other callers; the movement and small-camera cards start the UniFi settings they need themselves); the Settings entry point `SettingsScreen(activity, settings, onClose)` is unchanged; a saved page key that isn't known opens Screen layout; the dialogs of the calendar tile are outside `CalendarTint`; no other code uses the calendar tile's color slot.

Still open: the Settings pointer texts in `AGENTS.md` and the README describe the old structure in places (for example that a custom color is needed before the calendar tile is re-themed, which is no longer true for the calendar; and where the strip's settings are); the AGENTS.md note is to be corrected in the next docs pass.

## Not verified on a device

How the tiles look (the 16% and 38% tints over the list's color in the dark and the light theme, the text color on each, the amber and orange tiles in particular, and the toned-down colors) was reasoned from the colors, not seen. The numbers are in `ui/SettingsTiles.kt`: `FILL` (16%), `FILL_OPEN` (38%), `BORDER`, `BORDER_OPEN`, `SATURATION` (-45), `SHAPE` (8 dp), and the base colors in `GROUP_COLORS`.
