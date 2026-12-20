# Calendar illustrations

The wide grid clock can display one monochrome illustration from the bundled 110-image library:
54 single portions, seven double portions, 12 holidays, 15 special dates, five seasons,
six family occasions, three Shabbos occasions and eight Chanukah night variants. The supplied
1440 x 600 transparent PNGs were resized to 480 x 200, whitened using the existing alpha
channel, and saved as lossless WebP with 32 alpha levels. The original archives are unchanged.

Settings > Clock & Hebrew date > Illustrations controls the feature, categories, size and opacity.
Weekly parsha is shown by default. Occasion artwork is off by default, including when upgrading
from earlier versions: enable it to allow holidays, special dates, seasons, Shabbos or family events
to replace the weekly illustration. Individual category preferences are retained when the master
option is off. Nitzavim, Nitzavim-Vayelech and Ha'azinu use the revised illustrations. The clock must be wide enough, dark enough, have its Hebrew date and parsha line enabled,
and have no update card in the way. Adaptive clock layout (on by default, switch off to restore the
old split) measures the chosen text sizes and controls first, then widens the blue card to fit artwork
on event days. The red card reserves its measured day/time and event text (at least 104 dp,
scaled for the event text and system font); short events release unused width for the illustration.
Artwork can use the full available clock height at its preserved 2.4:1 aspect ratio, including on event-free days. If there is no room for a meaningful illustration, the original split is used instead. It never
changes the tile height or camera size. One event has its day/time above the title, and multiple events
are compressed to short rows, as many as fit (at most four), with an accurate hidden count. Tapping
the red card opens the entire scrollable event list, including long titles and locations. The narrow
grid clock gets a tappable event summary; classic layout is unchanged.

The selector uses the displayed Hebrew day, including the existing rollover preference. Major
holidays are based on the local ICU Hebrew date and Israel/diaspora setting inferred from location.
Chanukah uses the clock's already-computed day number. Special Shabbos and parsha names come from
the existing Hebcal calendar data (Hebrew first, English aliases second); they work offline when
the relevant month is cached. When data is missing, no guessed reading is shown. Havdalah requires
a known Shabbos end time. Family occasions match common English event-title phrases for the current
civil day, subject to the same artwork space safeguards. Selichos uses the calendar
entry when available. Generic season images may override the weekly parsha only when enabled.

Preview or replace artwork lets the user select a subject, import a transparent PNG or WebP
(max 8 MB and 4096 pixels on each side), then restore the corresponding built-in. Imported images
are downsampled, saved atomically in private app storage, and always tinted white. Custom picture
files are not included in settings JSON backups; the switches are. No network, AI request, or
extra permission is needed to display an image.

The `ParshaArtworkSlot.request` still exposes the actual measured slot (pixels, density, dp,
aspect ratio), selected subject and date for future AI integration. Its prompt now distinguishes
a Torah portion from another occasion. The painter is independent of layout.

Tap the clock illustration to open a larger, full-opacity preview. It closes after 15 seconds,
or when tapped again, dismissed outside, or closed with Back. The preview does not publish a new AI slot size.
