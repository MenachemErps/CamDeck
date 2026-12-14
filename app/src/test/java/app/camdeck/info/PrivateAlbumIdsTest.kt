package app.camdeck.info

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PrivateAlbumIdsTest {
    private fun assets(vararg ids: String): JSONArray = JSONArray().apply { ids.forEach { put(JSONObject().put("id", it)) } }
    private fun info(count: Int?): JSONObject = JSONObject().put("albumName", "Private").apply { if (count != null) put("assetCount", count) }
    private fun page(next: Int?, vararg ids: String): JSONObject =
        JSONObject().put("assets", JSONObject().put("items", assets(*ids)).put("nextPage", next?.toString() ?: JSONObject.NULL))
    private val noFull: () -> JSONObject = { throw AssertionError("the full album should not be read") }

    private fun unclear(block: () -> Unit) {
        try {
            block()
            fail("expected Unclear")
        } catch (_: PrivateAlbumIds.Unclear) {
        }
    }

    /** IM-1: an album answer without an assets list must never count as an empty album. */
    @Test fun missingAssetsIsUnclear() = unclear { PrivateAlbumIds.idsFromAlbum(info(5)) }

    @Test fun emptyAssetsWhileAlbumHoldsPicturesIsUnclear() = unclear { PrivateAlbumIds.idsFromAlbum(info(5).put("assets", JSONArray())) }

    @Test fun reallyEmptyAlbumIsEmpty() {
        assertTrue(PrivateAlbumIds.idsFromAlbum(info(0).put("assets", JSONArray())).isEmpty())
        val r = PrivateAlbumIds.read({ info(0) }, { throw AssertionError("no search for an empty album") }, noFull)
        assertTrue(r.ids.isEmpty())
    }

    @Test fun searchPagesAreJoined() {
        val r = PrivateAlbumIds.read({ info(3) }, { p -> if (p == 1) page(2, "a", "b") else page(null, "c") }, noFull)
        assertEquals(setOf("a", "b", "c"), r.ids)
        assertEquals("Private", r.name)
    }

    /** A key without asset.read (403) or an Immich without albumIds (400): the album's own list is read, as before. */
    @Test fun searchNotAllowedReadsTheFullAlbum() {
        val r = PrivateAlbumIds.read({ info(2) }, { null }, { info(2).put("assets", assets("a", "b")) })
        assertEquals(setOf("a", "b"), r.ids)
    }

    /** Pictures shared into the album by someone else may be missing from the search: the full list fills them in. */
    @Test fun searchFindingFewerReadsTheFullAlbumToo() {
        val r = PrivateAlbumIds.read({ info(3) }, { page(null, "a") }, { info(3).put("assets", assets("a", "b", "c")) })
        assertEquals(setOf("a", "b", "c"), r.ids)
    }

    @Test fun searchAnswerWithoutItemsIsUnclear() = unclear {
        PrivateAlbumIds.read({ info(3) }, { JSONObject().put("assets", JSONObject()) }, noFull)
    }

    @Test fun fullAnswerWithoutAssetsFailsClosed() = unclear {
        PrivateAlbumIds.read({ info(3) }, { null }, { info(3) })
    }

    @Test fun unknownCountStillChecksTheFullAlbum() {
        val r = PrivateAlbumIds.read({ info(null) }, { page(null, "a") }, { info(null).put("assets", assets("a", "b")) })
        assertEquals(setOf("a", "b"), r.ids)
    }

    @Test fun pagesGoingBackwardsIsUnclear() = unclear {
        PrivateAlbumIds.read({ info(5) }, { page(1, "a") }, noFull)
    }

    @Test fun searchBodySendsOnlyTheAlbumAndPage() {
        val b = PrivateAlbumIds.searchBody("x", 2)
        // keys(), not keySet(): the tests compile against Android's org.json, which has no keySet().
        assertEquals(setOf("albumIds", "page", "size", "withExif"), b.keys().asSequence().toSet())
        assertEquals("x", b.getJSONArray("albumIds").getString(0))
    }
}
