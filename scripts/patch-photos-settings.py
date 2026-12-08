# Included by patch-photos-music.py: adds a "Photos" section to Settings (Immich).
_SS = "app/src/main/java/app/camdeck/ui/SettingsScreen.kt"
edit(_SS, '    MUSIC("Music", "\\uD83C\\uDFB5"),\n',
     '    MUSIC("Music", "\\uD83C\\uDFB5"),\n    PHOTOS("Photos", "\\uD83D\\uDDBC\\uFE0F"),\n')
edit(_SS, "                    Section.MUSIC -> MusicSettings()\n",
     "                    Section.MUSIC -> MusicSettings()\n                    Section.PHOTOS -> ImmichSettings()\n")
edit(_SS, "Music plays from the tablet only.", "Music plays from the tablet or your own network shares, and photos come only from your own Immich server.")
