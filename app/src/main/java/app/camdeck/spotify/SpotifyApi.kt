package app.camdeck.spotify

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Every call CamDeck makes to Spotify's web API, one function per call. This is the only place that knows an address or a query:
 * the layers above ask for "pause" or "albums of this artist", never for a URL.
 *
 * What every function here promises:
 * - It never throws. A missing login, no network, a bad answer: the result says so ([CODE_FAILED] or null). Only a cancelled coroutine
 *   passes through, as it must.
 * - It never logs, and no answer, id or token is put into anything that could be logged.
 * - It never waits behind the camera video (nothing in this file waits for the network budget): [player] and [pause] are the safety
 *   path and must not queue.
 * - It does not decide what is approved. It returns Spotify's answers (or, for lists, the unparsed text); [SpotifyRules] and
 *   [SpotifyLibrary] decide.
 */
object SpotifyApi {
    /** What the functions that return an HTTP code give when no call could be made or it got no answer. */
    const val CODE_FAILED = -1

    private const val PAGE_SIZE = 50
    private const val SEARCH_LIMIT = 10
    private const val MAX_SEARCH_CHARS = 100
    private const val GET = "GET"
    private const val PUT = "PUT"
    private const val POST = "POST"
    private const val DEVICE_ID = "device_id"

    /** The answer of [devicesResult] when no call could be made. */
    private val NO_DEVICES: Pair<Int, List<Pair<String, String>>> = Pair(CODE_FAILED, emptyList())

    /**
     * One call with the signed-in token. A 401 means the token was refused: it is refreshed once and the call is repeated once. A 429
     * is waited out (at most 30 s, see [SpotifyRules.rateLimitWaitMs]) and the call is repeated once; a longer wait is not taken and the
     * 429 itself is returned. Null when nobody is signed in, the refresh failed or the network failed. [beforeSend] is checked
     * immediately before each write attempt, including retries, so a delayed command can be refused safely.
     */
    private suspend fun call(
        method: String, path: String, jsonBody: String? = null, beforeSend: () -> Boolean = { true },
    ): SpotifyResponse? {
        try {
            var token = SpotifyAuth.accessToken() ?: return null
            if (!beforeSend()) return null
            var r = once(method, path, jsonBody, token)
            if (r.code == 401) {
                token = SpotifyAuth.refreshAfterRejected(token) ?: return null
                if (!beforeSend()) return null
                r = once(method, path, jsonBody, token)
            }
            if (r.code == 429) {
                val wait = SpotifyRules.rateLimitWaitMs(r.retryAfterSec) ?: return r
                delay(wait)
                if (!beforeSend()) return r
                r = once(method, path, jsonBody, token)
            }
            return r
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
    }

    private suspend fun once(method: String, path: String, jsonBody: String?, token: String): SpotifyResponse {
        val url = SpotifyHosts.API + path
        return if (method == GET) SpotifyHttp.get(url, token) else SpotifyHttp.send(method, url, token, jsonBody)
    }

    /** The HTTP code of a call whose answer isn't read, or [CODE_FAILED]. */
    private suspend fun codeOf(
        method: String, path: String, jsonBody: String? = null, beforeSend: () -> Boolean = { true },
    ): Int = call(method, path, jsonBody, beforeSend)?.code ?: CODE_FAILED

    /** Runs [block] and gives [fallback] when anything but a cancellation goes wrong, so no function of this object can throw. */
    private inline fun <T> safe(fallback: T, block: () -> T): T =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            fallback
        }

    /**
     * The Spotify devices that are running: (HTTP code, devices as (id, name)). The code is [CODE_FAILED] when no call could be made;
     * the list is empty unless the code is 200. Used by the setup guide, which also shows what a 401 or 403 means.
     */
    suspend fun devicesResult(): Pair<Int, List<Pair<String, String>>> = safe(NO_DEVICES) {
        val r = call(GET, "/me/player/devices") ?: return@safe NO_DEVICES
        if (r.code != 200) return@safe Pair(r.code, emptyList<Pair<String, String>>())
        Pair(r.code, withContext(Dispatchers.Default) { SpotifyRules.parseDevices(r.body) })
    }

    /**
     * What the player is doing, as the text of "GET /me/player": empty text when nothing is active (Spotify's 204), the JSON otherwise.
     * Null when it couldn't be read: no login, no network, any other answer, or an empty answer to a 200. The gate treats null as
     * "can't check", never as "nothing is playing".
     */
    suspend fun player(): String? = safe(null) {
        val r = call(GET, "/me/player") ?: return@safe null
        when (r.code) {
            200 -> r.body.ifBlank { null }
            204 -> ""
            else -> null
        }
    }

    /**
     * Starts the songs [uris] on [deviceId], at the song number [position] of the list. Only valid track addresses are sent and at
     * most 100 of them (see [SpotifyRules.playBody]). A blank [deviceId] is left out of the call. HTTP code (204 on success), or
     * [CODE_FAILED] (also when no valid song was left to send).
     */
    suspend fun play(deviceId: String, uris: List<String>, position: Int): Int =
        play(deviceId, uris, position) { true }

    /** The remote may refuse a delayed or retried write if its original approval, device or lock is no longer current. */
    internal suspend fun play(deviceId: String, uris: List<String>, position: Int, beforeSend: () -> Boolean): Int = safe(CODE_FAILED) {
        val body = SpotifyRules.playBody(uris, position) ?: return@safe CODE_FAILED
        codeOf(PUT, SpotifyRules.withQuery("/me/player/play", listOf(DEVICE_ID to deviceId)), body, beforeSend)
    }

    /** Resume the existing Spotify context without replacing its queue or restarting the track. */
    suspend fun resume(deviceId: String, beforeSend: () -> Boolean = { true }): Int = safe(CODE_FAILED) {
        codeOf(PUT, SpotifyRules.withQuery("/me/player/play", listOf(DEVICE_ID to deviceId)), "{}", beforeSend)
    }

    /** Pauses [deviceId]. HTTP code or [CODE_FAILED]. A 403 for "already paused" is the caller's to ignore. */
    suspend fun pause(deviceId: String, beforeSend: () -> Boolean = { true }): Int = safe(CODE_FAILED) {
        codeOf(PUT, SpotifyRules.withQuery("/me/player/pause", listOf(DEVICE_ID to deviceId)), beforeSend = beforeSend)
    }

    /** Skips to the next song on [deviceId]. HTTP code or [CODE_FAILED]. */
    suspend fun next(deviceId: String, beforeSend: () -> Boolean = { true }): Int = safe(CODE_FAILED) {
        codeOf(POST, SpotifyRules.withQuery("/me/player/next", listOf(DEVICE_ID to deviceId)), beforeSend = beforeSend)
    }

    /** Goes back to the previous song on [deviceId]. HTTP code or [CODE_FAILED]. */
    suspend fun previous(deviceId: String, beforeSend: () -> Boolean = { true }): Int = safe(CODE_FAILED) {
        codeOf(POST, SpotifyRules.withQuery("/me/player/previous", listOf(DEVICE_ID to deviceId)), beforeSend = beforeSend)
    }

    /** Turns shuffle on or off on [deviceId]. HTTP code or [CODE_FAILED]. */
    suspend fun shuffle(deviceId: String, on: Boolean, beforeSend: () -> Boolean = { true }): Int = safe(CODE_FAILED) {
        codeOf(PUT, SpotifyRules.withQuery("/me/player/shuffle", listOf("state" to on.toString(), DEVICE_ID to deviceId)), beforeSend = beforeSend)
    }

    /** Sets repeat on [deviceId]: [mode] is "off", "context" or "track" (anything else is refused without a call). HTTP code or [CODE_FAILED]. */
    suspend fun repeat(deviceId: String, mode: String, beforeSend: () -> Boolean = { true }): Int = safe(CODE_FAILED) {
        if (mode != "off" && mode != "context" && mode != "track") return@safe CODE_FAILED
        codeOf(PUT, SpotifyRules.withQuery("/me/player/repeat", listOf("state" to mode, DEVICE_ID to deviceId)), beforeSend = beforeSend)
    }

    /** One artist by id, for adding it to the approved list. Null when [id] isn't a valid id, the call failed or Spotify didn't answer 200. */
    suspend fun artist(id: String): ArtistRow? = safe(null) {
        if (!SpotifyRules.isValidId(id)) return@safe null
        val r = call(GET, "/artists/$id") ?: return@safe null
        if (r.code != 200) return@safe null
        withContext(Dispatchers.Default) { SpotifyRules.parseArtist(r.body) }
    }

    /**
     * Artists matching [text], at most 10 (Spotify's limit in development mode). **For the approval screen behind the Settings PIN
     * only:** the answer holds names and pictures that are not approved yet. Empty for blank text, null when the call failed.
     */
    suspend fun searchArtists(text: String): List<ArtistRow>? = safe(null) {
        val q = text.trim().take(MAX_SEARCH_CHARS)
        if (q.isBlank()) return@safe emptyList()
        val path = SpotifyRules.withQuery("/search", listOf("q" to q, "type" to "artist", "limit" to SEARCH_LIMIT.toString()))
        val r = call(GET, path) ?: return@safe null
        if (r.code != 200) return@safe null
        withContext(Dispatchers.Default) { SpotifyRules.parseArtistSearch(r.body) }
    }

    /**
     * One page (up to 50) of the albums and singles of [artistId], as Spotify's unparsed text, starting at [offset]. Nothing is
     * filtered here: [SpotifyLibrary] hands the text to [SpotifyRules.parseAlbums], which drops everything not approved. Null when
     * [artistId] isn't a valid id or the call didn't answer 200.
     */
    suspend fun albumsPage(artistId: String, offset: Int): String? = safe(null) {
        if (!SpotifyRules.isValidId(artistId)) return@safe null
        val path = SpotifyRules.withQuery(
            "/artists/$artistId/albums",
            listOf("include_groups" to "album,single", "limit" to PAGE_SIZE.toString(), "offset" to offset.coerceAtLeast(0).toString()),
        )
        val r = call(GET, path) ?: return@safe null
        if (r.code == 200) r.body else null
    }

    /** One page (up to 50) of the tracks of [albumId], as Spotify's unparsed text, starting at [offset]. Null when [albumId] isn't a valid id or the call didn't answer 200. */
    suspend fun tracksPage(albumId: String, offset: Int): String? = safe(null) {
        if (!SpotifyRules.isValidId(albumId)) return@safe null
        val path = SpotifyRules.withQuery(
            "/albums/$albumId/tracks",
            listOf("limit" to PAGE_SIZE.toString(), "offset" to offset.coerceAtLeast(0).toString()),
        )
        val r = call(GET, path) ?: return@safe null
        if (r.code == 200) r.body else null
    }
}
