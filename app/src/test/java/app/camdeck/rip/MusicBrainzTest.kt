package app.camdeck.rip

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MusicBrainzTest {
    private val disc = "49HHV7Eb8UKF3aQiNmu1GR8vKTY-"

    private val sample = """
    {"id":"$disc","releases":[{"id":"rel-1","title":"Test Album","date":"1999-05-04",
     "artist-credit":[{"name":"The Band","joinphrase":" & ","artist":{"id":"a","name":"The Band"}},{"name":"Guest","joinphrase":"","artist":{"name":"Guest"}}],
     "release-group":{"id":"rg-1"},
     "media":[
       {"position":1,"discs":[{"id":"other"}],"tracks":[{"position":1,"title":"Wrong"}]},
       {"position":2,"discs":[{"id":"$disc"}],"tracks":[{"position":1,"title":"One"},{"position":2,"title":"","recording":{"title":"Two from recording"}},{"position":3,"title":"Three"}]}
     ]}]}
    """.trimIndent()

    @Test fun picks_the_disc_that_carries_the_id() {
        val r = MusicBrainz.parseReleases(JSONObject(sample), disc).single()
        assertEquals("rel-1", r.mbid)
        assertEquals("Test Album", r.title)
        assertEquals("The Band & Guest", r.artist)
        assertEquals("1999", r.year)
        assertEquals(listOf("One", "Two from recording", "Three"), r.tracks)
        assertEquals(2, r.discNumber)
        assertEquals(2, r.discCount)
        assertEquals("rg-1", r.releaseGroup)
    }

    @Test fun without_a_disc_id_the_first_disc_is_used() {
        val r = MusicBrainz.parseReleases(JSONObject(sample), null).single()
        assertEquals(listOf("Wrong"), r.tracks)
        assertEquals(1, r.discNumber)
    }

    @Test fun a_release_without_media_or_year_still_parses() {
        val r = MusicBrainz.parseRelease(JSONObject("""{"id":"x","title":"T","date":""}"""), null)!!
        assertEquals("", r.year)
        assertEquals(emptyList<String>(), r.tracks)
        assertEquals(1, r.discCount)
        assertNull(MusicBrainz.parseRelease(JSONObject("""{"title":"no id"}"""), null))
    }

    @Test fun search_hits_keep_their_score_and_track_count() {
        val hits = MusicBrainz.parseHits(JSONObject("""
            {"releases":[
              {"id":"r1","score":100,"title":"A","artist-credit":[{"name":"X","joinphrase":""}],"date":"2001","track-count":12},
              {"id":"r2","score":80,"title":"A","artist-credit":[],"track-count":9},
              {"score":50,"title":"no id"}
            ]}""".trimIndent()))
        assertEquals(2, hits.size)
        assertEquals(MusicBrainz.Hit("r1", "A", "X", "2001", 12, 100), hits[0])
        assertEquals(9, hits[1].trackCount)
    }
}
