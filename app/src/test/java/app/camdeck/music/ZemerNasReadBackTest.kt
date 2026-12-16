package app.camdeck.music

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Quick check: a copy that wasn't read back is on the NAS but never lets the tablet's file go ([ZemerNasPlan.Ledger]). */
class ZemerNasReadBackTest {
    private fun song(id: Long) = ZemerNasPlan.LocalSong(id, "Neshama", "Artist", "Artist", "Album", 1, "Neshama.ogg", 1000, 5)

    @Test
    fun quickCheckedCopyIsOnTheNasButNotRemovable() {
        val s = song(1)
        val l = ZemerNasPlan.Ledger()
        l.put(s, "Zemer\\Artist\\Album\\01 Neshama.mp3", verified = true, nasSize = 3000, readBack = false)
        assertTrue(l.isCopied(s))
        assertTrue(l.onNas(s))
        assertFalse(l.mayDelete(s))
        assertFalse(l.copiedAsOriginal(s))
    }

    @Test
    fun readBackCopyIsRemovable() {
        val s = song(2)
        val l = ZemerNasPlan.Ledger()
        l.put(s, "Zemer\\Artist\\Album\\01 Neshama.mp3", verified = true, nasSize = 3000)
        assertTrue(l.onNas(s))
        assertTrue(l.mayDelete(s))
    }

    @Test
    fun notReadBackIsKeptThroughJson() {
        val s = song(3)
        val l = ZemerNasPlan.Ledger()
        l.put(s, "Zemer\\Artist\\Album\\01 Neshama.mp3", verified = true, nasSize = 3000, readBack = false)
        val again = ZemerNasPlan.Ledger.fromJson(l.toJson())
        assertTrue(again.onNas(s))
        assertFalse(again.mayDelete(s))
    }

    @Test
    fun ledgerSavedBeforeQuickCheckCountsAsReadBack() {
        val l = ZemerNasPlan.Ledger.fromJson("[{\"id\":4,\"fp\":\"4:1000:5\",\"p\":\"Zemer\\\\x.ogg\",\"s\":1000,\"v\":true}]")
        assertTrue(l.mayDelete(song(4)))
    }

    @Test
    fun uncheckedCopyIsNotOnTheNas() {
        val s = song(5)
        val l = ZemerNasPlan.Ledger()
        l.put(s, "Zemer\\Artist\\Album\\01 Neshama.ogg", verified = false)
        assertFalse(l.onNas(s))
        assertFalse(l.mayDelete(s))
    }
}
