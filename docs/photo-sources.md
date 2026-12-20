# Photo sources

Settings → Photos → **Photo source**. The photo card and the photo viewer can show pictures from three places. Only the one you choose is used; the others do nothing. (Not to be confused with *Pictures from* lower on the same screen, which is how wide the Immich Hebrew-date search is.)

| Source | Where the pictures are | What it needs |
|---|---|---|
| **Immich** (the default) | Your Immich server | An address and API key (see `photos-by-hebrew-date.md`) |
| **A folder on a network share** | A PC or NAS (Windows, Samba, Synology, QNAP) | A share saved under Settings → Music, then a folder in it |
| **A folder on this tablet** | Any folder Android's folder picker can open | Choosing the folder once |

Changing the source starts the list afresh (the old pictures are deleted from the tablet, the new set is made). A choice that isn't finished (no share, no folder) says what is missing on the card.

**Not supported: Google Photos.** Google stopped letting apps read a person's whole Google Photos library on March 31, 2025: an app can now only list and search what the app itself added. What is left is a picker where the person chooses photos by hand, which needs a Google sign-in and Google's app verification (Google's developer pages for the Photos APIs describe this). A wall display that finds the right pictures by date on its own can't be built on that, so Google Photos is left out. If your pictures are in Google Photos, one way is to get a copy into a folder (for example with Google Takeout or a sync tool you trust) and point one of the folder sources above at it. That route has not been tried here.

## What the folder sources do

- **Look once a day.** Walk the folder (subfolders too, up to 5 levels, if switched on) and collect names and dates. At most 5,000 pictures, 400 folders and 25 seconds; when it stops early the card says so, and the set then comes from the first ones found (choose a smaller folder for a fairer mix). Hidden folders (starting with a dot or a dollar sign) and NAS housekeeping folders (`@eaDir`, `#recycle`, `@Recycle`, `#snapshot`, `@tmp`, `System Volume Information`) are skipped. Looking downloads nothing.
- **Pick a daily set.** *How many pictures* (10 to 60, 30 by default) chosen at random, **the same set all day** (the choice is seeded with the date and the settings), a new one at midnight. Pictures hidden in the viewer are left out first.
- **Read pictures when needed.** A picture's file is read the first time it is wanted: it is on screen, it is next in the slideshow, or the overnight preload (2:00 to 5:59 AM, as for Immich) reaches it. It is read once and saved as two copies in the app's cache (a small one, 480 px, and a large one, 1920 px), turned upright by its EXIF orientation. So a folder of big pictures is read a few at a time over the day, never all at once.
- **Read only.** Nothing is ever written to, renamed or deleted in the folder.
- **Dates.** *Date taken* from the camera (EXIF) when the picture has one, else the file's own date. For a network picture only the first 128 KB of the file is read for this. The card shows how long ago it was taken and the folder it is in.
- **Order.** Newest first (so the viewer's strip groups by year).

## Network share

The share is the one saved under Settings → Music (server, share name, login, "Require encryption"), so there is no second place to keep a password and the same security applies: SMB 1 is never used, messages are signed, the login is kept encrypted with a key in the tablet's key store. In Settings → Photos you choose that share and a folder inside it (empty = the whole share; slashes and backslashes both work). When exactly one share is saved and none is chosen yet, that one is chosen for you. If the chosen share is deleted later, Settings says so and the card asks to choose again. A share added only for photos still has to be added under Music first; that is the one thing that is a bit awkward, and a photo-only form could be added later.

The pictures are read through the same code that plays music from a share (`SmbDataSource.openRemote`, which opens a file read-only and, if the connection went stale while the tablet was idle, drops it and tries once more with a fresh login). Network reads are paced with the other background downloads (`NetBudget.bulk`) and wait for the cameras to settle.

## Folder on this tablet

Chosen with Android's folder picker; CamDeck keeps only the permission to read that one folder (persisted by Android). If Android takes the permission back (the folder was moved or access was reset) the card says to choose it again.

## Limits and safety

- Reads jpg, png and webp. Not HEIC, GIF or video.
- A file over 30 MB is not listed. A picture that can't be decoded (damaged, or the tablet is short of memory) is skipped; nothing else is affected.
- One picture is made at a time (a lock), with a single decode in memory, so memory use stays small; a decode that runs out of memory skips that picture.
- Each copy is written to a temporary file and then renamed, so a half-written picture is never shown. Copies older than the current list are deleted when the list changes, and the still-picture cache is held under 300 MiB (shared with Immich's pictures; Immich videos use a separate budget).
- If the folder or share can't be reached, the last saved list and its copies keep showing, with a line saying what is wrong.
- The Photo check, Picture labels and Hide (Settings → Photos) work on these pictures exactly as on Immich's. The Photo check reads every picture of a new set when it is made, which reads all of them at once; leave it off if that is too much for a big network folder.
- The Immich settings (server, key, Hebrew date, private album) are not used and not shown while another source is chosen. Nothing in the folder sources uses the Hebrew-date search: pictures are chosen at random, not by date.

## Not tried yet

Built and compiled, never run against a real share or a real tablet folder. Things to look at first: the Test button's count, the Diagnostics lines ("Photos from …"), how long the first picture takes to appear, and whether pictures from a phone's camera come up the right way round.
