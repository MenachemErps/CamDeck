package app.camdeck.rip

import app.camdeck.data.AiKeys
import app.camdeck.data.AppSettings
import app.camdeck.util.EventLog
import kotlin.coroutines.cancellation.CancellationException

/**
 * What was found out about a disc. [needsConfirm] is true whenever the names did not come from an exact disc-ID match, so the
 * user looks at them before anything is saved on the network storage.
 */
data class Identified(val meta: AlbumMeta, val cover: RipCover?, val coverNote: String, val needsConfirm: Boolean)

/**
 * Finds the album for a disc, cheapest and most certain first:
 *  1. MusicBrainz by the disc's own ID (an exact match: no AI, no photo needed, no question asked);
 *  2. the photo, read by the AI, then looked up on MusicBrainz by name for the real track list and the front cover;
 *  3. what the AI read from the photo, or nothing (the user types the names).
 * The AI can't fetch pictures, so the front cover always comes from the Cover Art Archive, with the user's own photo as the
 * fallback.
 */
object Identify {
    /** The release that has the right number of tracks, else the first one. */
    fun pick(releases: List<MusicBrainz.Release>, trackCount: Int): MusicBrainz.Release? =
        releases.firstOrNull { it.tracks.size == trackCount } ?: releases.firstOrNull()

    /** A search hit is only trusted when it scores well and has exactly as many tracks as the disc. */
    fun pickHit(hits: List<MusicBrainz.Hit>, trackCount: Int): MusicBrainz.Hit? =
        hits.filter { it.score >= 60 }.firstOrNull { it.trackCount == trackCount }

    private fun metaOf(r: MusicBrainz.Release, source: MetaSource, note: String) = AlbumMeta(
        artist = r.artist, album = r.title, year = r.year, tracks = r.tracks, mbid = r.mbid, releaseGroup = r.releaseGroup,
        discNumber = r.discNumber, discCount = r.discCount, source = source, note = note,
    )

    private suspend fun coverFor(r: MusicBrainz.Release): Pair<RipCover?, String> =
        try {
            val c = MusicBrainz.cover(r.mbid, r.releaseGroup)
            if (c != null) c to "Cover Art Archive" else null to ""
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EventLog.log("Rip", "Cover art lookup failed: ${e.javaClass.simpleName}")
            null to ""
        }

    private fun photoCover(photo: ByteArray): RipCover {
        val (w, h) = PhotoPrep.bounds(photo)
        return RipCover("image/jpeg", photo, w, h)
    }

    suspend fun forDisc(s: AppSettings, audio: List<TocTrack>, discId: String?, photo: ByteArray?): Identified {
        val n = audio.size
        val notes = ArrayList<String>()

        // 1. The disc's own ID.
        if (discId != null) {
            try {
                val releases = MusicBrainz.byDiscId(discId)
                val r = pick(releases, n)
                if (r != null) {
                    val (cover, coverNote) = coverFor(r)
                    val note = if (releases.size > 1) "${releases.size} releases share this disc; the first one that fits was used." else ""
                    return Identified(metaOf(r, MetaSource.DISC_ID, note), cover, coverNote, false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                EventLog.log("Rip", "MusicBrainz disc lookup failed: ${e.javaClass.simpleName}")
                notes += "MusicBrainz couldn't be reached."
            }
        }

        // 2. The photo, read by the AI.
        var guess: AiVision.Guess? = null
        if (photo != null) {
            if (AiKeys.hasAny(s)) {
                try {
                    guess = AiVision.identifyPhoto(s, photo, n)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    notes += "The AI couldn't read the photo: " + AiKeys.scrub(e.message ?: "error", s)
                }
            } else {
                notes += "No AI key is set up, so the photo wasn't read."
            }
        } else {
            notes += "The disc isn't on MusicBrainz and no photo was taken."
        }
        val myPhoto = photo?.let { photoCover(it) }

        if (guess != null && guess.usable) {
            val sure = guess.confidence.ifBlank { "unknown" }
            try {
                val hit = pickHit(MusicBrainz.search(guess.artist, guess.album), n)
                val r = if (hit != null) MusicBrainz.release(hit.mbid, null) else null
                if (r != null) {
                    val (cover, coverNote) = coverFor(r)
                    val note = "Matched on MusicBrainz from your photo ($sure confidence). Check the names."
                    return Identified(metaOf(r, MetaSource.SEARCH, note), cover ?: myPhoto, if (cover != null) coverNote else if (myPhoto != null) "Your photo" else "", true)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                EventLog.log("Rip", "MusicBrainz search failed: ${e.javaClass.simpleName}")
                notes += "MusicBrainz couldn't be reached."
            }
            // No match: keep what the AI read, with its track list only when it has the right length.
            val tracks = if (guess.tracks.size == n) guess.tracks else emptyList()
            val note = "Read from your photo ($sure confidence); not found on MusicBrainz." + (if (guess.notes.isNotBlank()) " " + guess.notes else "")
            val meta = AlbumMeta(artist = guess.artist, album = guess.album, year = guess.year, tracks = tracks, source = MetaSource.PHOTO, note = note)
            return Identified(meta, myPhoto, if (myPhoto != null) "Your photo" else "", true)
        }

        // 3. Nothing found.
        if (guess != null && guess.notes.isNotBlank()) notes += guess.notes
        val note = notes.joinToString(" ").ifBlank { "The album wasn't recognised." }
        return Identified(AlbumMeta(source = MetaSource.NONE, note = note), myPhoto, if (myPhoto != null) "Your photo" else "", true)
    }
}
