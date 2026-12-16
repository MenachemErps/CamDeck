package app.camdeck.music

import app.camdeck.music.ZemerNasPlan.LocalSong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZemerNasPlanMp3Test {
    private fun song(id: Long, title: String, name: String, track: Int = 1, size: Long = 1000, modified: Long = 5) =
        LocalSong(id, title, "Artist", "Artist", "Album", track, name, size, modified)

    @Test
    fun withMp3OffTheNamesKeepTheirType() {
        val p = ZemerNasPlan.plan(listOf(song(1, "Neshama", "x.ogg")), "Zemer")
        assertEquals("Zemer\\Artist\\Album\\01 Neshama.ogg", p[0].path)
        assertFalse(p[0].convert)
    }

    @Test
    fun withMp3OnAnOggBecomesAnMp3AndIsMarkedToConvert() {
        val p = ZemerNasPlan.plan(listOf(song(1, "Neshama", "x.ogg")), "Zemer", mp3 = true)
        assertEquals("Zemer\\Artist\\Album\\01 Neshama.mp3", p[0].path)
        assertTrue(p[0].convert)
    }

    @Test
    fun aSongThatIsAnMp3AlreadyIsCopiedAsItIs() {
        val p = ZemerNasPlan.plan(listOf(song(1, "Neshama", "x.MP3")), "Zemer", mp3 = true)
        assertEquals("Zemer\\Artist\\Album\\01 Neshama.mp3", p[0].path)
        assertFalse(p[0].convert)
    }

    @Test
    fun twoSongsWithTheSameNameAreNumberedAfterTheTypeChanges() {
        // One is an Ogg that becomes "01 Same.mp3", the other already is "01 Same.mp3": they must not meet on the NAS.
        val p = ZemerNasPlan.plan(listOf(song(1, "Same", "a.ogg"), song(2, "Same", "b.mp3")), "Zemer", mp3 = true)
        assertEquals(2, p.map { it.path.lowercase() }.toSet().size)
        assertTrue(p.any { it.path.endsWith("01 Same (2).mp3") })
    }

    @Test
    fun theLedgerKeepsTheSizeOfTheFileOnTheNas() {
        val s = song(7, "T", "t.ogg", size = 5000)
        val l = ZemerNasPlan.Ledger()
        l.put(s, "Zemer\\a.mp3", verified = true, nasSize = 9000)
        val back = ZemerNasPlan.Ledger.fromJson(l.toJson())
        assertEquals(9000L, back.entries.getValue(7).nasSize)
        assertEquals(5000L, back.entries.getValue(7).size)
        assertTrue(back.mayDelete(s))
    }

    @Test
    fun aPlainCopyHasTheSameSizeOnTheNas() {
        val s = song(8, "T", "t.ogg", size = 5000)
        val l = ZemerNasPlan.Ledger()
        l.put(s, "Zemer\\a.ogg", verified = true)
        assertEquals(5000L, l.entries.getValue(8).nasSize)
    }

    @Test
    fun aLedgerSavedBeforeMp3ExistedStillReadsAndAssumesTheSameSize() {
        val old = """[{"id":3,"fp":"3:1000:5","p":"Zemer\\a.ogg","s":1000,"v":true}]"""
        val back = ZemerNasPlan.Ledger.fromJson(old)
        assertEquals(1000L, back.entries.getValue(3).nasSize)
        assertTrue(back.mayDelete(song(3, "T", "t.ogg", size = 1000, modified = 5)))
    }

    @Test
    fun aSongThatChangedIsNoLongerMarkedCopied() {
        val s = song(9, "T", "t.ogg", size = 5000, modified = 5)
        val l = ZemerNasPlan.Ledger()
        l.put(s, "Zemer\\a.mp3", verified = true, nasSize = 9000)
        assertFalse(l.isCopied(s.copy(modified = 6)))
        assertFalse(l.mayDelete(s.copy(size = 5001)))
    }
}
