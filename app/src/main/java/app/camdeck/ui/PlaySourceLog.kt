package app.camdeck.ui

import app.camdeck.music.MusicPlayer
import app.camdeck.util.EventLog

/**
 * Writes to Settings -> Diagnostics why an album plays from Zemer although the same album is also on the tablet or on the NAS.
 *
 * Which copy of an album shows and plays is decided by [AlbumMerge] (tablet, then NAS, then Zemer, but only among the copies that have
 * the whole album). When Zemer is the copy kept, the album plays through the Zemer app, which is slow to start. This says, for each such
 * album, how many songs each place has and which ones the tablet or NAS is missing, so it is clear whether the cause is a copy that
 * is incomplete, a song name that differs, or songs that carry no album name at all (those cannot be matched with a Zemer album).
 *
 * It only reads the result of the merge and writes lines to the normal log; it changes nothing about what plays. A line is written
 * again only when the list changes, and at most [MAX_LINES] lines at a time.
 */
internal object PlaySourceLog {
    private const val MAX_LINES = 25

    @Volatile
    private var lastSig = ""

    fun report(groups: List<List<MusicPlayer.Track>>, merged: AlbumMerge.Result<List<MusicPlayer.Track>>) {
        try {
            val byId = HashMap<Long, List<MusicPlayer.Track>>()
            for (g in groups) byId[g.first().albumId] = g
            val lines = ArrayList<String>()
            for ((keptId, hidden) in merged.hiddenOf) {
                val kept = byId[keptId] ?: continue
                if (!kept.first().isZemer) continue
                for (h in hidden) {
                    val first = h.first()
                    if (first.isZemer) continue
                    val have = h.map { AlbumMerge.songKey(it.title) }.toHashSet()
                    val missing = kept.filter { AlbumMerge.songKey(it.title) !in have }.map { it.title }
                    val where = if (first.isNetwork) "the NAS" else "the tablet"
                    val why = if (missing.isEmpty()) "every Zemer title is there, so the difference is the number of songs (a repeated title?)" else
                        "not on $where: " + missing.take(4).joinToString(", ") + (if (missing.size > 4) ", and ${missing.size - 4} more" else "")
                    lines += "Plays from Zemer, not from $where: \"${kept.first().album}\" has ${kept.size} songs in Zemer and ${h.size} on $where; $why"
                }
            }
            // Songs Zemer saved on the tablet but that carry no album name cannot be matched with a Zemer album.
            val saved = groups.flatten().filter { !it.isZemer && !it.isNetwork && it.folder.contains("/Music/Zemer") }
            val noAlbum = saved.count { it.album.isBlank() }
            if (noAlbum > 0) {
                lines.add(0, "$noAlbum of ${saved.size} songs in the tablet's Music/Zemer folder have no album name, so they cannot be matched with their Zemer album")
            }
            val sig = lines.joinToString("\n")
            if (sig == lastSig) return
            lastSig = sig
            if (lines.isEmpty()) return
            for (l in lines.take(MAX_LINES)) EventLog.log("Music", l)
            if (lines.size > MAX_LINES) EventLog.log("Music", "...and ${lines.size - MAX_LINES} more albums play from Zemer although the tablet or NAS has a copy")
        } catch (e: Exception) {
            EventLog.log("Music", "Play-source note failed: " + e.javaClass.simpleName)
        }
    }
}
