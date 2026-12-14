# Material 3 on the music player, the Zmanim card, the photo view and Shabbos lighting

Dec 14. The owner likes the Material 3 style (m3.material.io) and wants it copied even where the device doesn't support it. The Settings list and pages were done first (`docs/settings.md`, `docs/settings-material.md`); this does four more screens.

## A correction first

An earlier message said the biggest gap was that 37 files use the old `Palette.*` colors "hard-wired". **That was wrong.** `Palette` (in `ui/Theme.kt`) is a compatibility layer that reads the active Material 3 color scheme (`Palette.Text` is `onSurface`, `Palette.Card` is `surfaceContainer`, and so on), so those files already follow the theme. The same message said the theme has no custom type scale or wallpaper colors; it has both (a type scale with a bolder title, and an option for wallpaper colors). The real differences are in how the screens are put together, which is what this changes.

## What was already Material 3

All four screens already used Material 3 components and color roles (tonal surfaces, `TabRow`, `FilledIconButton`, `FilterChip`, `Slider`, dialogs on a 28 dp shape). So the changes are about hierarchy, structure and the details that still looked older.

## What changed

### Zmanim card and page (`ui/ZmanimViews.kt`)
- Inside each chip the **name is a dimmer shade of the text color and the time is stronger** (title-medium weight, bold for the next one), as in a Material 3 list item. The sizes are still the ones the fit calculation works out and the letter spacing is zero, so the chips fit exactly as before.
- The chip corner is the theme's **medium shape** (it was a fixed 14 dp).
- The Zmanim settings page: the numbered titles ("1. Where the times come from" and so on) are **section titles outside the cards**, small and in the primary color, as on the other Settings pages (they were bold text inside the cards). The ▲ ▼ order buttons are **arrow icons**.

### Shabbos lighting (`ui/ShabbosLightingScreen.kt`)
- Each group is a **section title above a 24 dp rounded container**, the same as the Settings pages (`SectionHeader` and the 24 dp corner; it was a 20 dp card with the title inside).
- The hand-drawn pills are real **Material 3 filter chips** (the chosen one is filled with the secondary container and shows a check). The small -/+ nudge buttons use the same chip, never selected.
- "Keep the switches up to date" is the shared **switch row** (with the check in the thumb).
- Secondary buttons are **tonal** (they were outlined); the window closes with a **close icon**; the Test window is on the **high container** with the 28 dp corner of a Material 3 dialog; supporting text uses the body-medium role.
- The statuses (warning amber, good green) are unchanged: Material 3 has no warning color, so those stay the app's own.

### Photo card and viewer (`ui/ImmichViews.kt`)
- The **photo tile** had a hairline border and a 20 dp corner, the only home tile that looked different. It now has the **28 dp corner and no border**, like the clock, weather, zmanim and calendar tiles; its caption uses the title and body type roles.
- The viewer window is on the **high container** (the Material 3 dialog surface).
- In the photo settings, **Choose album** is a tonal button and the album list items have a 16 dp corner.

### Music player (`ui/MusicViews.kt`, `ui/MusicRows.kt`)
- The **list rows** (tracks, albums, artists, Up next) are Material 3 list items: the name in the body-large role and the line under it in the small variant role; the playing one on the secondary container with a 16 dp corner; the **menu is an icon** (it was a text glyph); the **chevron is an icon**; the **Play button on an album or artist row is a tonal icon button** (it was a text button on every row); the row that goes back has an arrow icon; section labels use the title-small role.
- The player: **previous and next are tonal icon buttons** around the filled play button; the **Shuffle, Repeat and Sleep timer chips show a check while on**; the title is the title-large role; **Bluetooth devices are rounded list items**; the music tile has the **28 dp corner** of the other tiles (the row ripple was clipped to 20 dp).

## What was not changed
- **The Library tab's own file** (`ui/MusicLibrary.kt`, 37 KB): its category chips (Home, Folders, Artists, Songs, Albums) and the Play album / Shuffle buttons are already Material 3 filter chips and buttons; the list rows it draws are the ones above.
- **The Zemer browser** (`ui/ZemerBrowse.kt`), **Up next** (`ui/MusicQueue.kt`), **the music Home grid** (`ui/MusicHome.kt`), **the smart lighting rules screen** (`ui/LightRulesScreen.kt`, the other lighting screen, which has its own cards), the CD ripper and the folder browser: not read in this pass and not edited. They share the rows above where they use them.
- Choices in Settings stay filter chips (many have long labels), and the wavy progress bar and shape morphing of Material 3 Expressive are not used.

## Not verified on a device
Built by CI only; the look was reasoned from Material 3's list, chip and dialog patterns and the Pixel Settings photo, not seen on the tablet. I could not open the live Material 3 site this session (the web search failed), so the patterns are from what I know of the spec. Things to look at first: the chips in a Zmanim card with six times (do they still fit one line), the Shabbos lighting window (the chip rows are taller than the old pills, so a long row of nudge buttons may wrap), an album row with the new play button, and the next / previous buttons in the player.
