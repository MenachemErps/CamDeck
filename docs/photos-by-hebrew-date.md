# Photos by Hebrew date

Settings > Photos > Which photos > "Same Hebrew date in earlier years".

## Who decides which photos

- **Immich's memories (default).** Immich builds its "on this day" memories by English date. CamDeck only asks for them and shows what comes back.
- **Hebrew-date mode.** CamDeck decides which days. Immich only answers "what was taken between these two times?".

## How the days are found

1. Today's Hebrew date comes from the same place as the clock, so it follows the "Moves to the next day" setting (after shkiah it is already tomorrow's date).
2. For each of the last N Hebrew years, the civil date of that Hebrew date is computed offline with Android's ICU Hebrew calendar. No library and no network.
3. Adar I only exists in leap years, so it falls back to Adar in a plain year. Adar (plain year) becomes Adar II in a leap year. A date that does not exist that year (30 Cheshvan, 30 Kislev) is skipped for that year.
4. A Hebrew day starts the evening before, so the window sent to Immich runs from the previous evening's shkiah (or tzeis, or midnight, per the same setting) to this evening's. A simcha at night lands on the right Hebrew day. With no location set it uses 6 PM.

## What is sent to Immich

One `POST /api/search/metadata` per earlier year with only `takenAfter`, `takenBefore`, `withExif`, `order` and `size` (100), plus one search a week for the oldest picture's year, so years before it are never asked about. Then the thumbnails of the chosen pictures.

- The list is refreshed when the Hebrew date changes (once a day), after 24 hours, or when settings change. A 150 ms pause separates the questions.
- With the default 25 years that is at most about 25 small queries a day, fewer once the oldest-picture year is known.
- At most "Most pictures from one year" (default 6) are kept per year, spread evenly across the day; the whole list is capped at 80, taking a fair share from every year.
- Trashed, hidden, locked and archived pictures are skipped.

## Permissions

The search call needs the API key to have `asset.read` in addition to `memory.read` and `asset.view`. The Test button says so if it is missing. `asset.read` lets the key read library metadata, so keep the key to those three permissions. CamDeck still only displays pictures from the list it just built.

## Not verified

The request and response shapes follow Immich's documented search API but were not run against a live server from the build. Use Settings > Photos > Test, then Refresh now, and check Diagnostics for the line "Hebrew date ... asked Immich about N days".

# Clock tile colors and the Hebrew date block

Settings > Colors sets the color and strength of the three blocks on the clock tile (time and date, Hebrew date, events). "Automatic" keeps the theme color. Strength below 100% lets the tile behind show through, and the text color switches between dark and light by how bright the result is. With the date in Hebrew letters, the date and the parsha / holiday line are aligned to the right edge of the Hebrew date block.
