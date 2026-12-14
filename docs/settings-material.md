# Settings pages in the Material 3 / Pixel style

Dec 14. The owner likes the look of Material 3 (m3.material.io) and wants it copied even where the device doesn't support it; the Settings **list** was already done in the style of the Pixel's Settings app (`docs/settings.md`). This finishes the job for the **pages** on the right, which used the older cards.

## What changed

All in `ui/SettingsComponents.kt`, the parts every Settings page is built from. Their names and parameters are unchanged, so no page needed an edit; only how they look.

| Part | Before | Now |
|---|---|---|
| Group of settings (`SettingsCard`) | a card with the theme's 20 dp corner on `surfaceContainer`, 18 dp padding | a **24 dp** rounded container (the same big corner as the page list, `SettingsLook.OUTER_DP`) on `surfaceContainerHigh`, 20 dp padding, no shadow |
| Section title (`SectionHeader`) | large title in the text color | **small title in the primary color**, as in a Material 3 list, with its line of explanation under it |
| Switch (`SwitchRow`) | a plain switch, 48 dp row | a Material 3 switch that **shows a check in its thumb while on**, 56 dp row |
| Slider (`SliderRow`) | the value as colored text | the value in a **small pill** (secondary container) |
| Status row (`CheckRow`) | 10 dp padding | 56 dp minimum height, same dot and button |
| Divider (`ThinDivider`) | full-strength outline | the same line at 60% so it doesn't cut a rounded block into pieces |

Not changed on purpose:
- **Choices** (`ChoiceRow`) stay as filter chips. Material 3 also offers segmented buttons for a few short choices, but many choices here have long labels ("Show only the latest") or many options (the keep time has seven), which don't fit a segmented row; filter chips are the Material 3 control for that.
- The page list on the left, the search pill and the line above each page (see `docs/settings.md`).

## What it depends on

The corner and the colors come from the theme (`surfaceContainerHigh`, `secondaryContainer`, `primary`, `outlineVariant`) and from `SettingsLook`, so a change to either follows everywhere. The check in the switch thumb is `Switch(thumbContent = ...)`, available in the Material 3 version the app already uses.

## Not verified on a device

Built by CI only; the look was reasoned from Material 3's list pattern and the Pixel photo, not seen on the tablet. Things to look at: a page with many cards (Cameras, Colors) for how the 24 dp corners sit with the chips and the color swatches inside; the switch's check on the light theme; the section titles in the primary color on both themes. If it is too much (a smaller corner, the old section title), the numbers are the `RoundedCornerShape(SettingsLook.OUTER_DP.dp)` in `SettingsCard` and the `titleMedium` / `primary` in `SectionHeader`.
