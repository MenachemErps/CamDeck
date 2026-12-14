# The month calendar's colors, and the Settings search box

Dec 14, after the owner's photos of the tablet: the day tiles in the month calendar were too transparent with no setting to change them, and the Settings search box was too big.

## What each part of the month tile is, and where it is set

**Settings → Display → Colors → Month calendar tile.** Each part has *Automatic* (the theme's color), nine colors, a custom hex color, and **Strength** (100% = solid; lower lets what is behind it show through), with a sample.

| Part | Setting | Default (Automatic) |
|---|---|---|
| The tile's background | *Tile background* (`TintSlot.CAL_TILE`) | the theme's secondary container, like the Zmanim card |
| Days with a holiday or Rosh Chodesh | *Holiday days* (`CAL_DAYS`) | the theme's tertiary container; **days already past are drawn at 80%** of that |
| Each Saturday | *Shabbos days* (`CAL_SHABBOS`, **new**) | the text color at 22% over the tile, as one solid color |
| Today | *Today* (`CAL_TODAY`, **new**) | the theme's primary container |

The weekday band (S M T W ...) is a soft 10% shade of the text color and has no setting of its own.

## What was wrong

In `DayCell` (`ui/Panels.kt`):

- a holiday day that was already past was drawn at **55%** of its color. On the old grey tile that looked like a dark teal; on the theme's accent (blue) it looked washed out. Now **80%**;
- the Shabbos tile was the tile's **surfaceContainerHigh**, which inside the tile is a **10%** shade of the text color, nearly invisible on a blue tile, and it had no setting. Now it is a solid shade at 22% and can be given a color and a strength;
- today's tile had no setting either.

The saved colors of an earlier version are used as they were: the keys `calTile` and `calDays` are unchanged, and the two new parts start on Automatic. `TintSlotTest` pins the keys that are saved (a key must never be renamed or reused: a saved choice would land on another part).

## How it works

- `TintSlot` (in `ui/ColorSettings.kt`) is the list of colorable parts; the Colors page draws one card for each, grouped, so the new parts appear there without a new screen.
- `blockColors(slot)` gives the fill and the text color: the chosen color or the slot's Automatic, at the chosen strength, with dark or light text picked by how bright the result is.
- Inside the month tile, `CalendarTint` re-themes the tile; `DayCell` asks for today's and Shabbos's colors itself, and holidays come through the tile's scheme as before (the holiday color replaces the tertiary container when one is chosen).
- A tile can look more transparent than its number says if the **tile background** itself has a strength below 100% (the camera picture then shows through the whole tile). That is the *Tile background* strength, not the day tiles'.

## The Settings search box

`ui/SettingsScreen.kt`, `SettingsSearchField`: a rounded field, **40 dp tall**, with a small search icon, the one-line hint "Search settings" and a clear button once something is typed. Before, it was the standard outlined text field, which is at least 56 dp tall and has a floating label; in the 174 dp list the label wrapped onto two lines, so the box was big and the text small inside it. How the search works is unchanged (`docs/settings.md`).

## Not verified on a device

Built and unit-tested only for the part that can be tested (the saved keys); the look of the tiles was reasoned from the colors, not seen. Things to look at: the Shabbos tiles on your blue tile, today's tile against the accent, the past holiday days, and the search box in the narrow list with the keyboard open. If a default is still too faint, the numbers are in `TintSlot.auto` (22% for Shabbos) and `PAST_HOLIDAY_FADE` (80%) in `ui/Panels.kt`.
