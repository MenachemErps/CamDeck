# Zemer review, 2026-12-10: what was found and fixed

A read-through of the Zemer code after PR #71. Everything below was found by reading the code and Zemer's source; nothing was run on a tablet.

## Fixed in this branch
1. **The gate could be bypassed between albums.** `ZemerRemote.enforce()` forgot that CamDeck had started the playback when an album ended. In a Play all that moves on to the
   next album, the next album then played with the gate off, guest-artist songs included. It now keeps the gate on while albums are still queued.
2. **The PIN's allowance outlived the PIN.** What the PIN holder started stayed allowed until playback stopped, so after locking, Next could be pressed repeatedly into songs that were
   never approved. Next, Previous and a song picked in Up next without the PIN in now end the allowance; songs are checked again from there. The next album of the PIN holder's own Play all keeps it.
3. **Switching Zemer off** left what CamDeck had started playing, unwatched. It now pauses it.
4. **Search with a "/"**: Zemer builds a song's id as `search/<query>/<song>` and splits ids at every "/", so such a query gave songs that couldn't play. The "/" becomes a space.
5. **A crash risk in the Zemer tab:** its lists used Zemer's ids as keys, and Zemer can answer with the same song twice (its database and online results). Duplicate keys stop Compose with
   an error. The lists are now made of distinct ids.
6. **Pictures** that failed to load were never tried again until the app restarted; they are retried after ten minutes.
7. **The Shabbos / Yom Tov lock and the Zemer gate** depend on the music watcher (`MusicPlayer.init`), which only started when the music tile or the player was first drawn. On a screen
   without a music tile, music started in the Zemer app was never stopped for Shabbos. It now starts with the app.

## Known, not fixed
- The gate matches artists **by name**. An artist approved as "Avraham Fried" does not cover a song credited with the Hebrew spelling of the same name; each spelling has to be approved.
- `RipRunner.kt` still says "Settings -> Music -> Rip CDs" in the message shown when no save location is set; the place is Settings -> Rip CDs.
- README.md and AGENTS.md were not checked against the ripper and Zemer (the repository search could not be completed); `AGENTS.md`'s source map probably lacks `rip/` and `zemer/`.
- CamDeck cannot lock the Zemer app itself: anyone can open it directly. "Guard everything" narrows that gap while CamDeck runs.
- Nothing has been run against the real Zemer app or with a real disc.
