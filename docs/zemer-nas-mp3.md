# Zemer to the NAS: covers, MP3 and why an album plays from Zemer

Written Dec 15. Built by reading the code; **not seen on the tablet or run against a real NAS**.

## Covers on the NAS (`music/ZemerNasCopy.kt`, `music/ZemerCovers.kt`)

Zemer's Ogg downloads usually carry no picture, so the `cover.jpg` in an album folder has to come from somewhere else.

Before this change:
- A cover was only looked for in album folders that got songs **in that very run**, so an album copied earlier never got a second
  chance, and once everything was copied no cover was looked for again.
- A failure was swallowed (`catch (_: Throwable) {}`): nothing in the log said a cover was missing or why.
- The only place to borrow a cover from was `AlbumCopies`, which the **library screen** fills in. A copy running in the background,
  without that screen opened since the app started, had nothing to borrow from.

Now:
- Every run looks at **every album folder the copy has written to** and writes a `cover.jpg` into those with neither `cover.jpg`
  nor `folder.jpg` (at most 60 folders per run; the rest wait).
- The picture comes from, in order: inside one of the songs (first five); the cover Zemer shows for the **same album** (same name,
  and same artist when both are known), found straight in Zemer's own list (`ZemerLibrary.tracks`); the Zemer album that **at least
  half of the songs** belong to by title and artist (one shared title is never enough); the cover of another copy that `AlbumCopies`
  knows; a picture Android's media library made for the file.
- Names are matched ignoring case, accents, Hebrew vowel marks and punctuation (`CoverNames`, tested).
- A folder no picture was found for is not looked at again for 12 hours (Copy now ignores that); a folder known to have a cover is not
  asked about again until the app restarts.
- With nothing left to copy, the check still runs about once a day, and always on Copy now. It does not run after a run that gave up
  or was stopped.
- Folders of songs with no album name (`Singles`) and Zemer's "Other songs" get no cover: one picture would be wrong for them.
- Diagnostics (tag `ZemerNAS`): songs with no album name or album artist at the start of a copy; `Cover written in "<album>"`;
  `No picture found for the album in "<album>"` (once per album); `Covers: N written, M without a picture`.

## Convert to MP3 (optional, off by default)

Settings → Music → Zemer downloads to the NAS → **Convert to MP3**.

- Each Ogg song is decoded by Android (`MediaExtractor` + `MediaCodec`, the decoder the tablet plays it with), encoded by LAME and
  written as `NN Title.mp3` with an ID3v2.3 tag first: title, artist, album artist, album, track number and the cover picture
  (`music/Mp3Convert.kt`, `music/Id3Tag.kt`). Text is UTF-16 so Hebrew stays Hebrew. A song that is already an MP3 is copied as it is.
- **256 kbps constant bit rate**, on purpose. A variable-rate MP3 needs a Xing/Info header that the encoder wrapper does not fill in;
  without it players show a wrong length and seek badly. Ogg to MP3 is lossy to lossy, so the rate is kept high.
- **LAME's empty first frame is left out** (`music/Mp3Head.kt`). LAME keeps the first frame for an "Info" summary and only fills it in
  through a call the wrapper never makes, so the frame stays zeroed and some players then show a wrong length. Checked Dec 15 against
  real LAME files at 44.1, 48, 32 and 22.05 kHz, stereo and mono: exactly that frame is removed, the sound that is left decodes the same
  as a file made without it, and a file without one passes through byte for byte. (Side effect: no gapless trim of LAME's ~50 ms start
  padding, which the zeroed frame couldn't give anyway.)
- **The wrapper has one encoder for the whole app.** Its native code (`AndroidLame.c`) keeps it in one global, and closing it twice or
  using it after closing frees memory twice, which would crash the app in native code where no `catch` helps. `Mp3Convert.Encoder`
  therefore allows one open encoder at a time, closes each exactly once, refuses any use after closing, and looks up every method
  before the native encoder is made, so a missing name can't leave one open.
- The MP3 is made in `cacheDir/zemer_mp3`, one song at a time, at background thread priority (the cameras come first), then
  uploaded with **the same checks as any file** (temporary name, size check, rename, read back and compared by SHA-256 with the MP3
  made on the tablet). It is deleted as soon as it is on the NAS, and anything left by an interrupted run is removed at the next one.
- **If a song can't be converted** (decoder error, a result shorter than 97% of the song's length, encoder problem) its original Ogg
  is copied under its own name, and the reason is logged. If the encoder library itself is missing or fails, the rest of that run
  copies the originals and says so. Nothing is lost and nothing stays stuck.
- The cover inside each MP3 is the same picture the `cover.jpg` gets (`ZemerCovers.find`), looked for once per album, at 800 px.
- **Songs already copied as Ogg are not converted.** The ledger says they are done. Converting them would need their NAS copies
  removed and the ledger entries dropped; that is a separate, deliberate step and is not done here.
- The ledger now keeps the size of the file **on the NAS** (`nasSize`) because an MP3 is not the size of the Ogg. "Remove from the
  tablet" compares the NAS file with that size. Ledgers saved before this change read as before.
- **Removing the Ogg from the tablet after an MP3 copy** removes the original and leaves only the MP3 (a re-encoded, lossy copy)
  on the NAS. The switch for that is separate and still off by default.
- The encoder is `com.github.naman14:TAndroidLame:1.1` from JitPack (LAME is LGPL; the wrapper is GPL-3.0, like CamDeck), added in
  `settings.gradle.kts` for that group only and in `app/build.gradle.kts`. Its old Android support libraries are excluded: they
  clashed with AndroidX (build failure #271) and the wrapper's Java code doesn't use them. The names used were read from the wrapper's
  source on Dec 15 (`LameBuilder` setters and `build()`, `AndroidLame.encodeBufferInterLeaved` with a capital L, `flush`, `close`).
  Its classes are looked up by name, so if the library is ever wrong or missing the app still builds and starts;
  `Mp3Convert.problem()` says why and the copy keeps the originals. Credited in `NOTICE.md` and Settings → About.
- Not checked: whether the published AAR has the native library for both of the app's processor types (arm64-v8a and armeabi-v7a).
  If not, the first MP3 attempt logs "the MP3 encoder couldn't start" and the copy keeps the Ogg files.
- Speed: the first few `MP3 made of ...` lines in Diagnostics show the time per song. Nothing was measured on the tablet.

Tests: `Id3TagTest` (header, sync-safe size, Hebrew text, track, cover frame, empty values), `Mp3HeadTest` (Info frame found and left
out, audio and short songs kept), `ZemerNasPlanMp3Test` (names, clashes, ledger with and without `nasSize`), `CoverNamesTest`. The tag
layout was also read back with ffprobe from a real MP3 (Hebrew title and artists, album, track, attached cover).

## Why an album plays from Zemer (`ui/PlaySourceLog.kt`)

Which copy of an album shows and plays is decided by `ui/AlbumMerge.kt`: tablet, then NAS, then Zemer, **among the copies that have
the whole album**. When Zemer is the copy kept, the album plays through the Zemer app, which is slow to start. `PlaySourceLog` writes
to Diagnostics, for each such album that is also on the tablet or the NAS, how many songs each place has and which ones the tablet or
NAS lacks, and how many songs in `Music/Zemer` have no album name (they cannot be merged with their Zemer album at all). It changes
nothing about what plays. It is called at the end of `publishCopies` in `ui/MusicLibrary.kt` (off the main thread, once the full
merge is worked out), inside its own `try`, so a problem in it can never change which copy plays. A line is only written again when
the list changes.
