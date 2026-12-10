package app.camdeck.rip

import app.camdeck.util.HttpException
import app.camdeck.util.NetBudget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Looks albums up on MusicBrainz (names and track lists) and the Cover Art Archive (front covers). Both are free community
 * services. MusicBrainz asks for at most one request a second and a User-Agent, so every call waits its turn here, and
 * like the other background requests each waits for the camera video to settle first.
 */
object MusicBrainz {
    data class Release(
        val mbid: String,
        val title: String,
        val artist: String,
        val year: String,
        val tracks: List<String>,
        val discNumber: Int,
        val discCount: Int,
        val releaseGroup: String,
    )

    data class Hit(val mbid: String, val title: String, val artist: String, val year: String, val trackCount: Int, val score: Int)

    private val SECURE = "https" + ":" + "//"
    private val API = SECURE + listOf("musicbrainz", "org").joinToString(".") + "/ws/2/"
    private val ART = SECURE + listOf("coverartarchive", "org").joinToString(".") + "/"
    private val gate = Mutex()
    private var lastCall = 0L

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    /** The answer text, or null when MusicBrainz doesn't know it (404). One retry after a 503, which is how it says "slow down". */
    private suspend fun fetch(path: String): String? = gate.withLock {
        val wait = lastCall + 1_100L - System.currentTimeMillis()
        if (wait > 0) delay(wait)
        NetBudget.awaitQuiet()
        try {
            var attempt = 0
            var result: String? = null
            while (true) {
                try {
                    result = String(withContext(Dispatchers.IO) { RipHttp.get(API + path, "application/json") }, Charsets.UTF_8)
                    break
                } catch (e: HttpException) {
                    if (e.code == 404) break
                    if (e.code == 503 && attempt == 0) {
                        attempt++
                        delay(3_000)
                        continue
                    }
                    throw e
                }
            }
            result
        } finally {
            lastCall = System.currentTimeMillis()
        }
    }

    // ------------------------------------------------------------ lookups

    /** Releases that carry this disc ID (usually one; a disc pressed for several markets can match more). */
    suspend fun byDiscId(discId: String): List<Release> {
        val body = fetch("discid/" + enc(discId) + "?fmt=json&inc=recordings+artist-credits+release-groups") ?: return emptyList()
        return parseReleases(JSONObject(body), discId)
    }

    /** Releases whose name and artist match; only a short list, best first. */
    suspend fun search(artist: String, album: String): List<Hit> {
        val q = buildString {
            append("release:\"").append(esc(album)).append('"')
            if (artist.isNotBlank()) append(" AND artist:\"").append(esc(artist)).append('"')
        }
        val body = fetch("release/?query=" + enc(q) + "&fmt=json&limit=8") ?: return emptyList()
        return parseHits(JSONObject(body))
    }

    /** One release with its track list. [discId] picks the right disc of a multi-disc release. */
    suspend fun release(mbid: String, discId: String?): Release? {
        val body = fetch("release/" + enc(mbid) + "?fmt=json&inc=recordings+artist-credits+release-groups") ?: return null
        return parseRelease(JSONObject(body), discId)
    }

    /** The front cover from the Cover Art Archive: the release's own, then its release group's. Null when there is none. */
    suspend fun cover(mbid: String, releaseGroup: String): RipCover? {
        val paths = ArrayList<String>()
        if (mbid.isNotBlank()) paths += "release/" + enc(mbid) + "/front-500"
        if (releaseGroup.isNotBlank()) paths += "release-group/" + enc(releaseGroup) + "/front-500"
        for (p in paths) {
            try {
                NetBudget.awaitQuiet()
                val bytes = withContext(Dispatchers.IO) { RipHttp.get(ART + p, "image/*", maxBytes = 6 * 1024 * 1024) }
                val mime = PhotoPrep.sniff(bytes) ?: continue
                val (w, h) = PhotoPrep.bounds(bytes)
                return RipCover(mime, bytes, w, h)
            } catch (e: HttpException) {
                if (e.code != 404) throw e
            }
        }
        return null
    }

    // ------------------------------------------------------------ parsing (no network, so it can be tested)

    private fun esc(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun str(o: JSONObject?, key: String): String = if (o == null || o.isNull(key)) "" else o.optString(key).trim()

    private fun year(date: String): String {
        val y = date.take(4)
        return if (y.length == 4 && y.all { it.isDigit() }) y else ""
    }

    /** "A & B": each credited name followed by its join phrase. */
    fun credit(a: JSONArray?): String {
        if (a == null) return ""
        val sb = StringBuilder()
        for (i in 0 until a.length()) {
            val c = a.optJSONObject(i) ?: continue
            sb.append(str(c, "name").ifBlank { str(c.optJSONObject("artist"), "name") })
            sb.append(if (c.isNull("joinphrase")) "" else c.optString("joinphrase"))
        }
        return sb.toString().trim()
    }

    fun parseReleases(o: JSONObject, discId: String?): List<Release> {
        val arr = o.optJSONArray("releases") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { parseRelease(arr.optJSONObject(it), discId) }
    }

    fun parseRelease(o: JSONObject?, discId: String?): Release? {
        if (o == null) return null
        val mbid = str(o, "id")
        if (mbid.isEmpty()) return null
        val media = o.optJSONArray("media") ?: JSONArray()
        var chosen: JSONObject? = null
        if (discId != null) {
            for (i in 0 until media.length()) {
                val m = media.optJSONObject(i) ?: continue
                val discs = m.optJSONArray("discs") ?: continue
                if ((0 until discs.length()).any { str(discs.optJSONObject(it), "id") == discId }) {
                    chosen = m
                    break
                }
            }
        }
        if (chosen == null) chosen = media.optJSONObject(0)
        val tracks = ArrayList<String>()
        val list = chosen?.optJSONArray("tracks")
        if (list != null) {
            for (i in 0 until list.length()) {
                val t = list.optJSONObject(i) ?: continue
                tracks += str(t, "title").ifBlank { str(t.optJSONObject("recording"), "title") }
            }
        }
        return Release(
            mbid = mbid,
            title = str(o, "title"),
            artist = credit(o.optJSONArray("artist-credit")),
            year = year(str(o, "date")),
            tracks = tracks,
            discNumber = chosen?.optInt("position", 1)?.coerceAtLeast(1) ?: 1,
            discCount = media.length().coerceAtLeast(1),
            releaseGroup = str(o.optJSONObject("release-group"), "id"),
        )
    }

    fun parseHits(o: JSONObject): List<Hit> {
        val arr = o.optJSONArray("releases") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val r = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = str(r, "id")
            if (id.isEmpty()) null
            else Hit(id, str(r, "title"), credit(r.optJSONArray("artist-credit")), year(str(r, "date")), r.optInt("track-count", 0), r.optInt("score", 0))
        }
    }
}
