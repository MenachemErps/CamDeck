package app.camdeck.spotify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val ART_A = "0TnOYISbd1XYRBk9myaseg"
private const val ART_B = "1vCWHaC5f2uS3yhpwWbIA6"
private const val ALB_1 = "3WrFJ7ztbogyGnTHbHJFl2"
private const val ALB_2 = "4aBcDeFgHiJkLmNoPqRsTu"

class SpotifyCopiesTest {
    private fun track(n: Int) = TrackRow(
        id = "t" + n.toString().padStart(21, '0'),
        name = "Song $n",
        uri = "spotify:track:t" + n.toString().padStart(21, '0'),
        no = n,
        disc = 1,
        durationMs = 200_000L + n,
    )

    private fun copy() = SavedCopy(
        signature = SpotifyCopies.signature(setOf(ART_A)),
        fetchedAtMs = 1_700_000_000_000L,
        albums = listOf(AlbumRow(ALB_1, "Album One", "art1"), AlbumRow(ALB_2, "Album \"Two\"", "")),
        tracks = mapOf(ALB_1 to SavedTracks(1_700_000_001_000L, listOf(track(1), track(2)))),
    )

    @Test fun aSavedCopyReadsBackExactlyAsItWasWritten() {
        val original = copy()
        val text = SpotifyCopies.encode(original)
        assertNotNull(text)
        assertEquals(original, SpotifyCopies.decode(text))
    }

    @Test fun aCopyWithNothingInItReadsBackEmpty() {
        val empty = SavedCopy(SpotifyCopies.signature(emptySet()), 5L, emptyList(), emptyMap())
        assertEquals(empty, SpotifyCopies.decode(SpotifyCopies.encode(empty)))
    }

    @Test fun signatureIsTheSameInAnyOrderAndDifferentForAnotherList() {
        assertEquals(SpotifyCopies.signature(setOf(ART_A, ART_B)), SpotifyCopies.signature(setOf(ART_B, ART_A)))
        assertNotEquals(SpotifyCopies.signature(setOf(ART_A, ART_B)), SpotifyCopies.signature(setOf(ART_A)))
        assertNotEquals(SpotifyCopies.signature(setOf(ART_A)), SpotifyCopies.signature(setOf(ART_B)))
        assertNotEquals(SpotifyCopies.signature(setOf(ART_A)), SpotifyCopies.signature(emptySet()))
    }

    @Test fun badTextReadsAsNoCopy() {
        assertNull(SpotifyCopies.decode(null))
        assertNull(SpotifyCopies.decode(""))
        assertNull(SpotifyCopies.decode("   "))
        assertNull(SpotifyCopies.decode("not json"))
        assertNull(SpotifyCopies.decode("[1,2]"))
        assertNull(SpotifyCopies.decode("{}"))
    }

    @Test fun anotherFormatNumberReadsAsNoCopy() {
        val text = SpotifyCopies.encode(copy()) ?: error("no text")
        assertNull(SpotifyCopies.decode(text.replace("\"v\":1", "\"v\":2")))
    }

    @Test fun rowsThatAreNotShapedLikeSpotifyDataAreDropped() {
        val text = """{"v":1,"s":"sig","t":7,
            "a":[{"i":"$ALB_1","n":"Good","r":"x"},{"i":"short","n":"Bad id","r":""},{"i":"$ALB_2","n":"","r":""},{"i":null,"n":"No id"},"junk"],
            "k":{"$ALB_1":{"t":9,"r":[
                {"i":"${track(1).id}","n":"Good song","u":"${track(1).uri}","o":1,"d":1,"m":100},
                {"i":"${track(2).id}","n":"An episode","u":"spotify:episode:${track(2).id}","o":2,"d":1,"m":100},
                {"i":"${track(3).id}","n":"","u":"${track(3).uri}","o":3,"d":1,"m":100},
                {"i":"bad","n":"Bad id","u":"${track(4).uri}","o":4,"d":1,"m":100}]},
              "not-an-id":{"t":1,"r":[]}}}"""
        val c = SpotifyCopies.decode(text) ?: error("no copy")
        assertEquals("sig", c.signature)
        assertEquals(7L, c.fetchedAtMs)
        assertEquals(listOf(AlbumRow(ALB_1, "Good", "x")), c.albums)
        assertEquals(setOf(ALB_1), c.tracks.keys)
        assertEquals(9L, c.tracks.getValue(ALB_1).fetchedAtMs)
        assertEquals(listOf(TrackRow(track(1).id, "Good song", track(1).uri, 1, 1, 100L)), c.tracks.getValue(ALB_1).rows)
    }

    @Test fun aNullFieldIsNeverReadAsTheTextNull() {
        val text = """{"v":1,"s":null,"t":1,"a":[{"i":"$ALB_1","n":"Name","r":null}],"k":{}}"""
        val c = SpotifyCopies.decode(text) ?: error("no copy")
        assertEquals("", c.signature)
        assertEquals("", c.albums.single().art)
    }

    @Test fun aCopyOverAboutTwoHundredKilobytesIsNotSaved() {
        val many = (0 until 4_000).map { AlbumRow("a" + it.toString().padStart(21, '0'), "A long enough album name to fill the entry up $it", "https-less-art-value-$it") }
        val big = SavedCopy(SpotifyCopies.signature(setOf(ART_A)), 1L, many, emptyMap())
        assertNull(SpotifyCopies.encode(big))
        val small = SavedCopy(SpotifyCopies.signature(setOf(ART_A)), 1L, many.take(10), emptyMap())
        assertNotNull(SpotifyCopies.encode(small))
    }

    @Test fun theEntryKeyHoldsTheArtistId() {
        assertEquals("spotify_lib_$ART_A", SpotifyCopies.key(ART_A))
        assertTrue(SpotifyCopies.INDEX_KEY != SpotifyCopies.key(ART_A))
    }

    @Test fun theIndexReadsBackAndLeavesOutAnythingThatIsNotAnId() {
        val ids = setOf(ART_B, ART_A)
        assertEquals(ids, SpotifyCopies.decodeIndex(SpotifyCopies.encodeIndex(ids)))
        assertEquals(emptySet<String>(), SpotifyCopies.decodeIndex(SpotifyCopies.encodeIndex(emptySet())))
        assertEquals(setOf(ART_A), SpotifyCopies.decodeIndex("""["$ART_A","short",null,5,"bad id here"]"""))
        assertEquals(emptySet<String>(), SpotifyCopies.decodeIndex(null))
        assertEquals(emptySet<String>(), SpotifyCopies.decodeIndex(""))
        assertEquals(emptySet<String>(), SpotifyCopies.decodeIndex("not json"))
        assertEquals(emptySet<String>(), SpotifyCopies.decodeIndex("{}"))
    }
}
