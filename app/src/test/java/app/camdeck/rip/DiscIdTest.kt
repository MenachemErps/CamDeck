package app.camdeck.rip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscIdTest {
    // The 6-track example from MusicBrainz's "Disc ID Calculation" page (lead-out 95312, tracks at 0, 15213, ...).
    private val six = listOf(
        TocTrack(1, 0, 15213, true), TocTrack(2, 15213, 32164, true), TocTrack(3, 32164, 46442, true),
        TocTrack(4, 46442, 63264, true), TocTrack(5, 63264, 80339, true), TocTrack(6, 80339, 95312, true),
    )

    @Test fun documented_example() {
        assertEquals("49HHV7Eb8UKF3aQiNmu1GR8vKTY-", DiscId.compute(six))
    }

    @Test fun shape() {
        val id = DiscId.compute(six)!!
        assertEquals(28, id.length)
        assertTrue(id.all { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' })
    }

    @Test fun data_track_is_left_out() {
        // Three audio tracks, then a data track at sector 60000: the audio part ends 11400 sectors earlier.
        // Expected value computed with the reference algorithm in scripts/discid_check.py.
        val tracks = listOf(
            TocTrack(1, 0, 15000, true), TocTrack(2, 15000, 30000, true), TocTrack(3, 30000, 48600, true),
            TocTrack(4, 60000, 70000, false),
        )
        assertEquals("yx3WMFPw7g5gea_dUr.zZO2Sqkw-", DiscId.compute(tracks))
    }

    @Test fun no_audio_gives_nothing() {
        assertNull(DiscId.compute(listOf(TocTrack(1, 0, 1000, false))))
    }
}
