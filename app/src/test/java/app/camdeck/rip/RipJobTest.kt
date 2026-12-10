package app.camdeck.rip

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RipJobTest {
    private val two = listOf(JobTrack(1, 0, 100), JobTrack(2, 100, 250))
    private val base = RipJob("a", 1L, JobStage.RIPPING, tracks = two, identDone = true, confirmed = true)

    private fun ripped(j: RipJob) = j.copy(tracks = j.tracks.map { it.copy(ripped = true) })
    private fun uploaded(j: RipJob) = j.copy(tracks = j.tracks.map { it.copy(uploaded = true) })

    @Test fun survives_being_saved_and_loaded() {
        val job = RipJob(
            id = "ab12", created = 5L, stage = JobStage.UPLOADING, message = "m", discId = "XYZ", leadOut = 90000,
            tracks = listOf(JobTrack(1, 0, 100, ripped = true, uploaded = true, errorSectors = 2), JobTrack(2, 100, 250, ripped = true)),
            meta = AlbumMeta("\u05D0\u05D1\u05D9", "Album", "1999", listOf("A", "\u05E9\u05D9\u05E8"), "mb", "rg", 2, 3, MetaSource.PHOTO, "n"),
            needsConfirm = true, confirmed = true, identDone = true, hasCover = true, coverNote = "Cover Art Archive",
            coverUploaded = false, hasPhoto = true, failures = 2,
        )
        val back = RipJob.fromJson(JSONObject(job.toJson().toString()))
        assertEquals(job, back)
    }

    @Test fun a_job_with_an_unknown_stage_loads_as_failed() {
        val o = base.toJson().put("stage", "SOMETHING_NEW")
        assertEquals(JobStage.FAILED, RipJob.fromJson(o).stage)
    }

    @Test fun nothing_uploads_until_the_names_are_known_and_confirmed() {
        val r = ripped(base)
        assertTrue(r.uploadable)
        assertFalse(r.copy(identDone = false).uploadable)
        assertFalse(r.copy(needsConfirm = true, confirmed = false).uploadable)
        assertTrue(r.copy(needsConfirm = true, confirmed = true).uploadable)
    }

    @Test fun finished_tracks_can_upload_while_the_rest_is_still_ripping() {
        val partly = base.copy(tracks = listOf(two[0].copy(ripped = true), two[1]))
        assertTrue(partly.uploadable)
        assertFalse(partly.ripDone)
    }

    @Test fun stage_follows_what_is_finished() {
        assertEquals(JobStage.RIPPING, base.settled())
        val r = ripped(base)
        assertEquals(JobStage.UPLOADING, r.settled())
        assertEquals(JobStage.WAITING, r.copy(needsConfirm = true, confirmed = false).settled())
        assertEquals(JobStage.DONE, uploaded(r).settled())
        assertEquals("the cover still has to go", JobStage.UPLOADING, uploaded(r).copy(hasCover = true).settled())
        assertEquals(JobStage.DONE, uploaded(r).copy(hasCover = true, coverUploaded = true).settled())
        assertEquals(JobStage.FAILED, r.copy(stage = JobStage.FAILED).settled())
        assertEquals(JobStage.CANCELLED, r.copy(stage = JobStage.CANCELLED).settled())
    }

    @Test fun a_ripped_disc_waits_for_its_album_lookup() {
        assertEquals(JobStage.RIPPING, ripped(base).copy(identDone = false).settled())
    }

    @Test fun a_finished_job_has_nothing_left_to_upload() {
        val done = uploaded(ripped(base)).touch()
        assertEquals(JobStage.DONE, done.stage)
        assertFalse(done.uploadable)
    }

    @Test fun status_lines_say_what_is_happening() {
        assertEquals("Ripping track 2 of 2 \u00B7 finding the album", base.copy(identDone = false, currentTrack = 2).statusLine())
        assertEquals("Ripping track 1 of 2", base.copy(currentTrack = 1).statusLine())
        assertEquals("Saving to the network: 1 of 2 tracks", base.copy(stage = JobStage.UPLOADING, tracks = listOf(two[0].copy(uploaded = true), two[1])).statusLine())
        assertEquals("Disc not readable", base.copy(stage = JobStage.FAILED, message = "Disc not readable").statusLine())
    }

    @Test fun title_uses_the_names_or_says_the_disc_is_unidentified() {
        assertEquals("Unidentified disc", base.title)
        assertEquals("A - B", base.copy(meta = AlbumMeta("A", "B")).title)
    }
}
