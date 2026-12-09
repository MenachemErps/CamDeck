License switch to GPL-3.0 (do this before merging the CD ripper pull request)

Why: three files in the CD ripper (ScsiDrive.kt, CdRipper.kt, Flac.kt) are adapted from the Uyatame CD Ripping Tool (UCRT),
which is GPL-3.0. CamDeck is Apache-2.0 today.

Files here
  LICENSE    the unmodified GPL-3.0 text (taken from a system copy; sha256 8ceb4b9e...b903)
  NOTICE.md  the repository's current NOTICE.md with the licence line changed and the UCRT credit added

Do it with your own git, NOT through the AI connector: LICENSE contains web addresses and the connector replaces
them with a placeholder, which would corrupt the license text.

  git fetch origin && git checkout redesign/cd-ripper-core
  cp LICENSE NOTICE.md <repo root>/
  # also change the licence line in README.md ("licensed under the Apache License 2.0") and the mention in AGENTS.md
  git add -A && git commit -m "Relicense CamDeck under GPL-3.0" && git push

Check afterwards that LICENSE on GitHub still contains "gnu.org/licenses" and no "scrubbed".
