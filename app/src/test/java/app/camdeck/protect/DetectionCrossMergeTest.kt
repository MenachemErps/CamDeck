package app.camdeck.protect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectionCrossMergeTest {
    private class D(val name: String, val at: Long, val pic: Boolean = true)

    private fun d(sec: Int, name: String, pic: Boolean = true) = D(name, sec * 1000L, pic)

    private fun run(unifi: List<D>, tablet: List<D>, pick: CrossPick = CrossPick.UNIFI, window: Int = 10): List<String> =
        DetectionCrossMerge.merge(
            unifi, tablet, window, pick, { it.at }, { it.pic },
            { chosen, donor -> D(chosen.name + "+" + donor.name, chosen.at, true) },
        ).map { it.name }.sorted()

    @Test
    fun withOneSideEmptyNothingChanges() {
        assertEquals(listOf("t"), run(emptyList(), listOf(d(0, "t"))))
        assertEquals(listOf("u"), run(listOf(d(0, "u")), emptyList()))
        assertEquals(emptyList<String>(), run(emptyList(), emptyList()))
    }

    @Test
    fun withUnifiKeptTheTabletsInsideTheWindowAreHiddenAndTheOthersStay() {
        val r = run(listOf(d(100, "u")), listOf(d(103, "t1"), d(95, "t2"), d(111, "t3")))
        assertEquals(listOf("t3", "u"), r)
    }

    @Test
    fun theEndOfTheWindowCountsAsTheSameMoment() {
        assertEquals(listOf("u"), run(listOf(d(0, "u")), listOf(d(10, "t"))))
        assertEquals(listOf("t", "u"), run(listOf(d(0, "u")), listOf(d(11, "t"))))
        assertEquals(listOf("u"), run(listOf(d(10, "u")), listOf(d(0, "t"))))
    }

    @Test
    fun oneUnifiDetectionHidesEveryTabletOneInsideItsWindow() {
        assertEquals(listOf("u"), run(listOf(d(50, "u")), listOf(d(46, "t1"), d(52, "t2"), d(58, "t3"))))
    }

    @Test
    fun twoUnifiDetectionsFarApartKeepTheirOwnTabletOnesIndependently() {
        val r = run(listOf(d(0, "u1"), d(100, "u2")), listOf(d(3, "t1"), d(50, "t2"), d(103, "t3")))
        assertEquals(listOf("t2", "u1", "u2"), r)
    }

    @Test
    fun withTheTabletsKeptTheUnifiOnesAreHidden() {
        assertEquals(listOf("t1"), run(listOf(d(100, "u")), listOf(d(103, "t1")), CrossPick.TABLET))
        assertEquals(listOf("t1", "u2"), run(listOf(d(100, "u"), d(130, "u2")), listOf(d(103, "t1")), CrossPick.TABLET))
    }

    @Test
    fun withWhicheverCameFirstTheLaterOneIsHidden() {
        assertEquals(listOf("u"), run(listOf(d(100, "u")), listOf(d(104, "t")), CrossPick.FIRST))
        assertEquals(listOf("t"), run(listOf(d(104, "u")), listOf(d(100, "t")), CrossPick.FIRST))
    }

    @Test
    fun withWhicheverCameFirstAHiddenOneDoesNotHideALaterOneOfItsOwnKind() {
        // u at 0 stays, t at 5 is hidden by it, u2 at 8 is of the same kind as u and has no earlier tablet detection that stays: it stays.
        assertEquals(listOf("u", "u2"), run(listOf(d(0, "u"), d(8, "u2")), listOf(d(5, "t")), CrossPick.FIRST))
    }

    @Test
    fun atTheSameTimeUnifiStaysWithWhicheverCameFirst() {
        assertEquals(listOf("u"), run(listOf(d(10, "u")), listOf(d(10, "t")), CrossPick.FIRST))
    }

    @Test
    fun aHiddenDetectionLendsItsPictureToTheOneThatStaysWhenItHasNone() {
        assertEquals(listOf("u+t"), run(listOf(d(100, "u", pic = false)), listOf(d(103, "t", pic = true))))
        assertEquals(listOf("t+u"), run(listOf(d(100, "u", pic = true)), listOf(d(103, "t", pic = false)), CrossPick.TABLET))
        assertEquals(listOf("u+t"), run(listOf(d(100, "u", pic = false)), listOf(d(104, "t", pic = true)), CrossPick.FIRST))
    }

    @Test
    fun nothingIsBorrowedWhenTheOneThatStaysHasAPictureOrTheOtherIsFarAwayOrHasNone() {
        assertEquals(listOf("u"), run(listOf(d(100, "u", pic = true)), listOf(d(103, "t", pic = true))))
        // Outside the window nothing is hidden and nothing is lent.
        assertEquals(listOf("t", "u"), run(listOf(d(100, "u", pic = false)), listOf(d(130, "t", pic = true))))
        // The hidden one has no picture either.
        assertEquals(listOf("u"), run(listOf(d(100, "u", pic = false)), listOf(d(103, "t", pic = false))))
    }

    @Test
    fun theNearestHiddenOneLendsItsPicture() {
        val r = run(listOf(d(100, "u", pic = false)), listOf(d(92, "far", pic = true), d(101, "near", pic = true)))
        assertEquals(listOf("u+near"), r)
    }

    @Test
    fun theWindowIsHeldToThreeToSixtySeconds() {
        assertEquals(3, DetectionCrossMerge.clampWindow(0))
        assertEquals(3, DetectionCrossMerge.clampWindow(-5))
        assertEquals(10, DetectionCrossMerge.clampWindow(10))
        assertEquals(60, DetectionCrossMerge.clampWindow(1000))
        // A window of 0 behaves as 3 seconds.
        assertEquals(listOf("u"), run(listOf(d(0, "u")), listOf(d(3, "t")), window = 0))
        assertEquals(listOf("t", "u"), run(listOf(d(0, "u")), listOf(d(4, "t")), window = 0))
    }

    @Test
    fun detectionsAreOnlyComparedWhenTheyAreKnownToBeAboutTheSameCamera() {
        assertFalse(DetectionCrossMerge.canMatch("", 3))
        assertTrue(DetectionCrossMerge.canMatch("cam-abc", 3))
        assertTrue(DetectionCrossMerge.canMatch("cam-abc", 0))
        assertTrue(DetectionCrossMerge.canMatch("*", 1))
        assertFalse(DetectionCrossMerge.canMatch("*", 2))
        assertFalse(DetectionCrossMerge.canMatch("*", 0))
    }

    @Test
    fun theChoiceOfWhichOneStaysIsReadFromItsKeyAndAnythingElseIsUnifi() {
        for (p in CrossPick.entries) assertEquals(p, CrossPick.of(p.key))
        assertEquals(CrossPick.UNIFI, CrossPick.of(null))
        assertEquals(CrossPick.UNIFI, CrossPick.of(""))
        assertEquals(CrossPick.UNIFI, CrossPick.of("TABLET"))
        assertEquals(CrossPick.UNIFI, CrossPick.of("nonsense"))
    }

    @Test
    fun theResultKeepsUnifisFirstAndThenTheTabletsInTheirOwnOrder() {
        val u = listOf(d(0, "u1"), d(200, "u2"))
        val t = listOf(d(100, "t1"), d(300, "t2"))
        val out = DetectionCrossMerge.merge(u, t, 10, CrossPick.UNIFI, { it.at }).map { it.name }
        assertEquals(listOf("u1", "u2", "t1", "t2"), out)
    }
}
