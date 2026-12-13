package app.camdeck.info

import org.junit.Assert.assertEquals
import org.junit.Test

class LabelTextTest {
    @Test
    fun percentsAreWholeNumbersInRange() {
        assertEquals(92, LabelText.percent(0.924f))
        assertEquals(93, LabelText.percent(0.926f))
        assertEquals(0, LabelText.percent(-3f))
        assertEquals(100, LabelText.percent(7f))
    }

    @Test
    fun theMostSureLabelsComeFirst() {
        val items = listOf(LabelText.Item("Tree", 0.55f), LabelText.Item("Smile", 0.93f), LabelText.Item("Dog", 0.71f))
        assertEquals("Smile 93% \u00B7 Dog 71% \u00B7 Tree 55%", LabelText.line(items))
    }

    @Test
    fun onlyTheTopFewAreShown() {
        val items = (1..12).map { LabelText.Item("L$it", 1f - it / 100f) }
        assertEquals(8, LabelText.line(items).split(" \u00B7 ").size)
        assertEquals(2, LabelText.line(items, max = 2).split(" \u00B7 ").size)
    }

    @Test
    fun nothingFoundSaysSo() {
        assertEquals("Nothing recognised with enough certainty.", LabelText.line(emptyList()))
    }
}
