package app.camdeck.spotify

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Where Spotify lives. Every host is built from pieces so that no upload tool can rewrite a web address into a placeholder
 * (AGENTS.md, "Web addresses in source files").
 */
object SpotifyHosts {
    val ACCOUNTS: String = "https://" + listOf("accounts", "spotify", "com").joinToString(".")
    val API: String = "https://" + listOf("api", "spotify", "com").joinToString(".") + "/v1"

    /** Registered in the Spotify dashboard. Not a web address, but built from pieces anyway. */
    val REDIRECT: String = "camdeck-spotify" + "://" + "callback"

    /** The only three permissions CamDeck asks for. Nothing that reads the library, the account or the listening history. */
    val SCOPES: List<String> = listOf("user-read-playback-state", "user-modify-playback-state", "user-read-currently-playing")
}

/** An approved artist, as shown in lists. */
data class ArtistRow(val id: String, val name: String, val thumb: String)

/** An album of an approved artist, only ever built after every credited artist was checked. */
data class AlbumRow(val id: String, val name: String, val art: String)

/** A song of an approved album, only ever built after every credited artist was checked. */
data class TrackRow(val id: String, val name: String, val uri: String, val no: Int, val disc: Int, val durationMs: Long)

/**
 * What is playing right now. It is only ever built for a track that passed every check in [SpotifyRules.judge], so anything in
 * here may be shown on screen. Nothing else may be.
 */
data class Playing(
    val trackId: String, val title: String, val artists: String, val album: String, val art: String,
    val isPlaying: Boolean, val progressMs: Long, val durationMs: Long, val shuffle: Boolean, val repeat: String,
)

/** What [SpotifyRules.judge] makes of one answer from the player. */
enum class Verdict { IDLE, OTHER_DEVICE, ALLOWED, BLOCKED }

/** [mustPause] is true only when something not approved is actually playing right now. */
data class Decision(val verdict: Verdict, val playing: Playing? = null, val mustPause: Boolean = false)

/** The answer of the token call. [refresh] is null when Spotify didn't send a new one (keep the old one). */
data class Tokens(val access: String, val refresh: String?, val expiresInSec: Int)

/** What the poll loop does about one [Decision]. */
enum class Action { NONE, PAUSE }

/** How an optimistic play request ends (or stays pending) when the next check arrives. */
enum class PendingResult { WAIT, STARTED, BLOCKED, TIMED_OUT }

/**
 * Every decision about Spotify that doesn't need Android, so every one of them can be tested on a computer. The approval is by
 * Spotify artist id, never by name. Anything unclear (a missing id, an ad, a podcast, a local file, a parse error) is not
 * approved: the default is deny.
 *
 * Nothing in here throws on bad input, and nothing in here logs.
 */
object SpotifyRules {
    private val ID = Regex("^[0-9A-Za-z]{22}$")
    private val ARTIST_URI = Regex("^spotify:artist:([0-9A-Za-z]{22})$")
    private val ARTIST_LINK = Regex("artist/([0-9A-Za-z]{22})")

    /** What every playable track address starts with. Episodes and anything else are refused. */
    private const val TRACK_URI_PREFIX = "spotify:track:"

    /** Cover sizes asked for (the smallest picture at least this wide): artist thumbnails and album tiles. */
    private const val ARTIST_ART_MIN_WIDTH = 160
    private const val ALBUM_ART_MIN_WIDTH = 300

    /** The size of the cover on the now-playing bar of the main player view. */
    private const val PLAYING_ART_MIN_WIDTH = 300

    /** Poll timing (section 11.4): quick right after a command, back to the 2 second safety rhythm after a few seconds. */
    private const val POLL_FAST_MS = 350L
    private const val POLL_MEDIUM_MS = 700L
    private const val POLL_SLOW_MS = 2_000L
    private const val FAST_WINDOW_MS = 1_500L
    private const val MEDIUM_WINDOW_MS = 4_000L

    /** Refresh the access token quietly when less than this is left, so a tap never waits for a refresh. */
    private const val REFRESH_AHEAD_MS = 300_000L

    /** Failure wait: 2 s, 4 s, 8 s, 16 s, then 30 s at most. */
    private const val BACKOFF_BASE_MS = 2_000L
    private const val BACKOFF_MAX_MS = 30_000L
    private const val BACKOFF_MAX_SHIFT = 4

    /** A track address exactly: the prefix and a 22-character id. */
    private val TRACK_URI = Regex("^spotify:track:[0-9A-Za-z]{22}$")

    /** A play request holds at most this many songs (Spotify's limit). When the list is longer, a window around the chosen song is sent. */
    private const val MAX_PLAY_URIS = 100

    /** When the list is longer than the limit, the window starts this many songs before the chosen one, so "previous" still has something to go back to. */
    private const val PLAY_LOOKBEHIND = 10

    /** A 429 is waited out only when Spotify asks for this many seconds or fewer (a longer wait would freeze a button for nothing). */
    private const val MAX_RATE_WAIT_SEC = 30

    /** A saved list is quietly loaded again when it is older than this (24 hours). */
    private const val COPY_MAX_AGE_MS = 24L * 60L * 60L * 1000L

    /** True for a Spotify id: exactly 22 letters and digits. Never throws. */
    fun isValidId(id: String?): Boolean = id != null && ID.matches(id)

    /**
     * An artist id from pasted text: "spotify:artist:ID", any link containing "/artist/ID", or a bare 22-character id.
     * Null for anything else (a track, an album, a playlist, nonsense). Never throws.
     */
    fun artistIdFrom(text: String): String? {
        val t = text.trim()
        ARTIST_URI.matchEntire(t)?.let { return it.groupValues[1] }
        if (ID.matches(t)) return t
        return ARTIST_LINK.find(t)?.groupValues?.get(1)
    }

    /**
     * Default deny: false for an empty list, a null, a blank, or a malformed id, or any id not in [approved]. A track is allowed
     * only when this is true for every artist credited on it.
     */
    fun allowed(artistIds: List<String?>, approved: Set<String>): Boolean =
        artistIds.isNotEmpty() && artistIds.all { it != null && isValidId(it) && it in approved }

    /** URLEncoder.encode(v, "UTF-8") with "+" replaced by "%20". A real plus sign was already turned into "%2B" by the encoder. */
    fun enc(v: String): String = URLEncoder.encode(v, "UTF-8").replace("+", "%20")

    /** The page the person signs in on (PKCE: no client secret exists anywhere). Every name and value goes through [enc]. */
    fun authorizeUrl(clientId: String, challenge: String, state: String): String {
        val params = listOf(
            "client_id" to clientId,
            "response_type" to "code",
            "redirect_uri" to SpotifyHosts.REDIRECT,
            "code_challenge_method" to "S256",
            "code_challenge" to challenge,
            "state" to state,
            "scope" to SpotifyHosts.SCOPES.joinToString(" "),
        )
        return SpotifyHosts.ACCOUNTS + "/authorize?" + params.joinToString("&") { enc(it.first) + "=" + enc(it.second) }
    }

    /**
     * The answer of the token call. The access token is required; the refresh token may be missing, JSON null or blank (then null:
     * keep the old one); the lifetime defaults to 3600 seconds. Null on anything else. Never throws, and never puts the body into
     * a message.
     */
    fun parseTokens(body: String): Tokens? {
        return try {
            val o = JSONObject(body)
            val access = str(o, "access_token")
            if (access.isBlank()) return null
            val refresh = str(o, "refresh_token").ifBlank { null }
            Tokens(access, refresh, o.optInt("expires_in", 3600))
        } catch (_: Exception) {
            null
        }
    }

    /** One artist, from "GET /artists/{id}". Null when the id is not a valid id or the name is blank. Never throws. */
    fun parseArtist(body: String): ArtistRow? =
        try {
            artistRow(JSONObject(body))
        } catch (_: Exception) {
            null
        }

    /** The artists of a search answer (admin screen only), invalid ones skipped. Never throws. */
    fun parseArtistSearch(body: String): List<ArtistRow> {
        return try {
            val items = JSONObject(body).optJSONObject("artists")?.optJSONArray("items") ?: return emptyList()
            val out = ArrayList<ArtistRow>()
            for (i in 0 until items.length()) {
                val row = items.optJSONObject(i)?.let { artistRow(it) } ?: continue
                out.add(row)
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Albums listed only when album.artists are ALL approved. Same album name (case-insensitive, trimmed) only once, first one wins
     * (an album that was dropped as unapproved doesn't use up its name). An item without an id or a name is skipped. Never throws.
     */
    fun parseAlbums(body: String, approved: Set<String>): List<AlbumRow> {
        return try {
            val items = JSONObject(body).optJSONArray("items") ?: return emptyList()
            val seen = HashSet<String>()
            val out = ArrayList<AlbumRow>()
            for (i in 0 until items.length()) {
                val a = items.optJSONObject(i) ?: continue
                val id = str(a, "id")
                val name = str(a, "name")
                if (id.isBlank() || name.isBlank()) continue
                if (!allowed(artistIds(a.optJSONArray("artists")), approved)) continue
                if (!seen.add(name.trim().lowercase())) continue
                out.add(AlbumRow(id, name, pickImage(a.optJSONArray("images"), ALBUM_ART_MIN_WIDTH)))
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Tracks listed only when type == "track", not is_local, the address is a track address, and the artists are ALL approved.
     * Sorted by disc, then track number. An item without an id, a name or an address is skipped. Never throws.
     */
    fun parseTracks(body: String, approved: Set<String>): List<TrackRow> {
        return try {
            val items = JSONObject(body).optJSONArray("items") ?: return emptyList()
            val out = ArrayList<TrackRow>()
            for (i in 0 until items.length()) {
                val t = items.optJSONObject(i) ?: continue
                if (str(t, "type") != "track") continue
                if (t.optBoolean("is_local", false)) continue
                val id = str(t, "id")
                val name = str(t, "name")
                val uri = str(t, "uri")
                if (id.isBlank() || name.isBlank() || !uri.startsWith(TRACK_URI_PREFIX)) continue
                if (!allowed(artistIds(t.optJSONArray("artists")), approved)) continue
                out.add(TrackRow(id, name, uri, t.optInt("track_number", 0), t.optInt("disc_number", 1), t.optLong("duration_ms", 0L)))
            }
            out.sortedWith(compareBy<TrackRow>({ it.disc }, { it.no }))
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** True when the page has another page after it: "next" is present and not JSON null. False on a parse error. Never throws. */
    fun hasNext(body: String): Boolean =
        try {
            !JSONObject(body).isNull("next")
        } catch (_: Exception) {
            false
        }

    /**
     * Image url: the smallest one at least [minWidth] wide, else the largest one, else "". An image without a url is ignored; one
     * without a width counts as 0 wide. When two are equally wide the first one wins. Never throws.
     */
    fun pickImage(images: JSONArray?, minWidth: Int): String {
        if (images == null) return ""
        var enough = ""
        var enoughWidth = Int.MAX_VALUE
        var largest = ""
        var largestWidth = -1
        for (i in 0 until images.length()) {
            val img = images.optJSONObject(i) ?: continue
            val url = str(img, "url")
            if (url.isBlank()) continue
            val w = img.optInt("width", 0)
            if (w >= minWidth && w < enoughWidth) {
                enough = url
                enoughWidth = w
            }
            if (w > largestWidth) {
                largest = url
                largestWidth = w
            }
        }
        return if (enough.isNotEmpty()) enough else largest
    }

    /**
     * The heart of the project: is what the player reports allowed to keep playing on THIS tablet? [body] is the text of
     * "GET /me/player" (empty for the 204 answer). The steps run in this order and the first one that applies decides:
     *
     * 1. A blank body means nothing is active: [Verdict.IDLE].
     * 2. A body that can't be read is [Verdict.BLOCKED] with [Decision.mustPause] (pausing the tablet's device when nothing plays is harmless).
     * 3-4. Not the chosen device (by id or, failing that, by name): [Verdict.OTHER_DEVICE]. Someone else's phone is never touched.
     * 5-6. No item (an ad, say): blocked and pausing if it plays, else idle.
     * 8. Anything that is not a track, and any local file, is blocked.
     * 9-10. Every credited artist, and every artist of the album, must be approved, or it is blocked.
     * 11. Only then is a [Playing] built, which is the only thing the screen may ever show.
     *
     * Never throws. Never logs.
     */
    fun judge(body: String, approved: Set<String>, deviceId: String, deviceName: String): Decision {
        // Step 1.
        if (body.isBlank()) return Decision(Verdict.IDLE)
        // Step 2.
        val o = try {
            JSONObject(body)
        } catch (_: Exception) {
            return Decision(Verdict.BLOCKED, mustPause = true)
        }
        // Step 3. str() checks isNull first: on Android optString of a JSON null is the text "null".
        val device = o.optJSONObject("device")
        val devId = str(device, "id")
        val devName = str(device, "name")
        // Step 4.
        val mine = (deviceId.isNotBlank() && devId == deviceId) || (deviceName.isNotBlank() && devName == deviceName)
        if (!mine) return Decision(Verdict.OTHER_DEVICE)
        // Step 5.
        val isPlaying = o.optBoolean("is_playing", false)
        // Step 6.
        val item = o.optJSONObject("item")
        if (item == null) return if (isPlaying) Decision(Verdict.BLOCKED, mustPause = true) else Decision(Verdict.IDLE)
        // Step 7.
        val blocked = Decision(Verdict.BLOCKED, mustPause = isPlaying)
        // Step 8.
        if (str(item, "type") != "track") return blocked
        if (item.optBoolean("is_local", false)) return blocked
        // Step 9.
        if (!allowed(artistIds(item.optJSONArray("artists")), approved)) return blocked
        // Step 10.
        val album = item.optJSONObject("album") ?: return blocked
        if (!allowed(artistIds(album.optJSONArray("artists")), approved)) return blocked
        // Step 11.
        val names = ArrayList<String>()
        val artists = item.optJSONArray("artists")
        if (artists != null) {
            for (i in 0 until artists.length()) {
                val n = str(artists.optJSONObject(i), "name")
                if (n.isNotBlank()) names.add(n)
            }
        }
        return Decision(
            Verdict.ALLOWED,
            Playing(
                trackId = str(item, "id"),
                title = str(item, "name"),
                artists = names.joinToString(", "),
                album = str(album, "name"),
                art = pickImage(album.optJSONArray("images"), PLAYING_ART_MIN_WIDTH),
                isPlaying = isPlaying,
                progressMs = o.optLong("progress_ms", 0L),
                durationMs = item.optLong("duration_ms", 0L),
                shuffle = o.optBoolean("shuffle_state", false),
                repeat = str(o, "repeat_state").ifBlank { "off" },
            ),
        )
    }

    /**
     * The one decision the poll loop makes about pausing: pause when something not approved plays ([Decision.mustPause]), or when
     * the Shabbos / Yom Tov lock is on and anything at all plays on the tablet. The loop calls this and nothing else to decide.
     */
    fun actionFor(d: Decision, locked: Boolean): Action =
        if (d.mustPause || (locked && d.playing?.isPlaying == true)) Action.PAUSE else Action.NONE

    /** True while a token with this expiry is good enough to use: more than [skewMs] left. */
    fun isFresh(expiresAtMs: Long, nowMs: Long, skewMs: Long = 60_000L): Boolean = expiresAtMs - nowMs > skewMs

    /** True when it is time to refresh quietly in the background: less than 5 minutes left (or already past). */
    fun shouldRefreshAhead(expiresAtMs: Long, nowMs: Long): Boolean = expiresAtMs - nowMs < REFRESH_AHEAD_MS

    /**
     * How long to wait before the next check of what is playing: 350 ms during the first 1.5 s after a command, 700 ms until 4 s,
     * then 2000 ms. Never more than 2000, because the safety gate depends on it. A negative input counts as 0.
     */
    fun nextPollDelayMs(sinceCommandMs: Long): Long {
        val t = sinceCommandMs.coerceAtLeast(0L)
        return when {
            t < FAST_WINDOW_MS -> POLL_FAST_MS
            t < MEDIUM_WINDOW_MS -> POLL_MEDIUM_MS
            else -> POLL_SLOW_MS
        }
    }

    /** The wait after [failures] failures in a row: 2000 * 2^(failures - 1), at most 30000. Zero or fewer failures gives 0. */
    fun backoffMs(failures: Int): Long {
        if (failures <= 0) return 0L
        return minOf(BACKOFF_BASE_MS shl (failures - 1).coerceAtMost(BACKOFF_MAX_SHIFT), BACKOFF_MAX_MS)
    }

    /**
     * Where the progress bar is now, worked out locally between two checks. While playing: progress plus the time since it was
     * read, at most [durationMs] (when the length is known, i.e. above 0). While paused: the progress as read. Never negative.
     */
    fun interpolateProgress(progressMs: Long, readAtMs: Long, nowMs: Long, durationMs: Long, playing: Boolean): Long {
        val base = progressMs.coerceAtLeast(0L)
        if (!playing) return base
        val total = base + (nowMs - readAtMs).coerceAtLeast(0L)
        return if (durationMs > 0L) minOf(total, durationMs) else total
    }

    /**
     * An answer is stale when a command started or finished while it was being fetched, or one is still running. Acting on a stale
     * answer could pause the song the person just asked for, because the answer still describes the song before the command.
     */
    fun isStale(epochBefore: Int, epochAfter: Int, commandsInFlight: Int): Boolean = epochBefore != epochAfter || commandsInFlight > 0

    /** The optimistic display and stopped notice each last at most eight seconds. */
    const val NOTICE_MS = 8_000L

    /** An old approved song (or the requested song still paused) is not confirmation of a new play. Never throws. */
    fun pendingResult(trackId: String, tappedAtMs: Long, nowMs: Long, decision: Decision?): PendingResult = when {
        decision?.verdict == Verdict.BLOCKED -> PendingResult.BLOCKED
        decision?.verdict == Verdict.ALLOWED && decision.playing?.let { it.trackId == trackId && it.isPlaying } == true -> PendingResult.STARTED
        nowMs - tappedAtMs >= NOTICE_MS -> PendingResult.TIMED_OUT
        else -> PendingResult.WAIT
    }

    /** Refuse a guessed, malformed or duplicate queue row rather than silently changing the requested position. */
    fun areLibraryRows(rows: List<TrackRow>): Boolean =
        rows.isNotEmpty() && rows.all { isTrackUri(it.uri) && it.uri == "spotify:track:" + it.id } &&
            rows.map { it.uri }.distinct().size == rows.size

    /**
     * The id the active device has now, when it carries the saved tablet's name but not the saved id: the Spotify app on the tablet
     * registered again (reinstall, cleared data) and got a new id. Null when nothing is active, there is no saved id or name, the id is
     * the saved one, the name differs or the body can't be read. This only reports the change; [judge] still treats that device as
     * [Verdict.OTHER_DEVICE], and the caller may adopt the new id only when it is the one unique device of that name. Never throws.
     */
    fun renamedDeviceId(body: String, deviceId: String, deviceName: String): String? {
        if (deviceId.isBlank() || deviceName.isBlank() || body.isBlank()) return null
        return try {
            val device = JSONObject(body).optJSONObject("device")
            val id = str(device, "id")
            if (id.isNotBlank() && id != deviceId && str(device, "name") == deviceName) id else null
        } catch (_: Exception) {
            null
        }
    }

    /** A device name alone is safe to resolve only when it identifies exactly one distinct device. */
    fun uniqueDeviceId(devices: List<Pair<String, String>>, name: String): String? =
        devices.filter { name.isNotBlank() && it.second == name && it.first.isNotBlank() }
            .map { it.first }.distinct().singleOrNull()

    /** True for a playable track address exactly ("spotify:track:" and a 22-character id). Episodes, artists, local files and anything else are refused. Never throws. */
    fun isTrackUri(uri: String?): Boolean = uri != null && TRACK_URI.matches(uri)

    /**
     * [path] with [params] as its query string. A parameter whose value is blank is left out (so a blank device id is never sent), values
     * are encoded with [enc] and the names are used as given (they are our own fixed words). Without any parameter left, [path] is returned as it was.
     */
    fun withQuery(path: String, params: List<Pair<String, String>>): String {
        val parts = params.filter { it.second.isNotBlank() }.map { it.first + "=" + enc(it.second) }
        return if (parts.isEmpty()) path else path + "?" + parts.joinToString("&")
    }

    /**
     * The JSON body of a play request: `{"uris":[...],"offset":{"position":N}}`. Only valid track addresses are kept (an episode or a
     * local file never gets sent), and [position] counts in [uris] (a position outside the list counts as the nearest end). At most 100
     * songs are sent: a longer list is cut to a window that starts 10 songs before the chosen one. Null when no valid address is left.
     * Never throws.
     */
    fun playBody(uris: List<String>, position: Int): String? {
        if (uris.isEmpty()) return null
        val at = position.coerceIn(0, uris.size - 1)
        val valid = ArrayList<String>(uris.size)
        var before = 0
        for ((i, u) in uris.withIndex()) {
            if (!isTrackUri(u)) continue
            if (i < at) before++
            valid.add(u)
        }
        if (valid.isEmpty()) return null
        val chosen = before.coerceAtMost(valid.size - 1)
        val from = if (valid.size <= MAX_PLAY_URIS) 0 else (chosen - PLAY_LOOKBEHIND).coerceIn(0, valid.size - MAX_PLAY_URIS)
        val window = valid.subList(from, minOf(valid.size, from + MAX_PLAY_URIS))
        return try {
            JSONObject().put("uris", JSONArray(window)).put("offset", JSONObject().put("position", chosen - from)).toString()
        } catch (_: Exception) {
            null
        }
    }

    /** The devices of "GET /me/player/devices" as (id, name). A device without an id or a name is skipped (Spotify lists some without an id). Never throws. */
    fun parseDevices(body: String): List<Pair<String, String>> {
        return try {
            val items = JSONObject(body).optJSONArray("devices") ?: return emptyList()
            val out = ArrayList<Pair<String, String>>()
            for (i in 0 until items.length()) {
                val d = items.optJSONObject(i) ?: continue
                val id = str(d, "id")
                val name = str(d, "name")
                if (id.isBlank() || name.isBlank()) continue
                out.add(id to name)
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * How long to wait after a 429 whose `Retry-After` was [retryAfterSec] seconds: at least one second (the header can be missing,
     * which counts as 0), and null when Spotify asks for more than 30 seconds (then nobody waits; the caller shows "busy").
     */
    fun rateLimitWaitMs(retryAfterSec: Int): Long? =
        if (retryAfterSec > MAX_RATE_WAIT_SEC) null else maxOf(retryAfterSec, 1) * 1000L

    /** True when a saved list read at [fetchedAtMs] is due to be loaded again: older than 24 hours, or dated in the future (the clock was moved back). */
    fun copyIsOld(fetchedAtMs: Long, nowMs: Long): Boolean {
        val age = nowMs - fetchedAtMs
        return age < 0L || age > COPY_MAX_AGE_MS
    }

    /**
     * Albums from several pages as one list. An album id or an album name (trimmed, any case) that was already listed is dropped, so the
     * first one wins across pages the same way [parseAlbums] does inside one page.
     */
    fun mergeAlbums(pages: List<List<AlbumRow>>): List<AlbumRow> {
        val ids = HashSet<String>()
        val names = HashSet<String>()
        val out = ArrayList<AlbumRow>()
        for (page in pages) {
            for (a in page) {
                if (a.id in ids || a.name.trim().lowercase() in names) continue
                ids.add(a.id)
                names.add(a.name.trim().lowercase())
                out.add(a)
            }
        }
        return out
    }

    /**
     * The offset of the next page to ask for, or null when there is no next page: the answer said there is none ([hasNext] false), or
     * asking again would pass [limit] items.
     */
    fun nextPageOffset(offset: Int, pageSize: Int, hasNext: Boolean, limit: Int): Int? {
        val next = offset + pageSize
        return if (hasNext && next < limit) next else null
    }

    /** The text of a field, or "" when it is missing, JSON null or o itself is null. Checks isNull first (see [judge], step 3). */
    private fun str(o: JSONObject?, key: String): String = if (o == null || o.isNull(key)) "" else o.optString(key, "")

    /** The ids of a list of credited artists. A missing id, JSON null or an entry that isn't an object becomes null (which [allowed] refuses). */
    private fun artistIds(arr: JSONArray?): List<String?> {
        if (arr == null) return emptyList()
        val out = ArrayList<String?>(arr.length())
        for (i in 0 until arr.length()) {
            val a = arr.optJSONObject(i)
            out.add(if (a == null || a.isNull("id")) null else a.optString("id"))
        }
        return out
    }

    /** One artist from an object that has id, name and images. Null when the id is invalid or the name is blank. */
    private fun artistRow(o: JSONObject): ArtistRow? {
        val id = str(o, "id")
        val name = str(o, "name")
        if (!isValidId(id) || name.isBlank()) return null
        return ArtistRow(id, name, pickImage(o.optJSONArray("images"), ARTIST_ART_MIN_WIDTH))
    }
}

/**
 * Proof Key for Code Exchange (RFC 7636): the login without a client secret. The verifier stays on the tablet; only its hash goes
 * to Spotify with the sign-in page, and the verifier itself goes with the code exchange.
 */
object SpotifyPkce {
    private const val CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"

    /** 64 random characters from the unreserved set of RFC 7636. */
    fun newVerifier(rnd: SecureRandom = SecureRandom()): String = buildString { repeat(64) { append(CHARS[rnd.nextInt(CHARS.length)]) } }

    /** BASE64URL(SHA256(verifier)) without padding. */
    fun challenge(verifier: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    /** 32 hex characters, checked when the browser comes back so only a sign-in that CamDeck started is accepted. */
    fun newState(rnd: SecureRandom = SecureRandom()): String = ByteArray(16).also { rnd.nextBytes(it) }.joinToString("") { "%02x".format(it) }
}
