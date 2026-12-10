package app.camdeck.rip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RipPlanTest {
    private val meta = AlbumMeta("AC/DC", "Live: Back", "1991", listOf("One", "", "\u05E9\u05D9\u05E8"), mbid = "m1", discNumber = 2, discCount = 2)

    @Test fun disk_space_check_counts_the_raw_size_and_a_reserve() {
        val t = listOf(TocTrack(1, 0, 1000, true), TocTrack(2, 1000, 3000, true))
        assertEquals(3000L * 2352, RipPlan.pcmBytes(t))
        assertTrue(RipPlan.enoughSpace(3000L * 2352 + 400L * 1024 * 1024, t))
        assertFalse(RipPlan.enoughSpace(1000L * 1024, t))
    }

    @Test fun album_folder_is_artist_then_album_with_year_and_disc() {
        assertEquals("Music\\Rips\\AC-DC\\Live - Back (1991) (Disc 2)", RipPlan.albumDir("Music\\Rips", meta))
        assertEquals("Unknown Artist\\Unknown Album", RipPlan.albumDir("", AlbumMeta()))
    }

    @Test fun track_names_are_numbered_and_missing_titles_become_track_numbers() {
        assertEquals("01 - One.flac", RipPlan.trackName(0, meta))
        assertEquals("02 - Track 02.flac", RipPlan.trackName(1, meta))
        assertEquals("03 - \u05E9\u05D9\u05E8.flac", RipPlan.trackName(2, meta))
    }

    @Test fun an_existing_name_gets_a_number_before_the_extension() {
        val taken = setOf("A\\B\\01 - T.flac", "A\\B\\01 - T (2).flac")
        assertEquals("A\\B\\01 - T (3).flac", RipPlan.uniqueName("A\\B\\01 - T.flac") { it in taken })
        assertEquals("A\\B\\02 - X.flac", RipPlan.uniqueName("A\\B\\02 - X.flac") { it in taken })
        assertEquals("A\\cover (2)", RipPlan.uniqueName("A\\cover") { it == "A\\cover" })
    }

    @Test fun tags_carry_the_names_disc_and_musicbrainz_ids() {
        val t = RipPlan.tags(meta, 2, 3, "DISCID").toMap()
        assertEquals("\u05E9\u05D9\u05E8", t["TITLE"])
        assertEquals("AC/DC", t["ARTIST"])
        assertEquals("AC/DC", t["ALBUMARTIST"])
        assertEquals("Live: Back", t["ALBUM"])
        assertEquals("1991", t["DATE"])
        assertEquals("3", t["TRACKNUMBER"])
        assertEquals("3", t["TRACKTOTAL"])
        assertEquals("2", t["DISCNUMBER"])
        assertEquals("2", t["DISCTOTAL"])
        assertEquals("m1", t["MUSICBRAINZ_ALBUMID"])
        assertEquals("DISCID", t["MUSICBRAINZ_DISCID"])
    }

    @Test fun an_unnamed_single_disc_still_gets_a_title_and_number() {
        val t = RipPlan.tags(AlbumMeta(), 0, 9, null).toMap()
        assertEquals("Track 01", t["TITLE"])
        assertEquals("1", t["TRACKNUMBER"])
        assertFalse(t.containsKey("ARTIST"))
        assertFalse(t.containsKey("DISCNUMBER"))
        assertFalse(t.containsKey("DATE"))
    }

    @Test fun retries_wait_longer_each_time_up_to_five_minutes() {
        assertEquals(30_000L, RipPlan.backoffMs(0))
        assertEquals(30_000L, RipPlan.backoffMs(1))
        assertEquals(60_000L, RipPlan.backoffMs(2))
        assertEquals(120_000L, RipPlan.backoffMs(3))
        assertEquals(300_000L, RipPlan.backoffMs(4))
        assertEquals(300_000L, RipPlan.backoffMs(9))
    }
}
