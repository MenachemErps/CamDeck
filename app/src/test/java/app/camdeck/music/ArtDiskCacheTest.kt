package app.camdeck.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtDiskCacheTest {
    private fun e(name: String, size: Long, used: Long) = ArtDiskCache.Entry(name, size, used)

    @Test fun nothingIsDeletedWhileItFits() =
        assertTrue(ArtDiskCache.trimPlan(listOf(e("a", 40, 1), e("b", 40, 2)), 100).isEmpty())

    @Test fun theLeastRecentlyShownGoFirstUntilItFits() {
        val plan = ArtDiskCache.trimPlan(listOf(e("new", 40, 30), e("old", 40, 10), e("mid", 40, 20)), 90)
        assertEquals(listOf("old"), plan)
    }

    @Test fun moreThanOneIsDeletedWhenNeeded() {
        val plan = ArtDiskCache.trimPlan(listOf(e("c", 50, 3), e("a", 50, 1), e("b", 50, 2)), 60)
        assertEquals(listOf("a", "b"), plan)
    }

    @Test fun anEmptyFolderNeedsNothing() = assertTrue(ArtDiskCache.trimPlan(emptyList(), 10).isEmpty())

    @Test fun theFileNameIsStablePerKey() {
        assertEquals(ArtDiskCache.fileName(255L), ArtDiskCache.fileName(255L))
        assertEquals("aff.jpg", ArtDiskCache.fileName(255L))
        assertTrue(ArtDiskCache.fileName(-1L).endsWith(".jpg"))
    }
}
