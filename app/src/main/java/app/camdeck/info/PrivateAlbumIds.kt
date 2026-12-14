package app.camdeck.info

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * Reading the private album's picture ids (review IM-1 and IM-2). Pure Kotlin and org.json, so the unit tests run on the build machine.
 *
 * Fail closed: an answer that doesn't clearly list the album's pictures is an error ([Unclear]), never "the album is empty", so the
 * caller's fail-closed path runs (no photos until the album can be read, or the last saved ids keep its pictures off). Before, an
 * answer without an "assets" list was read as an empty album, and the album's pictures could show on the dashboard.
 *
 * How:
 *  1. The album's own details (GET /api/albums/{id}?withoutAssets=true): its name and how many pictures it holds. Small.
 *  2. The ids page by page from POST /api/search/metadata with albumIds ([PAGE_SIZE] a page), so a big album is never one huge answer.
 *  3. When that search isn't allowed for this key (403: no asset.read), this Immich doesn't know albumIds (400), or the search found
 *     fewer pictures than the album holds (for example pictures someone else shared into it), the album's full list is read as
 *     before (GET /api/albums/{id}?withoutAssets=false), with a size cap.
 *
 * Every call only reads. Nothing in Immich is changed.
 */
object PrivateAlbumIds {
    const val PAGE_SIZE = 1000
    const val MAX_PAGES = 200
    /** Largest answer read for one search page (characters). Past it the read fails, closed. */
    const val MAX_PAGE_CHARS = 8 * 1024 * 1024
    /** Largest answer read for the album's full list (characters). Past it the read fails, closed. */
    const val MAX_ALBUM_CHARS = 16 * 1024 * 1024

    /** The answer didn't clearly list the album's pictures. */
    class Unclear(message: String) : IOException(message)

    class Result(val name: String, val ids: Set<String>)

    /** The search for one page of the album's pictures. Only the album and the page are sent. */
    fun searchBody(albumId: String, page: Int): JSONObject = JSONObject()
        .put("albumIds", JSONArray().put(albumId)).put("page", page).put("size", PAGE_SIZE).put("withExif", false)

    /** How many pictures the album says it holds, or -1 when the answer doesn't say. */
    fun assetCount(album: JSONObject): Int = if (album.has("assetCount")) album.optInt("assetCount", -1) else -1

    private fun idsOf(a: JSONArray): List<String> =
        (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("id")?.takeIf { s -> s.isNotBlank() } }

    /** Ids from the album's full answer. No "assets" list, or an empty one while the album holds pictures, is [Unclear]. */
    fun idsFromAlbum(album: JSONObject): Set<String> {
        val a = album.optJSONArray("assets") ?: throw Unclear("Immich's answer didn't list the album's pictures.")
        val ids = idsOf(a).toSet()
        val n = assetCount(album)
        if (ids.isEmpty() && n > 0) throw Unclear("Immich listed no pictures for an album that holds $n.")
        return ids
    }

    /** One search page: its ids and the next page number (null = the last page). No "assets.items" list is [Unclear]. */
    fun searchPage(o: JSONObject): Pair<List<String>, Int?> {
        val assets = o.optJSONObject("assets") ?: throw Unclear("Immich's search answer had no pictures part.")
        val items = assets.optJSONArray("items") ?: throw Unclear("Immich's search answer had no list of pictures.")
        val next = if (!assets.has("nextPage") || assets.isNull("nextPage")) null else assets.optString("nextPage").toIntOrNull()
        return idsOf(items) to next
    }

    /**
     * The album's name and picture ids. [info] is the album's details, [search] one search page (null = the search isn't allowed
     * or not known: use the full list), [full] the album's full answer. Throws when the ids can't be read clearly.
     */
    fun read(info: () -> JSONObject, search: (Int) -> JSONObject?, full: () -> JSONObject): Result {
        val about = info()
        val name = about.optString("albumName")
        val expected = assetCount(about)
        if (expected == 0) return Result(name, emptySet())
        val ids = LinkedHashSet<String>()
        var searched = true
        var page = 1
        var pages = 0
        while (true) {
            val o = search(page)
            if (o == null) {
                searched = false
                break
            }
            val (got, next) = searchPage(o)
            ids += got
            pages++
            if (next == null || got.isEmpty()) break
            if (next <= page) throw Unclear("Immich's search pages went backwards.")
            if (pages >= MAX_PAGES) throw Unclear("The album is too big to read (more than ${MAX_PAGES * PAGE_SIZE} pictures).")
            page = next
        }
        if (searched && expected > 0 && ids.size >= expected) return Result(name, ids)
        // The search wasn't allowed, found fewer than the album holds, or the album didn't say how many: read its full list too.
        ids += idsFromAlbum(full())
        return Result(name, ids)
    }
}
