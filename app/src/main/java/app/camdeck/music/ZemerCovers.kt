package app.camdeck.music

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import app.camdeck.music.ZemerNasPlan.LocalSong
import app.camdeck.zemer.ZemerLibrary
import app.camdeck.zemer.ZemerNames
import kotlinx.coroutines.CancellationException
import java.text.Normalizer

/**
 * Name matching for album covers. No Android in here, so every rule can be tested (CoverNamesTest).
 *
 * Two spellings are the same when case, accents, Hebrew vowel marks, punctuation and spacing are ignored. Artists are compared by
 * their whole credit or by the first name of it (Zemer joins the artists of a song with a comma and a space).
 */
object CoverNames {
    fun norm(s: String): String {
        val t = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        val sb = StringBuilder(t.length)
        for (c in t) {
            if (Character.getType(c) == Character.NON_SPACING_MARK.toInt()) continue
            if (Character.isLetterOrDigit(c)) sb.append(c) else if (sb.isNotEmpty() && sb.last() != ' ') sb.append(' ')
        }
        return sb.toString().trim()
    }

    /** "A, B" becomes "A". */
    fun firstCredit(artist: String): String = artist.split(", ").firstOrNull().orEmpty()

    /** True when both names are there and are the same artist (the whole credit, or the first name of it). */
    fun sameArtist(a: String, b: String): Boolean {
        val x = norm(a)
        val y = norm(b)
        if (x.isEmpty() || y.isEmpty()) return false
        return x == y || norm(firstCredit(a)) == norm(firstCredit(b))
    }

    /** The same album name, and (when both artists are known) the same artist. An empty album name never matches. */
    fun sameAlbum(albumA: String, artistA: String, albumB: String, artistB: String): Boolean {
        val x = norm(albumA)
        if (x.isEmpty() || x != norm(albumB)) return false
        return artistA.isBlank() || artistB.isBlank() || sameArtist(artistA, artistB)
    }

    /** One key for a song: its title and the first artist of its credit. */
    fun songKey(title: String, artist: String): String = norm(title) + "|" + norm(firstCredit(artist))

    /** True for no album name and for Zemer's "Other songs": those are not one album, so one picture does not fit them all. */
    fun isSingles(album: String): Boolean {
        val n = norm(album)
        return n.isEmpty() || n == norm(ZemerNames.OTHER)
    }
}

/**
 * Zemer's songs, looked up by album or by song, to find the cover Zemer shows for something saved on the tablet.
 * Built once per cover check (not once per album).
 */
class CoverIndex(tracks: List<MusicPlayer.Track>) {
    private val zemer = tracks.filter { it.isZemer && !CoverNames.isSingles(it.album) }
    private val bySong = HashMap<String, MusicPlayer.Track>()
    private val byAlbum = HashMap<Long, MutableList<MusicPlayer.Track>>()

    init {
        for (t in zemer) {
            bySong.putIfAbsent(CoverNames.songKey(t.title, t.artist), t)
            if (t.albumId != 0L) byAlbum.getOrPut(t.albumId) { ArrayList() } += t
        }
    }

    /** A Zemer song with this album name (and artist, when both are known). The strongest match. */
    fun album(album: String, artist: String): MusicPlayer.Track? =
        if (CoverNames.isSingles(album)) null else zemer.firstOrNull { CoverNames.sameAlbum(album, artist, it.album, it.listArtist) }

    /**
     * The other Zemer songs of the same album as [t] (never [t] itself), in Zemer's order; empty for a song without an album id.
     * Dec 16: the album's picture is asked for through one song, and that song may have none while its neighbours do.
     */
    fun sameAlbumAs(t: MusicPlayer.Track): List<MusicPlayer.Track> =
        if (t.albumId == 0L) emptyList() else byAlbum[t.albumId].orEmpty().filter { it.id != t.id }

    /**
     * The Zemer album that most of [songs] belong to, found by song title and artist, when at least half of the songs agree.
     * One shared title (the same song on a compilation) is never enough: that would give the album the wrong cover.
     */
    fun albumBySongs(songs: List<LocalSong>): MusicPlayer.Track? {
        if (songs.isEmpty()) return null
        val votes = HashMap<Long, Int>()
        val sample = HashMap<Long, MusicPlayer.Track>()
        for (s in songs) {
            val t = bySong[CoverNames.songKey(s.title, s.artist)] ?: continue
            votes[t.albumId] = (votes[t.albumId] ?: 0) + 1
            sample.putIfAbsent(t.albumId, t)
        }
        val best = votes.maxByOrNull { it.value } ?: return null
        return if (best.value * 2 >= songs.size) sample[best.key] else null
    }

    companion object {
        /** Never throws: an empty index when Zemer's list can't be read. */
        fun ofZemerLibrary(): CoverIndex = try {
            CoverIndex(ZemerLibrary.tracks.value)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            CoverIndex(emptyList())
        }
    }
}

/**
 * Finds a cover picture for one album of the Zemer-to-NAS copy ([ZemerNasCopy]).
 *
 * Zemer's Ogg downloads usually carry no picture of their own, so the order is:
 *  1. a picture inside one of the songs (the first five are looked at);
 *  2. the cover Zemer shows for the same album (same name and artist), found straight in Zemer's own list ([CoverIndex]), so it does
 *     not depend on the library screen having been opened since the app started (before, [AlbumCopies] was only filled by that
 *     screen, so a copy running in the background found nothing to borrow a cover from);
 *  3. the cover of the Zemer album that at least half of the songs belong to (by title and artist);
 *  4. the cover of another copy of the album that [AlbumCopies] knows (a share, or Zemer);
 *  5. a picture Android's media library made for the file (Android 10 and newer).
 * In steps 2 to 4 the album's picture is asked for through one song of that album; when that song has none, [SIBLINGS] of the album's other
 * Zemer songs are asked too (Dec 16), so one song without a picture doesn't leave the whole album without its photo. Whatever is found is
 * the album's photo, the same for every song of the album.
 * Never throws (except for a cancelled coroutine); null when nothing was found. The copy goes on without a picture then: the songs are
 * copied (an MP3 is made without a cover), and the cover check looks again on a later run, so the folder gets its cover.jpg once one exists.
 */
object ZemerCovers {
    /** How many other songs of an album are asked for its picture when the first one has none. */
    private const val SIBLINGS = 4

    suspend fun find(context: Context, songs: List<LocalSong>, index: CoverIndex): Bitmap? {
        if (songs.isEmpty()) return null
        for (s in songs.take(5)) embedded(context, s.id)?.let { return it }
        val first = songs.first()
        val artist = first.albumArtist.ifBlank { first.artist }
        val candidates = ArrayList<MusicPlayer.Track>()
        index.album(first.album, artist)?.let { candidates += it }
        index.albumBySongs(songs)?.let { candidates += it }
        try {
            if (!CoverNames.isSingles(first.album)) {
                for (t in AlbumCopies.named(first.album, artist)) if (t.isZemer || t.isNetwork) candidates += t
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }
        val tried = HashSet<Long>()
        for (t in candidates) {
            // Songs of one album share its picture: ask once per album (a track without an album id is asked on its own).
            if (!tried.add(if (t.albumId != 0L) t.albumId else t.id)) continue
            fromTrack(context, t)?.let { return it }
            // That song has no picture: the album's other songs may have it.
            if (t.isZemer) for (other in index.sameAlbumAs(t).take(SIBLINGS)) fromTrack(context, other)?.let { return it }
        }
        for (s in songs.take(5)) thumbnail(context, s.id)?.let { return it }
        return null
    }

    /** The picture of [t] (saved on the tablet when it was fetched before, else fetched once and saved). */
    private suspend fun fromTrack(context: Context, t: MusicPlayer.Track): Bitmap? {
        val cache = !CoverNames.isSingles(t.album) && t.albumId != 0L
        if (cache) ArtDiskCache.load(context, t.albumId, ArtDiskCache.MAX_PX)?.let { return it }
        val b = try {
            MusicPlayer.art(context, t, ArtDiskCache.MAX_PX)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        if (b != null && cache) ArtDiskCache.save(context, t.albumId, b)
        return b
    }

    private fun embedded(context: Context, id: Long): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id))
            r.embeddedPicture?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        } catch (_: Throwable) {
            null
        } finally {
            try { r.release() } catch (_: Throwable) {}
        }
    }

    private fun thumbnail(context: Context, id: Long): Bitmap? {
        if (Build.VERSION.SDK_INT < 29) return null
        return try {
            context.contentResolver.loadThumbnail(ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id), Size(1000, 1000), null)
        } catch (_: Throwable) {
            null
        }
    }
}
