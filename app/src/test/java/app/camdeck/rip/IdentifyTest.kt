package app.camdeck.rip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IdentifyTest {
    private fun release(id: String, tracks: Int) = MusicBrainz.Release(id, "T", "A", "2000", List(tracks) { "t$it" }, 1, 1, "")

    @Test fun prefers_the_release_with_the_right_number_of_tracks() {
        val r = Identify.pick(listOf(release("a", 10), release("b", 12), release("c", 12)), 12)
        assertEquals("b", r?.mbid)
    }

    @Test fun falls_back_to_the_first_release_when_none_fit() {
        assertEquals("a", Identify.pick(listOf(release("a", 10), release("b", 11)), 14)?.mbid)
        assertNull(Identify.pick(emptyList(), 5))
    }

    @Test fun a_search_hit_needs_a_good_score_and_the_exact_track_count() {
        val hits = listOf(
            MusicBrainz.Hit("low", "A", "X", "", 12, 40),
            MusicBrainz.Hit("wrongcount", "A", "X", "", 9, 100),
            MusicBrainz.Hit("good", "A", "X", "", 12, 85),
        )
        assertEquals("good", Identify.pickHit(hits, 12)?.mbid)
        assertNull(Identify.pickHit(hits, 7))
    }
}
