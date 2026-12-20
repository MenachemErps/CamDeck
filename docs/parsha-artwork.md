# Calendar illustrations

The wide grid clock can display one monochrome illustration from the bundled 110-image library:
54 single portions, seven double portions, 12 holidays, 15 special dates, five seasons,
six family occasions, three Shabbos occasions and eight Chanukah night variants. The supplied
1440 x 600 transparent PNGs were resized to 480 x 200, whitened using the existing alpha
channel, and saved as lossless WebP with 32 alpha levels. The original archives are unchanged.

Settings > Clock & Hebrew date > Illustrations controls the feature, categories, size and opacity.
Weekly portions, holidays and special dates are on by default; seasons, Shabbos and family events
are opt-in. The clock must be wide enough, dark enough, have its Hebrew date and parsha line enabled,
and have no event or update card in the way. No change to the classic or narrow clock.

The selector uses the displayed Hebrew day, including the existing rollover preference. Major
holidays are based on the local ICU Hebrew date and Israel/diaspora setting inferred from location.
Chanukah uses the clock's already-computed day number. Special Shabbos and parsha names come from
the existing Hebcal calendar data (Hebrew first, English aliases second); they work offline when
the relevant month is cached. When data is missing, no guessed reading is shown. Havdalah requires
a known Shabbos end time. Family occasions match common English event-title phrases for the current
civil day, and are shown only if the event card does not occupy the clock. Selichos uses the calendar
entry when available. Generic season images may override the weekly parsha only when enabled.

Preview or replace artwork lets the user select a subject, import a transparent PNG or WebP
(max 8 MB and 4096 pixels on each side), then restore the corresponding built-in. Imported images
are downsampled, saved atomically in private app storage, and always tinted white. Custom picture
files are not included in settings JSON backups; the switches are. No network, AI request, or
extra permission is needed to display an image.

The `ParshaArtworkSlot.request` still exposes the actual measured slot (pixels, density, dp,
aspect ratio), selected subject and date for future AI integration. Its prompt now distinguishes
a Torah portion from another occasion. The painter is independent of layout.
