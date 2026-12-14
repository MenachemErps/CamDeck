# Colors: the month calendar tile, and every colored part

Dec 14, after the owner's photos of the tablet: the day tiles in the month calendar looked wrong (dark teal holidays, bright blue Shabbos tiles) and the only controls were a color and a "Strength" slider, which the owner correctly said "isn't transparency". This page says what each control does, and where it is.

## Where

**Settings → Display → Colors.** One card per colored part, grouped:

| Group | Parts |
|---|---|
| Clock tile | Time and date · Hebrew date · Events |
| **Month calendar tile** | **Tile background · Holiday days · Shabbos days · Today** |
| Zmanim card | Card background · Time boxes · Next time |

Every card has the same controls, in this order:

1. **Color**: *Automatic* (the theme's color), nine colors, or a custom hex color.
2. **Transparency** (0% to 90%): how much of what is behind the part shows through. 0% is solid. It does not change the color. *(This was called Strength, and 100% strength is 0% transparency; a choice made before the rename still works, because it is saved the same way.)*
3. **Shade and text color** (opens under a button; it opens by itself for a part that already has a tuning):
   - **Brightness** (-50% to +50%): moves the color's lightness. Works on Automatic as well as on a chosen color.
   - **Saturation** (-100% to +100%): how colorful it is. -100% is gray, +100% doubles it. A gray has nothing to boost, so it stays gray.
   - **Text color**: *Automatic* (the app picks dark or light, whichever reads), *Light*, *Dark*, or *Custom* with a hex color.
4. **Reset this part**: back to Automatic, solid, untuned. **Reset all colors** at the bottom resets every part.

A sample under the controls shows the result.

## What the month tile's parts are

| Part | What it colors | Text color setting colors |
|---|---|---|
| **Tile background** | the whole calendar tile (Automatic: the theme's accent, like the Zmanim card) | the numbers on plain days, the month name, the weekday names |
| **Holiday days** | the tile behind a day with a holiday or Rosh Chodesh (days already past are drawn at 80% of it) | the numbers and Hebrew dates on those days |
| **Shabbos days** | the tile behind each Saturday (Automatic: a solid 22% shade of the text color) | the numbers and Hebrew dates on those days |
| **Today** | the tile behind today (Automatic: the theme's primary container) | today's Hebrew date; the date number sits in the round marker, which keeps its own colors |

The tile background's *transparency* lets the camera picture show through the whole tile; each day part's transparency lets the tile show through that day.

## How it works

- `TintSlot` (in `ui/ColorSettings.kt`) is the list of parts; the Colors page draws one `TintCard` for each, so a part added there gets all the controls.
- `blockColors(slot)` gives the fill and the text color: the chosen color or Automatic, shifted by brightness and saturation, made see-through by the transparency, with the text color chosen as above. **With nothing tuned it is exactly what it was before these settings existed.**
- The color and the transparency are saved in the extra settings (`tintColors`, `tintStrength`; the transparency as an opacity, 10 to 100). The brightness, saturation and text color are saved by `TintTweakPrefs` in the small settings cache under `tint_tweaks` (`TintTweak`, `TintTweakCodec`, `TintMath` in `ui/TintTweak.kt`, pure and unit tested). They are kept apart on purpose, so a problem there can never touch the settings document.
- **Backups:** because of that, brightness, saturation and text color are **not** in the settings backup or the copy-and-paste export; the colors and transparencies are. After a restore they start untuned. Moving them into the extra settings (so they are backed up) is possible later.
- The saved keys of the parts (`time`, `hebrew`, `event`, `calTile`, `calDays`, `calShabbos`, `calToday`, `zmanTile`, `zmanChips`, `zmanNext`) are never renamed or reused; `TintSlotTest` pins them.
- Reading is cheap and never throws; a damaged saved value means "nothing tuned".

## Limits

- Transparency stops at 90%: a part that is fully see-through is only its text.
- Shade settings change the color you see, so a *text color* of Automatic is recomputed from the result (dark text on a light tile, light on a dark one); choose Light, Dark or Custom to fix it.
- Past holiday days are drawn at 80% of their strength; there is no setting for that.
- Corner shape and outlines are not changeable (not asked for).

## Not verified on a device

The color math (brightness, saturation, the HSL round trip, the saved format) is unit tested. How it looks on the tablet was reasoned, not seen: check the Shabbos, holiday and today tiles on your blue tile, and a text color on each.
