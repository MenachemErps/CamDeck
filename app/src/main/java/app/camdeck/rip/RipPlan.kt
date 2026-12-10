package app.camdeck.rip

/** Decisions about where files go, what they are tagged with and how a failed upload is retried. No Android, no network. */
object RipPlan {
    const val RESERVE_BYTES = 300L * 1024 * 1024

    /** The disc's audio as raw sound: 2352 bytes per sector. */
    fun pcmBytes(tracks: List<TocTrack>): Long =
        tracks.sumOf { (it.endLba - it.startLba).coerceAtLeast(0).toLong() * 2352L }

    /** FLAC is well under the raw size; 80% covers the worst case, plus a reserve so the tablet never runs out. */
    fun enoughSpace(freeBytes: Long, tracks: List<TocTrack>): Boolean =
        freeBytes >= pcmBytes(tracks) / 10 * 8 + RESERVE_BYTES

    /** Artist and album folders under the destination folder, as a path with backslashes. */
    fun albumDir(destFolder: String, meta: AlbumMeta): String =
        RipNas.join(destFolder, *Names.albumFolders(meta).toTypedArray())

    /** "03 - Title.flac" for the track at [position] (0-based). */
    fun trackName(position: Int, meta: AlbumMeta): String = Names.trackFile(position + 1, meta.title(position), "flac")

    /** [path], or the same name with " (2)", " (3)" ... before the extension when something else is already called that. */
    fun uniqueName(path: String, exists: (String) -> Boolean): String {
        if (!exists(path)) return path
        val slash = path.lastIndexOf('\\')
        val dot = path.lastIndexOf('.')
        val hasExt = dot > slash + 1
        val base = if (hasExt) path.substring(0, dot) else path
        val ext = if (hasExt) path.substring(dot) else ""
        for (n in 2..99) {
            val p = "$base ($n)$ext"
            if (!exists(p)) return p
        }
        return "$base (" + System.currentTimeMillis() + ")" + ext
    }

    /** The tags written into one FLAC file. */
    fun tags(meta: AlbumMeta, position: Int, total: Int, discId: String?): List<Pair<String, String>> = buildList {
        add("TITLE" to meta.title(position))
        if (meta.artist.isNotBlank()) {
            add("ARTIST" to meta.artist)
            add("ALBUMARTIST" to meta.artist)
        }
        if (meta.album.isNotBlank()) add("ALBUM" to meta.album)
        if (meta.year.length == 4 && meta.year.all { it.isDigit() }) add("DATE" to meta.year)
        add("TRACKNUMBER" to (position + 1).toString())
        add("TRACKTOTAL" to total.toString())
        if (meta.discCount > 1) {
            add("DISCNUMBER" to meta.discNumber.toString())
            add("DISCTOTAL" to meta.discCount.toString())
        }
        if (meta.mbid.isNotBlank()) add("MUSICBRAINZ_ALBUMID" to meta.mbid)
        if (!discId.isNullOrBlank()) add("MUSICBRAINZ_DISCID" to discId)
    }

    /** How long to wait before the next try after [failures] failed uploads in a row. */
    fun backoffMs(failures: Int): Long = when {
        failures <= 1 -> 30_000L
        failures == 2 -> 60_000L
        failures == 3 -> 120_000L
        else -> 300_000L
    }
}
