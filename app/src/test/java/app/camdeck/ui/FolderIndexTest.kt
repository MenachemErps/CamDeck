package app.camdeck.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderIndexTest {
    private data class F(val folder: String, val rank: Int, val title: String)

    private fun sections(list: List<F>) =
        FolderIndex.sections(list, folderOf = { it.folder }, rank = { it.rank }, order = { l -> l.sortedBy { it.title } })

    @Test fun foldersAreGroupedUnderTheirSource() {
        val s = sections(listOf(F("Tablet/Music/A", 0, "2"), F("Tablet/Music/A", 0, "1"), F("Share/B", 1, "x")))
        assertEquals(listOf("Tablet", "Share"), s.map { it.root })
        val a = s[0].folders.single()
        assertEquals("A", a.name)
        assertEquals("Music", a.parent)
        assertEquals(listOf("1", "2"), a.tracks.map { it.title })
    }

    @Test fun foldersAreInNaturalOrder() {
        val s = sections(listOf(F("S/Vol 10", 0, "a"), F("S/Vol 2", 0, "b"), F("S/Vol 2/Disc 1", 0, "c")))
        assertEquals(listOf("Vol 2", "Disc 1", "Vol 10"), s.single().folders.map { it.name })
        assertEquals("Vol 2", s.single().folders[1].parent)
    }

    @Test fun songsAtTheTopOfASourceAreTheirOwnFolder() {
        val f = sections(listOf(F("Share", 1, "a"))).single().folders.single()
        assertEquals("Share", f.name)
        assertEquals("", f.parent)
    }

    @Test fun songsWithoutAFolderAreLeftOut() = assertTrue(sections(listOf(F("", 0, "a"), F("/", 0, "b"))).isEmpty())

    @Test fun sectionsGoByRankThenName() {
        val s = sections(listOf(F("Zemer/x", 2, "a"), F("B share/y", 1, "b"), F("A share/z", 1, "c"), F("Tablet/w", 0, "d")))
        assertEquals(listOf("Tablet", "A share", "B share", "Zemer"), s.map { it.root })
    }
}
