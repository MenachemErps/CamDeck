package app.camdeck.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimalSearchTest {
    private val all = SettingsIndex.all

    @Test
    fun theAnimalSettingsAreFoundOnTheMovementPage() {
        val r = SettingsSearch.search("animals", all)
        assertTrue(r.isNotEmpty())
        assertEquals(SettingsPage.MOTION, r.first().page)
        assertEquals("Show animals", r.first().label)
    }

    @Test
    fun thePercentageIsFoundByItsOwnWords() {
        for (q in listOf("animal percent", "how sure", "animal confidence", "dog cat")) {
            val r = SettingsSearch.search(q, all)
            assertTrue(q, r.any { it.page == SettingsPage.MOTION })
        }
    }
}
