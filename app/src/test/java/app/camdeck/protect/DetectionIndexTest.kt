package app.camdeck.protect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectionIndexTest {
    private fun d(id: String, at: Long, pic: Boolean = true, cam: String = "c1") =
        SavedDetection(id, cam, "Front door", "Person", true, at, pic)

    private val now = 10_000_000L

    @Test
    fun whatIsSavedComesBackTheSame() {
        val items = listOf(d("a1", 5_000_000L), d("local-9f", 6_000_000L, pic = false, cam = "local:cam7"))
        assertEquals(items, DetectionIndex.decode(DetectionIndex.encode(items)))
    }

    @Test
    fun unreadableTextGivesNothingAndNeverThrows() {
        assertTrue(DetectionIndex.decode(null).isEmpty())
        assertTrue(DetectionIndex.decode("").isEmpty())
        assertTrue(DetectionIndex.decode("not json").isEmpty())
        assertTrue(DetectionIndex.decode("[1,2,3]").isEmpty())
        assertTrue(DetectionIndex.decode("{\"v\":99,\"items\":[]}").isEmpty())
        assertTrue(DetectionIndex.decode("{\"v\":1}").isEmpty())
    }

    @Test
    fun aBadRowIsSkippedAndTheRestIsKept() {
        val text = """{"v":1,"items":[
            {"id":"ok1","cam":"c","name":"n","label":"Person","person":true,"at":5,"pic":true},
            {"id":"","at":6},
            {"id":"../../etc","at":0},
            "junk",
            {"id":"ok2","at":7}
        ]}"""
        val out = DetectionIndex.decode(text)
        assertEquals(listOf("ok1", "ok2"), out.map { it.id })
        // A missing label falls back to a plain one.
        assertEquals("Motion", out[1].label)
        assertFalse(out[1].picture)
    }

    @Test
    fun fileNamesAreSafeWhateverTheIdHolds() {
        assertEquals("abc-123_x", DetectionIndex.fileName("abc-123_x"))
        assertEquals("etcpasswd", DetectionIndex.fileName("../etc/passwd"))
        assertEquals("", DetectionIndex.fileName("///"))
        assertEquals(64, DetectionIndex.fileName("a".repeat(200)).length)
    }

    @Test
    fun onlyTheNewestWithinTheKeepTimeAreKept() {
        val old = d("old", now - 61 * 60_000L)
        val a = d("a", now - 5 * 60_000L)
        val b = d("b", now - 1 * 60_000L)
        val kept = DetectionIndex.keep(listOf(old, a, b), now, 60)
        assertEquals(listOf("b", "a"), kept.map { it.id })
    }

    @Test
    fun theCountIsCappedAndAnIdIsKeptOnce() {
        val many = (1..40).map { d("id$it", now - it * 1_000L) }
        assertEquals(DetectionIndex.MAX_ITEMS, DetectionIndex.keep(many, now, 60).size)
        assertEquals(3, DetectionIndex.keep(many, now, 60, max = 3).size)
        val twice = listOf(d("same", now - 1_000L), d("same", now - 2_000L))
        assertEquals(1, DetectionIndex.keep(twice, now, 60).size)
    }

    @Test
    fun theKeepTimeIsHeldToItsRange() {
        // 1 minute is treated as the 10-minute minimum; 1000 minutes as the 240-minute maximum.
        assertEquals(now - 10 * 60_000L, DetectionIndex.windowStart(now, 1))
        assertEquals(now - 240 * 60_000L, DetectionIndex.windowStart(now, 1000))
    }

    @Test
    fun filesNothingRefersToAreFoundForDeletion() {
        val kept = listOf(d("keep1", 1L), d("nopic", 2L, pic = false))
        val present = listOf("index.json", "keep1.jpg", "gone.jpg", "nopic.jpg", "keep1.jpg.tmp", "index.json.tmp")
        assertEquals(listOf("gone.jpg", "nopic.jpg", "keep1.jpg.tmp", "index.json.tmp"), DetectionIndex.orphans(present, kept))
    }
}
