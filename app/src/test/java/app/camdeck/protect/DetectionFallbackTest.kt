package app.camdeck.protect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** When the chosen detection of a visit has no picture, it borrows the nearest one in the same visit that has one. */
class DetectionFallbackTest {
    private class E(val cam: String, val at: Long, val name: String, val pic: Boolean)

    private fun e(cam: String, sec: Int, pic: Boolean, name: String = cam + "@" + sec) = E(cam, sec * 1000L, name, pic)

    private fun run(list: List<E>, mode: GroupMode, window: Int = 60): List<String> =
        DetectionGrouping.collapse(
            list, mode, window, { it.cam }, { it.at },
            { it.pic },
            { chosen, donor -> E(chosen.cam, chosen.at, chosen.name + "+" + donor.name, true) },
        ).map { it.name }

    @Test
    fun aFirstDetectionWithAPictureIsUsedAsItIs() {
        assertEquals(listOf("a"), run(listOf(e("c", 0, true, "a"), e("c", 10, true, "b")), GroupMode.FIRST))
    }

    @Test
    fun aFirstDetectionWithoutAPictureBorrowsTheNextOneThatHasOne() {
        assertEquals(listOf("a+b"), run(listOf(e("c", 0, false, "a"), e("c", 10, true, "b")), GroupMode.FIRST))
        // The nearest later one that has a picture, not just the next one.
        assertEquals(
            listOf("a+c"),
            run(listOf(e("c", 0, false, "a"), e("c", 10, false, "b"), e("c", 20, true, "c"), e("c", 30, true, "d")), GroupMode.FIRST)
        )
    }

    @Test
    fun aLatestDetectionWithoutAPictureBorrowsTheNearestEarlierOne() {
        assertEquals(
            listOf("c+b"),
            run(listOf(e("c", 0, true, "a"), e("c", 10, true, "b"), e("c", 20, false, "c")), GroupMode.LATEST)
        )
        assertEquals(
            listOf("c+a"),
            run(listOf(e("c", 0, true, "a"), e("c", 10, false, "b"), e("c", 20, false, "c")), GroupMode.LATEST)
        )
    }

    @Test
    fun withNoPictureAnywhereInTheVisitTheChosenOneIsLeftAsItIs() {
        assertEquals(listOf("a"), run(listOf(e("c", 0, false, "a"), e("c", 10, false, "b")), GroupMode.FIRST))
        assertEquals(listOf("b"), run(listOf(e("c", 0, false, "a"), e("c", 10, false, "b")), GroupMode.LATEST))
    }

    @Test
    fun aPictureIsNeverBorrowedFromAnotherVisitOrAnotherCamera() {
        // 100 s is more than a minute after 0 s: a different visit.
        assertEquals(listOf("c@100", "c@0"), run(listOf(e("c", 0, false), e("c", 100, true)), GroupMode.FIRST))
        // Another camera's picture is not lent either.
        assertEquals(listOf("c2@5", "c1@0"), run(listOf(e("c1", 0, false), e("c2", 5, true)), GroupMode.FIRST))
    }

    @Test
    fun showAllNeverBorrows() {
        val list = listOf(e("c", 0, false, "a"), e("c", 10, true, "b"))
        assertSame(list, DetectionGrouping.collapse(list, GroupMode.ALL, 60, { it.cam }, { it.at }, { it.pic }, { c, _ -> c }))
        assertEquals(listOf("a", "b"), run(list, GroupMode.ALL).sorted())
    }

    @Test
    fun eachVisitBorrowsOnlyWithinItself() {
        val list = listOf(
            e("c", 0, false, "a"), e("c", 10, true, "b"),        // one visit: a borrows b
            e("c", 300, true, "c"), e("c", 310, false, "d"),     // another: first has its own picture
        )
        assertEquals(listOf("c", "a+b"), run(list, GroupMode.FIRST))
    }

    @Test
    fun theDefaultsKeepTheOldBehaviour() {
        val list = listOf(e("c", 0, false, "a"), e("c", 10, true, "b"))
        assertEquals(listOf("a"), DetectionGrouping.collapse(list, GroupMode.FIRST, 60, { it.cam }, { it.at }).map { it.name })
    }
}
