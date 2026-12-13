package app.camdeck.protect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectionIndexTest {
    private fun d(id: String, at: Long, pic: Boolean = true, cam: String = "c1") =
        SavedDetection(id, cam, "Front door", "Person", true, at, pic)

    private val now = 10_000_000_000L

    @Test
    fun whatIsSavedComesBackTheSame() {
        val items = listOf(d("a1", 5_000_000L), d("local-9f", 6_000_000L, pic = false, cam = "local:cam7"))
        assertEquals(items, DetectionIndex.decode(DetectionIndex.encode(items)))
    }

    @Test
    fun theZoomedViewOfAPictureComesBackTheSame() {
        val items = listOf(
            d("a1", 5_000_000L, cam = "local:cam7").copy(focus = Focus(0.1f, 0.2f, 0.6f, 0.7f)),
            d("a2", 6_000_000L, cam = "local:cam7"),
        )
        val back = DetectionIndex.decode(DetectionIndex.encode(items))
        assertEquals(items, back)
        assertNull(back[1].focus)
    }

    @Test
    fun aBadViewIsDroppedButTheDetectionIsKept() {
        val text = """{"v":1,"items":[
            {"id":"v1","at":5,"f":[0.5,0.1]},
            {"id":"v2","at":6,"f":[2,0,3,1]},
            {"id":"v3","at":7,"f":[0.5,0.5,0.5,0.5]},
            {"id":"v4","at":8,"f":"junk"},
            {"id":"v5","at":9,"f":[0.1,0.1,0.6,0.6]}
        ]}"""
        val out = DetectionIndex.decode(text)
        assertEquals(listOf("v1", "v2", "v3", "v4", "v5"), out.map { it.id })
        assertTrue(out.take(4).all { it.focus == null })
        assertEquals(Focus(0.1f, 0.1f, 0.6f, 0.6f), out[4].focus)
    }

    @Test
    fun anIndexWrittenBeforeViewsExistedStillReads() {
        val old = """{"v":1,"items":[{"id":"old1","cam":"c","name":"n","label":"Person","person":true,"at":5,"pic":true}]}"""
        val out = DetectionIndex.decode(old)
        assertEquals(1, out.size)
        assertNull(out[0].focus)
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
        val kept = DetectionIndex.keep(listOf(old, a, b), now, 60, perCamera = 7)
        assertEquals(listOf("b", "a"), kept.map { it.id })
    }

    @Test
    fun aKeepTimeOfADayKeepsYesterdaysEveningAndAnHourDoesNot() {
        val evening = d("evening", now - 20 * 60 * 60_000L)
        val tooOld = d("tooOld", now - 25 * 60 * 60_000L)
        val day = DetectionIndex.keep(listOf(evening, tooOld), now, 1440, perCamera = 7)
        assertEquals(listOf("evening"), day.map { it.id })
        assertTrue(DetectionIndex.keep(listOf(evening), now, 60, perCamera = 7).isEmpty())
    }

    @Test
    fun aCameraKeepsWhatItsStripShowsPlusTwo() {
        assertEquals(7, DetectionIndex.perCamera(5))
        // The setting runs from 2 to 30, so the keep count runs from 4 to 32 whatever is saved.
        assertEquals(4, DetectionIndex.perCamera(1))
        assertEquals(32, DetectionIndex.perCamera(30))
        assertEquals(32, DetectionIndex.perCamera(99))
        val many = (1..60).map { d("id$it", now - it * 1_000L) }
        assertEquals(7, DetectionIndex.keep(many, now, 60, perCamera = 7).size)
        assertEquals(3, DetectionIndex.keep(many, now, 60, perCamera = 3).size)
        assertEquals(32, DetectionIndex.keep(many, now, 60, perCamera = DetectionIndex.perCamera(30)).size)
    }

    @Test
    fun anIdIsKeptOnce() {
        val twice = listOf(d("same", now - 1_000L), d("same", now - 2_000L))
        assertEquals(1, DetectionIndex.keep(twice, now, 60, perCamera = 7).size)
    }

    @Test
    fun eachCameraKeepsItsOwnNewestSoABusyOneDoesNotCrowdOutAQuietOne() {
        val a = (1..12).map { d("a$it", now - it * 1_000L, cam = "camA") }
        val b = (1..3).map { d("b$it", now - 100_000L - it * 1_000L, cam = "camB") }
        val kept = DetectionIndex.keep(a + b, now, 60, perCamera = 4)
        assertEquals(4, kept.count { it.cameraId == "camA" })
        assertEquals(3, kept.count { it.cameraId == "camB" })
        // Newest first overall.
        assertEquals(kept.map { it.at }.sortedDescending(), kept.map { it.at })
    }

    @Test
    fun neverMoreThanTheAbsoluteMaximumInAll() {
        val many = (1..6).flatMap { c -> (1..30).map { d("c$c-$it", now - (c * 100 + it) * 1_000L, cam = "cam$c") } }
        assertEquals(180, many.size)
        assertEquals(DetectionIndex.ABS_MAX, DetectionIndex.keep(many, now, 60, perCamera = 30).size)
        assertEquals(120, DetectionIndex.ABS_MAX)
    }

    @Test
    fun theKeepTimeIsHeldToItsRange() {
        // 1 minute is treated as the 10-minute minimum; far more than a day as the 24-hour maximum.
        assertEquals(now - 10 * 60_000L, DetectionIndex.windowStart(now, 1))
        assertEquals(now - 1440 * 60_000L, DetectionIndex.windowStart(now, 100_000))
        assertEquals(now - 240 * 60_000L, DetectionIndex.windowStart(now, 240))
    }

    @Test
    fun filesNothingRefersToAreFoundForDeletion() {
        val kept = listOf(d("keep1", 1L), d("nopic", 2L, pic = false))
        val present = listOf("index.json", "keep1.jpg", "gone.jpg", "nopic.jpg", "keep1.jpg.tmp", "index.json.tmp")
        assertEquals(listOf("gone.jpg", "nopic.jpg", "keep1.jpg.tmp", "index.json.tmp"), DetectionIndex.orphans(present, kept))
    }
}
