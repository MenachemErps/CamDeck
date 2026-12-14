# Zemer downloads to the NAS, one album per place, covers (Dec 14)

Settings → Music → **Zemer downloads to the NAS**. Off by default.

## Which copy of an album shows and plays (`ui/AlbumMerge.kt`)

An album in several places (tablet, network share, Zemer) shows once. The copy that shows and plays is the best **complete**
copy, tablet first, then NAS, then Zemer. Complete = as many songs as the largest copy, or every song any copy has (titles
compared ignoring case, brackets, "feat." and Hebrew vowel marks). Before, the tablet always won, so one song Zemer had
downloaded hid the whole album. If no copy is complete, the one with the most songs plays. The same album twice in one place
shows once (one has nothing the other lacks); two discs or editions in one place still both show.

The decision is made on the whole library, off the main thread (`MusicLibrary.kt`, `mergeAlbums`), so it doesn't change while
typing a search; until it is ready the old place-only rule is used.

## Covers

Zemer's Ogg downloads carry no picture. `MusicViews.coverBitmap` now falls back to the cover of another copy of the same album
(`music/AlbumCopies.kt`, set by the library), saved on the tablet under a separate key. NAS albums read `cover.jpg` /
`folder.jpg` from their folder (already done by `MusicCache`).

## The copy (`music/ZemerNasCopy.kt`, `music/ZemerNasPlan.kt`)

- Lists `Music/Zemer` through Android's music list (the music permission CamDeck already asks for).
- Writes `<rip folder>\<Zemer folder>\<album artist>\<album>\NN Title.ext` with `RipNas.write` (`.part`, size check, rename),
  then reads it back from the NAS and compares SHA-256 with the tablet file. Only a match is recorded as checked.
- A file already on the NAS under that name is compared, never overwritten: same file adopted, different file gets " (2)".
- `cover.jpg` per album folder when missing: the picture inside a song, else CamDeck's saved Zemer/NAS cover of that album.
- One file at a time, paced by `NetBudget.bulk`; not during Shabbos / Yom Tov; switching off stops at the next piece; every error
  is caught; a failed file is retried next run. Runs every 6 hours (first 5 minutes after start) and on Copy now.
- Login: the CD ripper's write login (`RipPrefs`), editable on this card too because the ripper's page is hidden while paused.

## Removing from the tablet (option, off by default)

Only songs whose NAS copy was checked, that are unchanged on the tablet (id + size + change time), and that the NAS still has at
the right size (asked again right before). Android doesn't allow one app to delete another app's files silently, so CamDeck uses
`MediaStore.createDeleteRequest` and Android shows one confirmation for the batch (Android 11+). After Copy now with the option on,
the confirmation is offered when the copy finishes; otherwise there is a "Remove N copied songs" button.
Zemer still lists removed songs as downloaded until it notices they're gone.

## To play from the NAS

Add the NAS share/folder in Settings → Music → Network music (read login). Then a removed album plays from the NAS.

## Tests

`AlbumMergeTest` (old cases + completeness, spelling, same-place duplicates, discs), `ZemerNasPlanTest` (names, folders, clashes,
ledger). Not run on the tablet or against a real NAS.
