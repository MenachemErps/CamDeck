package app.camdeck.music

import app.camdeck.music.ZemerNasPlan.LocalSong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Review pass 9: Recopy as MP3 puts each MP3 next to the Ogg it replaces. */
class ZemerNasOldFolderTest {
    private fun song(id: Long, title: String, track: Int, albumArtist: String = "Shmueli Ungar") =
        LocalSong(id, title, "Shmueli Ungar", albumArtist, "Hamalach", track, "$title.ogg", 1000L + id, 10L)

    @Test
    fun redoneSongsGoToTheirOldFolderUnderTheOldName() {
        val a = song(1, "Hamalach", 1)
        val b = song(2, "Neshama", 2)
        val l = ZemerNasPlan.Ledger()
        // Copied earlier into a folder named after the song's own artist, before album artists were filled in.
        l.put(a, "Zemer\\Old Artist\\Hamalach\\01 Hamalach.ogg", verified = true)
        l.put(b, "Zemer\\Old Artist\\Hamalach\\02 Neshama.ogg", verified = true)
        val plan = ZemerNasPlan.inOldFolders(ZemerNasPlan.plan(listOf(a, b), "Zemer", mp3 = true), setOf(1L, 2L), l)
        assertEquals(
            listOf("Zemer\\Old Artist\\Hamalach\\01 Hamalach.mp3", "Zemer\\Old Artist\\Hamalach\\02 Neshama.mp3"),
            plan.map { it.path },
        )
        assertTrue(plan.all { it.folder == "Zemer\\Old Artist\\Hamalach" && it.convert })
    }

    @Test
    fun newSongsAreLeftWhereThePlanPutsThem() {
        val a = song(1, "Hamalach", 1)
        val n = song(3, "Brand new", 3)
        val l = ZemerNasPlan.Ledger()
        l.put(a, "Zemer\\Old Artist\\Hamalach\\01 Hamalach.ogg", verified = true)
        val plain = ZemerNasPlan.plan(listOf(a, n), "Zemer", mp3 = true)
        val plan = ZemerNasPlan.inOldFolders(plain, setOf(1L), l)
        assertEquals(plain.first { it.song.id == 3L }, plan.first { it.song.id == 3L })
        assertEquals("Zemer\\Old Artist\\Hamalach\\01 Hamalach.mp3", plan.first { it.song.id == 1L }.path)
    }

    @Test
    fun pathsStayDifferent() {
        val a = song(1, "X", 0)
        val b = song(2, "X", 0)
        val l = ZemerNasPlan.Ledger()
        l.put(a, "Zemer\\A\\Hamalach\\X.ogg", verified = true)
        l.put(b, "Zemer\\A\\Hamalach\\X.opus", verified = true)
        val plan = ZemerNasPlan.inOldFolders(ZemerNasPlan.plan(listOf(a, b), "Zemer", mp3 = true), setOf(1L, 2L), l)
        assertEquals(2, plan.map { it.path.lowercase() }.toSet().size)
    }

    @Test
    fun nothingToRedoChangesNothing() {
        val a = song(1, "Hamalach", 1)
        val plain = ZemerNasPlan.plan(listOf(a), "Zemer", mp3 = true)
        assertEquals(plain, ZemerNasPlan.inOldFolders(plain, emptySet(), ZemerNasPlan.Ledger()))
    }
}
