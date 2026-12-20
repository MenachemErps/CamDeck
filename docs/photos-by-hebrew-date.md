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

## How wide the search is (Settings > Photos > Pictures from)

Three choices, for when the day itself has few pictures:

- **That day only.** Just the Hebrew date in each earlier year, as described above.
- **That day, or the week if few (the default).** CamDeck asks about the day in each earlier year first. If fewer than a number you choose (default 8, from 1 to 30) would be shown, it asks again for the **week around the date** and uses that instead. If the day gives enough, nothing more is asked.
- **The week around that day.** Always the week. The day-only questions are skipped.

The week is the date and the **3 days on each side** of it (seven days) in each earlier year. Each picture is shown with its **own** Hebrew date and how many Hebrew years ago it was, not the date being looked for, so a picture from two days later says so.

When the week is used because the day was short, the date's own day still comes first: its pictures are taken before any from the neighbouring days, and the rest of the room ("Most pictures from one year") is filled from the other days, spread evenly. With "always the week" the pictures are spread evenly across the whole week.

The decision is made once for the whole list, from the number of pictures the days would show in all (after the "Most pictures from one year" limit), not year by year. If the week is on and still gives nothing, the card says nothing was taken on this date or the days around it.

## What is sent to Immich

One `POST /api/search/metadata` per earlier year with only `takenAfter`, `takenBefore`, `withExif`, `order` and `size`, plus one search a week for the oldest picture's year, so years before it are never asked about. Then the thumbnails of the chosen pictures.

- A day question asks for at most 100 pictures. A week question asks for at most 200, in **one** question per year: the seven Hebrew days follow each other, so their windows join up, and the pictures are sorted into their days on the tablet. A week is never asked as seven questions.
- The list is refreshed when the Hebrew date changes (once a day), after 24 hours, or when settings change. A 150 ms pause separates the day questions and 250 ms the week questions.
- Questions per refresh: with the default 25 years, at most about 25 for "day only" or "always the week", and at most about 50 for the fallback, and only on a day that came up short. Fewer once the oldest-picture year is known.
- Only one year's answer is held in memory at a time, and only the chosen pictures are kept from it.
- Changing these settings (or "Look back" or "Most pictures from one year") does not ask anything while a slider is moving: the list is updated once, about a second and a half after the last change.
- At most "Most pictures from one year" (default 6) are kept per year; the whole list is capped at 80, taking a fair share from every year.
- Trashed, hidden, locked and archived pictures are skipped.

If a week is cut off at 200 pictures (a very busy week), the later days are under-represented, because the answer is oldest first. The same is true of a day cut off at 100.

## Overnight preload and cleanup

- When a list is built, the small thumbnails are saved right away (they feed the strip in the viewer).
- The **full-size pictures** (what the card slideshow and the viewer show) are downloaded between **2:00 and 5:59 AM**, once per list, one at a time, each waiting for the cameras to settle and paced like the other background downloads. In the morning, opening the photos reads them from the tablet instead of the server.
- It runs only while the Photos card is on the home screen (the card is what ticks every 30 minutes). If the window closes before the list is finished it continues the next night; whatever is missing is fetched when you open it, as before. A failed download is retried on the next tick.
- When the list changes (a new Hebrew day, a new date in memories mode, or you change settings) every saved picture that is not in the new list is **deleted immediately**, together with leftover partial downloads. The folder holds one day's pictures, normally a few tens of megabytes, and the still-picture cache is capped at 300 MiB; videos have their own budget.
- Refresh now in Settings > Photos also downloads the full-size pictures right away.
- The Diagnostics log shows a line such as "Preloaded 48 of 48 full-size pictures", and for the list itself a line such as "Hebrew date 5/9: asked Immich about 25 days and 25 weeks (only 3 for the day itself, fewer than 8, so the week around it was used), kept 41 pictures".

## Videos

Immich's answers already include videos (the Hebrew-date search has no type filter), and each video is in the list with its length. On the card a video still shows its picture (marked "Video"). In the viewer a video page shows the picture with a play button:

- **Tap play.** If the video isn't on the tablet yet it is downloaded first (a progress circle and a Cancel button), then played. Nothing is downloaded or played before play is tapped. It starts **muted**; the speaker button turns the sound on and off. The controls are play / pause (replay at the end), a seek bar with the time, and the speaker.
- **Only short, small videos.** At most 5 minutes (300 seconds), at most 600 MiB for one video, and at most 1 GiB of videos on the tablet in all (separate from the 300 MiB still-picture cache). Downloads leave at least 256 MiB of free storage for the tablet. The size is read from the server's answer before the video is downloaded and checked again while it is written, so a video that is too big is dropped without filling the tablet. A video over the duration limit, per-file size limit, or total cache budget keeps showing its picture with the corresponding reason. A video under five minutes can still be too large. The idle timer counts actual download progress as activity, so a slow download does not close the viewer while bytes are arriving.
- **Overnight.** Between 2:00 and 5:59 AM, after the pictures, the short videos of the list are also saved (one at a time, at the slow background pace, once per list and video-limit policy). A forced "Refresh now" does not download videos. A video that wasn't saved overnight is downloaded when it is opened.
- **One at a time.** Only the video page you are on has a player. Swiping away, or closing the viewer, stops it and cancels a running download. The slideshow waits while a video is downloading or playing. The player is paused when the app is stopped, and it doesn't take audio focus, so it doesn't pause the music.
- **Hidden pictures.** Hiding a video deletes its saved video as well as its pictures. Everything not in the new list is deleted when the list changes, videos included.
- **Read-only.** The video comes from `GET /api/assets/{id}/video/playback`, which only reads; it is on the read-only list in `ImmichReadOnlyTest`. The API key's `asset.view` permission is expected to cover it.
- **Diagnostics.** A line such as "Videos: 3 of 4 saved on the tablet, 1 left as pictures (too big or no room)" after the overnight run, "A video wasn't saved: …" or "A video couldn't be played: …" when something goes wrong.

Not verified: the length ("duration") and the playback address follow Immich's documented API and were not run against a live server or the tablet. What Immich sends for a video it hasn't transcoded (possibly the original, in a format the tablet can't decode) is the first thing to check if a video won't play.

## Permissions

The search call needs the API key to have `asset.read` in addition to `memory.read` and `asset.view`. The Test button says so if it is missing. `asset.read` lets the key read library metadata, so keep the key to those three permissions. CamDeck still only displays pictures from the list it just built.

## Not verified

The request and response shapes follow Immich's documented search API. The overnight preload and the week fallback were built and compiled but not observed running on a tablet or against a live server; check Diagnostics the next morning.

# Colors

Settings > Colors sets the color and strength of the colored parts of the home screen: the clock tile's three blocks (time and date, Hebrew date, events), the month calendar tile (its background and its holiday days) and the Zmanim card (its background, the box around each zman, and the next-time box). "Automatic" keeps the theme color. Strength below 100% lets what is behind show through, and the text color switches between dark and light by how bright the result is. On the calendar tile the weekday band and the Shabbos days follow the tile color automatically. The Zmanim colors apply to the Zmanim card, not to zmanim shown next to the clock or under the camera.
