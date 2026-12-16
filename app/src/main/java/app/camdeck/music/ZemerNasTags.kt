package app.camdeck.music

import app.camdeck.music.ZemerNasPlan.LocalSong
import java.util.Locale

/**
 * Fills in the album artist of Zemer's downloads before they are copied to the NAS ([ZemerNasCopy]). No Android, so it is unit tested
 * (ZemerNasTagsTest, ZemerNasFolderTest).
 *
 * Zemer's files mostly have no album artist (Dec 16 log: 586 of 623). The NAS folder is `<album artist>\<album>` and falls back to the
 * song's artists, so an album with one guest song ("A, B") was split in two folders, "A" and "A, B", and the MP3s had no album artist
 * either, so players split the album too. Here every song without an album artist gets one, from the songs of the same album title:
 *  - each name credited on a song of that title gets a vote per song (an album artist already on a song counts as a credit too);
 *  - the songs without an album artist are given the credited name with the most votes, among the names they credit; the rest go
 *    round again. So a guest song "A, B" on A's album gets A, and two different albums with the same title ("Volume 1" by X and by Y)
 *    stay apart, because X's songs don't credit Y;
 *  - ties go to the name that comes first alphabetically, so the answer never depends on the order Android lists the songs in;
 *  - a song with no album title (it goes to "Singles") by "A, B" gets A, instead of a folder called "A, B".
 * An album artist that is already there is never changed, and a song with no credited artist is left as it is. Only the copy uses
 * this; nothing is written back to the tablet's files.
 *
 * Zemer's folders (Dec 16): Zemer saves each song as `Music/Zemer/<artist>/<album>/<title>.ogg`, and that is on every song
 * ([LocalSong.folderArtist], [LocalSong.folderAlbum]). It is used only where the tags leave something out, before the votes above:
 *  - a song with no artist and no album artist takes the artist folder for both (as one name: a folder called "A, B" is not split into
 *    two credits). Before, such a song went to "Unknown artist" (the Dec 16 cover errors were in `Unknown artist\...` folders);
 *  - a song with no album takes the album folder, so it joins its album's votes and its folder instead of "Singles".
 * A tag that is there always wins over a folder. Songs without folder information (an older list, tests) behave as before.
 *
 * Track numbers can't be filled in the same way: almost none of the files have one (37 of 623), the file names have none, and nothing
 * else on the tablet says which order an album's songs are in, so they stay as they are.
 */
object ZemerNasTags {
    private val SPACES = Regex("\\s+")

    /** "A, B" becomes ["A", "B"] (Zemer joins the artists of a song with a comma and a space). */
    fun credits(artist: String): List<String> = artist.split(", ").map { it.trim() }.filter { it.isNotEmpty() }

    /** How names and album titles are compared: case and spacing don't matter. */
    private fun key(s: String): String = s.replace(SPACES, " ").trim().lowercase(Locale.ROOT)

    /** [s] with what its tags leave out taken from the folders Zemer saved it in (see the class comment). [s] itself when nothing is. */
    private fun fromFolders(s: LocalSong): LocalSong {
        val fa = s.folderArtist.trim()
        val fal = s.folderAlbum.trim()
        if (fa.isEmpty() && fal.isEmpty()) return s
        val noArtist = s.artist.isBlank() && s.albumArtist.isBlank() && fa.isNotEmpty()
        val noAlbum = s.album.isBlank() && fal.isNotEmpty()
        if (!noArtist && !noAlbum) return s
        return s.copy(
            artist = if (noArtist) fa else s.artist,
            albumArtist = if (noArtist) fa else s.albumArtist,
            album = if (noAlbum) fal else s.album,
        )
    }

    /** [songs] with an album artist filled in where it was missing (see the class comment). Same order, same length. */
    fun fillAlbumArtists(songs: List<LocalSong>): List<LocalSong> {
        val withFolders = songs.map { fromFolders(it) }
        val src = if (withFolders.indices.all { withFolders[it] === songs[it] }) songs else withFolders
        val chosen = HashMap<Long, String>()
        val byTitle = src.filter { it.album.isNotBlank() }.groupBy { key(it.album) }
        for ((_, group) in byTitle) {
            val blanks = group.filter { it.albumArtist.isBlank() && credits(it.artist).isNotEmpty() }
            if (blanks.isEmpty()) continue
            // Votes: how many songs of this title credit each name. The spelling kept is the one on the song with the lowest id.
            val votes = HashMap<String, Int>()
            val spelling = HashMap<String, String>()
            for (s in group.sortedBy { it.id }) {
                val names = LinkedHashSet<String>()
                val given = s.albumArtist.trim()
                for (n in credits(s.artist) + (if (given.isNotEmpty()) listOf(given) else emptyList())) {
                    val k = key(n)
                    if (k.isEmpty()) continue
                    if (names.add(k)) votes[k] = (votes[k] ?: 0) + 1
                    if (!spelling.containsKey(k)) spelling[k] = n
                }
            }
            var left = blanks
            while (left.isNotEmpty()) {
                val candidates = left.flatMap { s -> credits(s.artist).map { key(it) } }.filter { it.isNotEmpty() }.toSet()
                if (candidates.isEmpty()) break
                val best = candidates.maxWithOrNull(
                    compareBy<String>({ votes[it] ?: 0 }, { k -> left.count { s -> credits(s.artist).any { key(it) == k } } })
                        .thenByDescending { it }
                ) ?: break
                val name = spelling[best] ?: best
                val (mine, rest) = left.partition { s -> credits(s.artist).any { key(it) == best } }
                // [best] is credited by at least one song left, so [mine] is never empty and this always ends.
                for (s in mine) chosen[s.id] = name
                left = rest
            }
        }
        // No album title (the "Singles" folder): a song by "A, B" goes under A.
        for (s in src) {
            if (s.album.isBlank() && s.albumArtist.isBlank()) {
                val c = credits(s.artist)
                if (c.size > 1) chosen[s.id] = c.first()
            }
        }
        if (chosen.isEmpty()) return src
        return src.map { s -> chosen[s.id]?.let { s.copy(albumArtist = it) } ?: s }
    }
}
