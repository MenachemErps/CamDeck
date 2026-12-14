# Code review, Dec 14: the eighth pass (the ten merges #218 to #227)

Continues `docs/code-review.md` (passes 1 to 6) and `docs/code-review-pass-7.md`. The owner asked for everything added over the last ten merges to be gone over for bugs and stability issues. A reading review: nothing here was run on a tablet; CI is the only machine check.

## What was covered

| Merge | What it was |
|---|---|
| #218 | Zemer: the library is read from Zemer only when due; a song that is starting is left alone |
| #219, #220 | Settings in 26 pages with a search; the month calendar on the theme's accent; the review of that |
| #221 | the seventh review pass (doorbell rule, detail log Share, group names) |
| #222 | month calendar day tiles; compact Settings search box |
| #223 | Transparency, Brightness, Saturation and Text color for every colored part |
| #224, #225 | Zemer: reads only at night, stuck-start messages; gentler queue trim |
| #226 | the Detections page; one picture when UniFi and the tablet see the same moment |
| #227 | colored page tiles in the Settings list |

**Read in full from `main` this pass:** the load path of `zemer/ZemerLibrary` (`loadSaved`), `ui/Theme.kt` (the shapes) and `ui/SettingsComponents.kt` (the shape of the cards).
**Re-checked by reasoning over the code as written (not fetched again):** every other file of the ten merges: `ZemerRemote`, `ZemerSyncPlan`, `ZemerQueueRuns`, `ColorSettings`, `TintTweak`, `TintTweakPrefs`, the day cell in `Panels`, `DetectionCrossMerge`, `MotionStrip`, `DetectionsSettings`, `ProtectSettings`, `MotionSettings`, `SettingsScreen`, `SettingsLayout`, `SettingsTiles`, `EventJudge`, `DebugLogSettings`. I wrote all of them, so this is a re-read of my own work, which is the weakest kind of review; the CI build and the unit tests are what back it.

## Found and fixed

1. **The first update that has the night-only rule would still have started a full read of Zemer by itself in the daytime** (`ZemerLibrary.loadSaved`). A list saved by a version before #218 has no record of which artists it was read for, and it came back with an empty key. `due()` treats a key that differs from the current approved artists as "the artists changed", which reads at any hour, so about 90 seconds after the first start of the new version a read of every album, every artist's folder and an online search per artist began: exactly the burst that was blamed for songs not starting, at the moment somebody is most likely to tap one. #224's night-only rule did not cover it, because "the artists changed" is allowed at any hour. A list saved by an older version is now taken as read for the current artists at its own saved time (`ZemerSyncPlan.restored`): it is an old list, refreshed at night, and a real change of artists still reads at once. Tests: `ZemerRestoredTest` (including a case that fails on the old behaviour).

## Done at the owner's request in the same pull request

The Settings list tiles are plain rectangles with 8 dp corners (they were pills: the `large` shape is 20 dp and the tile is 40 dp tall), the group colors are toned down (saturation -45%, a test checks the hue and lightness are kept) and the tint is lighter (16%; 38% for the open page; it was 22% and 60%). All of it is in `ui/SettingsTiles.kt`.

## Checked and fine (no change)

- **Settings**: every page of the enum has a branch in the `when` (the compiler refuses a missing one); an unknown saved page key opens Screen layout; each page keeps its own state; the search and the page list are pure and tested; the group colors are one per group (a test fails when a group is added without one).
- **Colors**: with nothing tuned `blockColors` gives exactly what it gave before; the saved keys are pinned by a test; the tunings are read through a counter that only changes on a click, so nothing writes state while drawing; a damaged saved value means nothing tuned.
- **One picture per moment**: a tile's UniFi detections are compared only when they are known to be that camera's; the order is UniFi's own visits, then UniFi against the tablet, then the cut to *Most shown*; with either source off the result is identical to before.
- **Zemer queue trim**: the ranges to remove are computed before any removal and removed highest first, so earlier removals can't move the later ones; the song playing is never removed; the trim does nothing until Zemer has described the song that was tapped.
- **Stuck-start messages**: the check only reads the player's state and sets a notice, runs on the main thread inside the existing wrapped checks, and ends itself; a notice that isn't its own text is never cleared by it.
- **Detection limits**: memory for UniFi pictures is bounded (48 MB, oldest first), the saved copy is bounded (120), restore stops at the memory limit.

## Noticed and left alone, and why

- **The saved detections are counted before the two sources are merged.** The strip applies the one-picture-per-moment rule when it draws, but what is saved is counted per camera ("Most shown" + 2 of each source). With both on and many duplicates, after a restart the strip can show fewer moments than "Most shown" until new ones arrive. Applying the rule to the saved copy too would change `DetectionStore` for a cosmetic gain.
- **The month grid asks for today's and Shabbos's colors for every cell** (about 80 small calls per redraw, once a minute and when the month changes). Each is a few arithmetic operations; not worth re-sending a 106 KB file.
- **Text color on a see-through calendar tile:** when the *tile* has transparency and a day part has a color of its own, the dark-or-light pick of the Automatic text color looks at the color without the tile's see-through, so on an unusual combination it may pick the other one. Choose Light or Dark for that part.
- **A read of Zemer that runs longer than 15 minutes is cancelled by the next 15-minute check** (`collectLatest`). Nothing is half-applied (the list is replaced only at the end), it is only wasteful, and a normal read takes a minute or two.
- **The shade and text-color settings are not in the settings backup** (known, said in the Colors page and in `docs/calendar-colors.md`). Colors and transparencies are.
- **A change to a color's shade made before the small settings cache is ready is ignored.** Only reachable in the first moments after the app starts.

## Not covered

Nothing was run on a tablet or against a UniFi console or the Zemer app. Not re-read in this pass: the files that were not part of the ten merges (see the earlier passes' "still not read" lists).
