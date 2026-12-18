package app.camdeck.music

import app.camdeck.music.ZemerNasPlan.LocalSong

/** Filters stale MediaStore rows from Zemer's current downloads without reading the audio. */
object ZemerNasSource {
    data class Result(val songs: List<LocalSong>, val unavailable: Int)

    fun available(songs: List<LocalSong>, canOpen: (Long) -> Boolean): Result {
        val available = ArrayList<LocalSong>(songs.size)
        var unavailable = 0
        for (song in songs) {
            if (canOpen(song.id)) available += song else unavailable++
        }
        return Result(available, unavailable)
    }
}
