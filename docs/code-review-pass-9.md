# Code review, ninth pass (Dec 16): lights and the Zemer NAS copy

A reading review; nothing here was run on a tablet, a switch or the NAS. CI (the unit tests and the build) is the only machine check.

**Read in full:** `lights/SmartRules`, `lights/RuleSync`, `lights/LightPlanner`, `lights/LegacyPlan`, `music/ZemerNasCopy`, `music/ZemerNasPlan`,
`rip/RipNas`, `music/ShabbosGuard`.

## Fixed

1. **A sync could leave a switch missing a rule over Shabbos** (`RuleSync.syncDevice`). The lock and the 2-minute limit were checked before
   every single write, so a round could delete a rule and stop before adding the one that takes its time slot. When the lock was the reason,
   no sync could repair it until Shabbos was over. Now they are checked only between rounds, and a switch or a round only starts when the lock
   is more than 10 minutes away (`LOCK_LOOKAHEAD_MIN`). The lock itself starts an hour before candle lighting, so a round that finishes inside
   it is still well before Shabbos. Removing a switch while it is written is still checked before every write.
2. **The lights lock ended at 9:00 PM Saturday without a location** (`LightPlanner.locked`, `updateFrozen`); in a New York summer that is
   before Shabbos ends. Now 11:59 PM, like the music lock.
3. **The lights lock ignored "Shabbos ends, minutes after shkiah"**: it ended at tzeis + 20 min. It now ends no earlier than sunset + those
   minutes + 20 min. It can only get longer.
4. **"Not on Shabbos / Yom Tov" went by the calendar day** (`RuleCompiler.compile`): a weekly 10 PM order still ran on Friday night and a
   Saturday-night order (after Shabbos) never ran. It now goes from candle lighting to tzeis (`RuleCompiler.inHoly`). The note about the
   switch's own weekly copy now says it can't know this.
5. **A switch's weekly copy still fired on a week a more specific rule replaced it** (one Shabbos with a later time, Yom Tov on Shabbos, a
   skip). `compile` now lists what was replaced (`RuleCompile.overridden`) and that week's sync leaves those copies off that switch
   (`RuleSync.liveBackups`); they go back on after the day. The sync report says so.
6. **An order due within 90 seconds had its rule deleted from the switch** and was done by the tablet only. If the switch already holds it,
   it now stays (`LegacyPlan.diff`'s `keep`); the tablet still does it too, which is harmless.
7. **A moved switch was only found again when its saved id was spelled exactly like the MAC the switch reports** (`RuleSync.foundIp`). Now
   any notation matches.
8. **Zemer copy: one failed reconnect ended the whole run** (`ZemerNasCopy`). Connecting again is now tried three times (at once, after 5 s
   and after 20 s, `connectAgain`), and the cover check at the end can no longer turn a run that copied songs into "Couldn't reach the NAS".
9. **A timeout didn't count as a lost connection** (`RipNas.connectionLost`). With no socket read timeout, a NAS that vanished without closing
   the connection made every request wait 20 s and fail, song after song, until the run gave up. Timeouts now trigger a reconnect.
10. **Recopy as MP3 put the MP3s where a new copy would go**, which after the Dec 16 album-artist fill-in can be a different folder from the
    album's Oggs and `cover.jpg`; with Remove Ogg the old folder was left with only its cover. The MP3 now goes next to the Ogg it replaces,
    under the Ogg's own name (`ZemerNasPlan.inOldFolders`); the cover inside the MP3 is still found by album.

## Not changed, on purpose

- The Zemer NAS copy running during Shabbos: the owner says that is fine.

## Tests

`ReviewPass9Test` (lights), `ZemerNasOldFolderTest`, `RipNasLostTest`.

## Still not read

The Compose screens under `ui/`, `MusicPlayer`, `ZemerRemote` / `ZemerLibrary`, `NetShares`, `LightSync`, `TpLinkClient`, `player/`,
`motion/`, `protect/` and the CD ripper's drive code.
