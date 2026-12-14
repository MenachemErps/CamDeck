# How Settings is organised

Settings is a list of **pages** on the left, in **groups**, a **search** above the list, and the chosen page on the right. A small line above the page says where you are (for example `Cameras → UniFi detections`).

Code: `ui/SettingsLayout.kt` (the groups and pages, the search index and the ranking; pure and unit tested in `SettingsSearchTest`) and `ui/SettingsScreen.kt` (the screen, and the pages that are small enough to live there).

## The pages

| Group | Pages |
|---|---|
| **Display** | Screen layout · Clock & Hebrew date · Colors · Widgets |
| **Cameras** | Your cameras · UniFi detections · Movement detection · Small second camera |
| **Calendar & events** | Month calendar · Your events · Invitation scanner · Tablet calendar |
| **Zmanim & weather** | Zmanim · Weather · Location |
| **Media & AI** | Music · Photos · AI & API keys |
| **Always on** | Stay on screen · Pin & lock · Device owner |
| **Device & maintenance** | Updates · Backup · Diagnostics · Paused features · About |

Before this, there were 17 sections in 4 groups. What was cut out of the long ones, and where it went:

- **Cameras** used to show the camera list, UniFi detections, movement detection and the small second camera one under the other. Each of the last three has its own page now (the same card, unchanged).
- **Calendar & events** used to be one long page: it is split into the month tile's options, your events, the invitation scanner and the tablet calendar (access, which calendar copies go to, sync).
- **Weather** used to hold the town search too; the town is on **Location** (it is also used for the holidays, candle lighting, zmanim and the Shabbos music lock, not only the weather).
- **Always on** used to hold the "stay in front" permissions, the PINs and the device-owner kiosk in one page; those are three pages now.
- Everything else (Screen layout, Clock, Colors, Widgets, Zmanim, Music, Photos, AI, Updates, Backup, Diagnostics, Paused features, About) is the same page as before, with the same content.

## The names are a contract

Many texts in the app tell people where something is: "Settings → Cameras → UniFi detections", "Settings → Always on → Pin & lock", "Settings → Calendar & events → Invitation scanner" and more (about 60 files mention a Settings path). The first name is a **group** and the second a **page**, so those texts stay true. **Before renaming a group or a page, search the app for the old path** and change every text that uses it. `SettingsSearchTest` keeps the paths that are known today (and the page titles the texts use on their own).

## The search

The field at the top of the list. Type a word or two, and the list is replaced by what matches, each with the page it is on; tapping one opens the page and clears the search.

- It looks in `SettingsIndex`: every page by its name, and the settings people look for (by the words the screen shows, plus extra words such as "rtsp" for the stream address or "tapo" for the bring-me-back setting).
- **Every word typed must be found** in an entry. A word counts most when a word of the entry's label starts with it, then when it is anywhere in the label, then in the extra words or the name of the page or group. The best come first; equals stay in the order of the list (pages first). At most 14 are shown.
- It finds the **page**, not the exact row: a setting that isn't in the index is still on its page. It doesn't scroll to or highlight the setting.
- Capitals and punctuation don't matter. Nothing is searched until something is typed. Nothing is stored.
- The index is a hand-written list. A setting added later is found only once it is added to the list (see below). Settings in a page that I have not read in full (Music, Photos, Zmanim, Backup, Diagnostics) were indexed from their labels as listed in the README and the code I could see, so a few of their rows may be missing; the page names always work.

## Adding a setting or a page

- **A setting on an existing page:** put it in that page's composable, and add one `e(SettingsPage.X, "Label as shown", "extra words")` line to `SettingsIndex` so it can be found.
- **A new page:** add an entry to the `SettingsPage` enum (key, group, title; keep the keys unique and never reuse a key for something else, a saved key that isn't known falls back to Screen layout), put its composable in the `when (page)` in `SettingsScreen.kt` (the compiler refuses a `when` that misses a page), and add index entries. A group's pages must stay together in the enum.
- **Don't** put state in a page that another page needs; each page keeps its own.

## The month calendar's background

The month calendar tile now has the theme's accent as its background by default (the theme's secondary container, the same as the Zmanim card), instead of the plain grey surface. The text on it, the band behind the weekday names and the Shabbos days follow it, as they already did when a color was chosen. Change it, or get a neutral tile back (choose *Gray*), in **Display → Colors → Month calendar tile**. A color or strength you already chose is used as before. Holiday cells keep the theme's tertiary container, and the tile's own dialogs (the full calendar) are not re-colored.

Not seen on a tablet: how the accent looks in both themes with the holiday and today cells on it. If the contrast is poor in one theme, the place to adjust is `TintSlot.auto` for `CAL_TILE` in `ui/ColorSettings.kt`.
