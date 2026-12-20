package app.camdeck.spotify

import org.json.JSONArray
import org.json.JSONObject

/** The tracks of one album as they were saved: the time they were read (wall clock) and the approved rows. */
data class SavedTracks(val fetchedAtMs: Long, val rows: List<TrackRow>)

/**
 * One saved copy of an artist: its approved albums and the approved tracks of the albums that were opened. [signature] is the
 * approved artist list the rows were filtered with (see [SpotifyCopies.signature]).
 */
data class SavedCopy(
    val signature: String,
    val fetchedAtMs: Long,
    val albums: List<AlbumRow>,
    val tracks: Map<String, SavedTracks>,
)

/**
 * The saved form of the library lists (section 11.5), so a screen that was opened before shows at once. Pure: no Android, no clock.
 *
 * Only approved rows are ever written, because the caller only has approved rows. The reading side doesn't trust the file anyway:
 * a row that is not shaped like Spotify's data (an id that isn't 22 letters and digits, a song address that isn't a track) is
 * dropped, and a copy filtered with a different approved list than the current one is ignored by the caller through [signature].
 *
 * Nothing in here throws on bad input and nothing logs.
 */
object SpotifyCopies {
    /** Each artist has one saved entry under this prefix and the artist's id. */
    private const val ENTRY_PREFIX = "spotify_lib_"

    /** The list of artist ids that have a saved entry, kept because the saved settings can't be searched by prefix. */
    const val INDEX_KEY = "spotify_lib_index"

    /** An entry longer than this (about 200 KB) is not saved; it stays in memory only. */
    private const val MAX_ENTRY_CHARS = 200_000

    /** The format number of an entry. A different one is ignored, so a later change of format can't mix up old and new. */
    private const val FORMAT = 1

    /** The settings key of the saved entry of [artistId]. */
    fun key(artistId: String): String = ENTRY_PREFIX + artistId

    /**
     * A short text that stands for an approved artist list: the ids sorted and joined. The same list in any order gives the same
     * text, and any other list gives another text, so a copy made with a different list is never taken for a current one.
     */
    fun signature(approved: Set<String>): String = approved.sorted().joinToString(",")

    /** The saved text of [copy], or null when it would be longer than about 200 KB. */
    fun encode(copy: SavedCopy): String? {
        return try {
            val albums = JSONArray()
            copy.albums.forEach { albums.put(JSONObject().put("i", it.id).put("n", it.name).put("r", it.art)) }
            val tracks = JSONObject()
            for ((albumId, saved) in copy.tracks) {
                val rows = JSONArray()
                saved.rows.forEach {
                    rows.put(
                        JSONObject().put("i", it.id).put("n", it.name).put("u", it.uri)
                            .put("o", it.no).put("d", it.disc).put("m", it.durationMs),
                    )
                }
                tracks.put(albumId, JSONObject().put("t", saved.fetchedAtMs).put("r", rows))
            }
            val text = JSONObject()
                .put("v", FORMAT)
                .put("s", copy.signature)
                .put("t", copy.fetchedAtMs)
                .put("a", albums)
                .put("k", tracks)
                .toString()
            if (text.length > MAX_ENTRY_CHARS) null else text
        } catch (_: Exception) {
            null
        }
    }

    /** The copy in [text], or null when there is none or it can't be read. Rows that are not shaped like Spotify's data are dropped. */
    fun decode(text: String?): SavedCopy? {
        if (text.isNullOrBlank()) return null
        return try {
            val o = JSONObject(text)
            if (o.optInt("v", 0) != FORMAT) return null
            val albums = ArrayList<AlbumRow>()
            val rows = o.optJSONArray("a") ?: JSONArray()
            for (i in 0 until rows.length()) {
                val r = rows.optJSONObject(i) ?: continue
                val id = str(r, "i")
                val name = str(r, "n")
                if (!SpotifyRules.isValidId(id) || name.isBlank()) continue
                albums.add(AlbumRow(id, name, str(r, "r")))
            }
            val tracks = LinkedHashMap<String, SavedTracks>()
            val k = o.optJSONObject("k")
            if (k != null) {
                val ids = k.keys()
                while (ids.hasNext()) {
                    val albumId = ids.next()
                    if (!SpotifyRules.isValidId(albumId)) continue
                    val entry = k.optJSONObject(albumId) ?: continue
                    tracks[albumId] = SavedTracks(entry.optLong("t", 0L), trackRows(entry.optJSONArray("r")))
                }
            }
            SavedCopy(str(o, "s"), o.optLong("t", 0L), albums, tracks)
        } catch (_: Exception) {
            null
        }
    }

    /** The saved text of the list of artist ids that have an entry. */
    fun encodeIndex(ids: Set<String>): String = JSONArray(ids.sorted()).toString()

    /** The artist ids in a saved index text; anything that isn't a valid id is left out. Empty when there is none or it can't be read. */
    fun decodeIndex(text: String?): Set<String> {
        if (text.isNullOrBlank()) return emptySet()
        return try {
            val arr = JSONArray(text)
            val out = LinkedHashSet<String>()
            for (i in 0 until arr.length()) {
                val id = if (arr.isNull(i)) "" else arr.optString(i, "")
                if (SpotifyRules.isValidId(id)) out.add(id)
            }
            out
        } catch (_: Exception) {
            emptySet()
        }
    }

    private fun trackRows(arr: JSONArray?): List<TrackRow> {
        if (arr == null) return emptyList()
        val out = ArrayList<TrackRow>()
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            val id = str(r, "i")
            val name = str(r, "n")
            val uri = str(r, "u")
            if (!SpotifyRules.isValidId(id) || name.isBlank() || !SpotifyRules.isTrackUri(uri)) continue
            out.add(TrackRow(id, name, uri, r.optInt("o", 0), r.optInt("d", 1), r.optLong("m", 0L)))
        }
        return out
    }

    /** The text of a field, or "" when it is missing or JSON null (Android turns a JSON null into the text "null" otherwise). */
    private fun str(o: JSONObject, key: String): String = if (o.isNull(key)) "" else o.optString(key, "")
}
