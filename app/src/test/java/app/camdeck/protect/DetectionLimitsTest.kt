package app.camdeck.protect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectionLimitsTest {
    @Test
    fun theNumberShownIsHeldToTwoThroughThirty() {
        assertEquals(2, DetectionLimits.clampShown(-3))
        assertEquals(2, DetectionLimits.clampShown(0))
        assertEquals(2, DetectionLimits.clampShown(1))
        assertEquals(5, DetectionLimits.clampShown(5))
        assertEquals(30, DetectionLimits.clampShown(30))
        assertEquals(30, DetectionLimits.clampShown(99))
    }

    @Test
    fun theKeepTimeIsHeldToTenMinutesThroughTwentyFourHours() {
        assertEquals(10, DetectionLimits.clampKeep(-1))
        assertEquals(10, DetectionLimits.clampKeep(1))
        assertEquals(60, DetectionLimits.clampKeep(60))
        assertEquals(1440, DetectionLimits.clampKeep(1440))
        assertEquals(1440, DetectionLimits.clampKeep(5000))
        assertEquals(3_600_000L, DetectionLimits.keepMs(60))
        assertEquals(86_400_000L, DetectionLimits.keepMs(100_000))
        assertEquals(600_000L, DetectionLimits.keepMs(0))
    }

    @Test
    fun whatIsHeldInMemoryPerCameraIsTwiceWhatIsShownWithinALimit() {
        assertEquals(12, DetectionLimits.rawPerCamera(0))
        assertEquals(12, DetectionLimits.rawPerCamera(2))
        assertEquals(12, DetectionLimits.rawPerCamera(5))
        assertEquals(12, DetectionLimits.rawPerCamera(6))
        assertEquals(14, DetectionLimits.rawPerCamera(7))
        assertEquals(30, DetectionLimits.rawPerCamera(15))
        assertEquals(60, DetectionLimits.rawPerCamera(30))
        assertEquals(60, DetectionLimits.rawPerCamera(99))
    }

    @Test
    fun theKeepChoicesIncludeTheCurrentValueSortedOnce() {
        assertEquals(listOf(30, 60, 120, 240, 480, 720, 1440), DetectionLimits.keepChoices(60))
        assertEquals(listOf(30, 60, 90, 120, 240, 480, 720, 1440), DetectionLimits.keepChoices(90))
        assertEquals(listOf(10, 30, 60, 120, 240, 480, 720, 1440), DetectionLimits.keepChoices(1))
        assertEquals(listOf(30, 60, 120, 240, 480, 720, 1440), DetectionLimits.keepChoices(99_999))
    }

    @Test
    fun theKeepLabelsAreShortAndPlain() {
        assertEquals("30 min", DetectionLimits.keepLabel(30))
        assertEquals("1 h", DetectionLimits.keepLabel(60))
        assertEquals("90 min", DetectionLimits.keepLabel(90))
        assertEquals("12 h", DetectionLimits.keepLabel(720))
        assertEquals("24 h", DetectionLimits.keepLabel(1440))
        assertEquals("10 min", DetectionLimits.keepLabel(10))
    }

    @Test
    fun aFullDayOfThirtyPerCameraStaysWithinTheBounds() {
        // Three cameras, each at the most the strip can show: nothing in memory or on disk can exceed its limit.
        val perCamera = DetectionLimits.rawPerCamera(DetectionLimits.MAX_SHOWN)
        assertTrue(perCamera * 3 <= DetectionLimits.MAX_KEPT_ALL * 2)
        assertTrue(DetectionIndex.perCamera(DetectionLimits.MAX_SHOWN) * 3 <= DetectionIndex.ABS_MAX)
    }

    // ---- the memory budget

    private class P(val at: Long, val bytes: Long)

    private fun trim(items: List<P>, budget: Long) = DetectionBudget.trim(items, budget, { it.bytes }, { it.at })

    @Test
    fun withinTheBudgetNothingChangesAndTheSameListComesBack() {
        val list = listOf(P(3, 40), P(2, 40), P(1, 20))
        assertSame(list, trim(list, 100))
        assertSame(list, trim(list, 1000))
    }

    @Test
    fun overTheBudgetTheOldestAreDroppedFirst() {
        val list = listOf(P(3, 40), P(2, 40), P(1, 40))
        val out = trim(list, 100)
        assertEquals(listOf(3L, 2L), out.map { it.at })
    }

    @Test
    fun theNewestIsKeptEvenWhenItAloneIsOverTheBudget() {
        val list = listOf(P(2, 500), P(1, 10))
        assertEquals(listOf(2L), trim(list, 100).map { it.at })
        assertEquals(listOf(5L), trim(listOf(P(5, 500), P(4, 500)), 100).map { it.at })
    }

    @Test
    fun oncePictureDoesntFitNoOlderPictureIsSqueezedInAfterIt() {
        // 60 + 60 > 100, so the second (older) doesn't fit; the third is small enough but is older still, so it goes too.
        val list = listOf(P(3, 60), P(2, 60), P(1, 10))
        assertEquals(listOf(3L), trim(list, 100).map { it.at })
    }

    @Test
    fun anItemWithNoPictureCostsNothingAndIsAlwaysKept() {
        val list = listOf(P(4, 60), P(3, 60), P(2, 0), P(1, 5))
        val out = trim(list, 100)
        assertEquals(listOf(4L, 2L), out.map { it.at })
    }

    @Test
    fun theOrderOfTheInputIsKeptWhateverItIs() {
        val list = listOf(P(1, 40), P(3, 40), P(2, 40))
        // Newest two (3 and 2) are kept, in the order they were given.
        assertEquals(listOf(3L, 2L), trim(list, 100).map { it.at })
    }

    @Test
    fun emptyAndSingleListsAreLeftAlone() {
        val one = listOf(P(1, 9_999))
        assertSame(one, trim(one, 1))
        assertTrue(trim(emptyList(), 1).isEmpty())
    }

    @Test
    fun aNegativeSizeCountsAsNothing() {
        val list = listOf(P(2, -5), P(1, 90))
        assertEquals(2, trim(list, 100).size)
    }
}
