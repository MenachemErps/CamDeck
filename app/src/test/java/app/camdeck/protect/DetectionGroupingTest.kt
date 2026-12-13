package app.camdeck.protect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class DetectionGroupingTest {
    private class E(val cam: String, val at: Long, val name: String)

    private fun e(cam: String, sec: Int, name: String = cam + "@" + sec) = E(cam, sec * 1000L, name)

    private fun run(list: List<E>, mode: GroupMode, window: Int = 60): List<String> =
        DetectionGrouping.collapse(list, mode, window, { it.cam }, { it.at }).map { it.name }

    @Test
    fun showAllLeavesTheListAlone() {
        val list = listOf(e("c", 0), e("c", 5), e("c", 10))
        assertSame(list, DetectionGrouping.collapse(list, GroupMode.ALL, 60, { it.cam }, { it.at }))
    }

    @Test
    fun twoDetectionsOfOneVisitBecomeTheFirstOrTheLatest() {
        val list = listOf(e("c", 0, "a"), e("c", 20, "b"))
        assertEquals(listOf("a"), run(list, GroupMode.FIRST))
        assertEquals(listOf("b"), run(list, GroupMode.LATEST))
    }

    @Test
    fun theResultIsNewestFirstWhateverOrderItCameIn() {
        val list = listOf(e("c", 310, "d"), e("c", 0, "a"), e("c", 300, "c"), e("c", 10, "b"))
        assertEquals(listOf("c", "a"), run(list, GroupMode.FIRST))
        assertEquals(listOf("d", "b"), run(list, GroupMode.LATEST))
    }

    @Test
    fun differentCamerasAreNeverMerged() {
        val list = listOf(e("c1", 0), e("c2", 5))
        assertEquals(listOf("c2@5", "c1@0"), run(list, GroupMode.FIRST))
        assertEquals(listOf("c2@5", "c1@0"), run(list, GroupMode.LATEST))
    }

    @Test
    fun theWindowCountsFromTheFirstDetectionOfAVisitSoAChainCantGrowForEver() {
        // 0 and 50 are one visit (50 is within 60 s of 0); 100 is more than 60 s after 0, so it starts a new one.
        val list = listOf(e("c", 0), e("c", 50), e("c", 100))
        assertEquals(listOf("c@100", "c@0"), run(list, GroupMode.FIRST))
        assertEquals(listOf("c@100", "c@50"), run(list, GroupMode.LATEST))
    }

    @Test
    fun exactlyOnTheEdgeOfTheWindowStillJoins() {
        val list = listOf(e("c", 0), e("c", 60))
        assertEquals(1, run(list, GroupMode.FIRST).size)
        assertEquals(2, run(listOf(e("c", 0), e("c", 61)), GroupMode.FIRST).size)
    }

    @Test
    fun theWindowIsHeldToItsRange() {
        // 1 s counts as the 10 s minimum.
        assertEquals(1, run(listOf(e("c", 0), e("c", 9)), GroupMode.FIRST, window = 1).size)
        assertEquals(2, run(listOf(e("c", 0), e("c", 11)), GroupMode.FIRST, window = 1).size)
        // 99999 s counts as the 300 s maximum.
        assertEquals(1, run(listOf(e("c", 0), e("c", 299)), GroupMode.FIRST, window = 99_999).size)
        assertEquals(2, run(listOf(e("c", 0), e("c", 301)), GroupMode.FIRST, window = 99_999).size)
    }

    @Test
    fun noDetectionsOrOneDetectionIsUnchanged() {
        assertEquals(emptyList<String>(), run(emptyList(), GroupMode.FIRST))
        assertEquals(listOf("c@5"), run(listOf(e("c", 5)), GroupMode.LATEST))
    }

    @Test
    fun theNumberShownCountsVisitsNotPictures() {
        // Four visits, two pictures each, an hour apart.
        val list = (0 until 4).flatMap { v -> listOf(e("c", v * 3600), e("c", v * 3600 + 5)) }
        val shownAll = list.sortedByDescending { it.at }.take(4)
        // With every picture shown, a limit of 4 reaches back only two visits.
        assertEquals(2, shownAll.map { it.at / 3_600_000L }.toSet().size)
        // With one picture per visit, the same limit of 4 shows all four visits.
        val shownOne = DetectionGrouping.collapse(list, GroupMode.FIRST, 60, { it.cam }, { it.at }).take(4)
        assertEquals(4, shownOne.size)
        assertEquals(4, shownOne.map { it.at / 3_600_000L }.toSet().size)
    }

    @Test
    fun aSavedModeIsReadBackAndAnythingElseIsShowAll() {
        assertEquals(GroupMode.ALL, GroupMode.of("all"))
        assertEquals(GroupMode.FIRST, GroupMode.of("first"))
        assertEquals(GroupMode.LATEST, GroupMode.of("latest"))
        assertEquals(GroupMode.ALL, GroupMode.of(null))
        assertEquals(GroupMode.ALL, GroupMode.of("nonsense"))
    }
}
