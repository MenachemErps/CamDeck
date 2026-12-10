package app.camdeck.zemer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class ZemerPlanTest {
    private fun item(id: String, folder: String, n: Int = 0) = ZemerPlan.Item(id, folder, n)

    private val items = listOf(
        item("album/B/b1", "Zemer/X/Beta", 1),
        item("album/A/a2", "Zemer/X/Alpha", 2),
        item("album/A/a1", "Zemer/X/Alpha", 1),
        item("album/A/a3", "Zemer/X/Alpha", 3),
        item("album/B/b2", "Zemer/X/Beta", 2),
    )

    @Test fun a_song_id_splits_into_container_and_song() {
        assertEquals("album/A1", ZemerPlan.container("album/A1/s9"))
        assertEquals("s9", ZemerPlan.songId("album/A1/s9"))
        assertEquals("", ZemerPlan.container("s9"))
        assertEquals("s9", ZemerPlan.songId("s9"))
        assertEquals("search/some query", ZemerPlan.container("search/some query/s9"))
    }

    @Test fun playing_everything_starts_each_album_at_its_first_song_in_folder_order() {
        assertEquals(listOf("album/A/a1", "album/B/b1"), ZemerPlan.starts(items, null, whole = true, shuffle = false))
    }

    @Test fun a_tapped_song_starts_its_own_album_and_that_album_goes_first() {
        val tapped = item("album/B/b2", "Zemer/X/Beta", 2)
        assertEquals(listOf("album/B/b2", "album/A/a1"), ZemerPlan.starts(items, tapped, whole = false, shuffle = false))
    }

    @Test fun whole_ignores_the_tapped_song() {
        val tapped = item("album/B/b2", "Zemer/X/Beta", 2)
        assertEquals(listOf("album/A/a1", "album/B/b1"), ZemerPlan.starts(items, tapped, whole = true, shuffle = false))
    }

    @Test fun shuffle_changes_the_order_of_albums_but_not_which_ones_play() {
        val r = ZemerPlan.starts(items, null, whole = true, shuffle = true, random = Random(7))
        assertEquals(setOf("album/A/a1", "album/B/b1"), r.toSet())
        assertEquals(2, r.size)
    }

    @Test fun with_shuffle_the_tapped_album_still_goes_first() {
        val tapped = item("album/A/a2", "Zemer/X/Alpha", 2)
        val r = ZemerPlan.starts(items, tapped, whole = false, shuffle = true, random = Random(3))
        assertEquals("album/A/a2", r.first())
        assertEquals(2, r.size)
    }

    @Test fun songs_without_a_track_number_start_at_the_first_in_the_list_and_numbered_ones_come_first() {
        val loose = listOf(item("artist/Q/z9", "Zemer/Q"), item("artist/Q/b2", "Zemer/Q"))
        assertEquals(listOf("artist/Q/z9"), ZemerPlan.starts(loose, null, whole = true, shuffle = false))
        val mixed = listOf(item("artist/Q/b2", "Zemer/Q"), item("artist/Q/z9", "Zemer/Q", 4))
        assertEquals(listOf("artist/Q/z9"), ZemerPlan.starts(mixed, null, whole = true, shuffle = false))
    }

    @Test fun nothing_to_play_gives_nothing() {
        assertTrue(ZemerPlan.starts(emptyList(), null, whole = true, shuffle = false).isEmpty())
    }

    @Test fun only_the_songs_of_the_started_container_may_stay_in_its_queue() {
        val list = listOf(
            item("search/fried/s1", "Zemer/Fried/One"), item("search/fried/s2", "Zemer/Fried/One"),
            item("search/fried/s3", "Zemer/Fried/Two"), item("artist/UC1/s9", "Zemer/Fried"),
        )
        // Playing album One: its two songs are what stay, the song of album Two and the other container's song don't.
        val albumOne = list.take(2)
        assertEquals(setOf("s1", "s2"), ZemerPlan.allowedIn(albumOne, "search/fried/s1"))
        // Playing the whole artist: everything of that container stays, nothing of the other container.
        assertEquals(setOf("s1", "s2", "s3"), ZemerPlan.allowedIn(list, "search/fried/s1"))
        assertEquals(setOf("s9"), ZemerPlan.allowedIn(list, "artist/UC1/s9"))
        assertTrue(ZemerPlan.allowedIn(emptyList(), "search/fried/s1").isEmpty())
    }
}
