package app.camdeck.music

import app.camdeck.music.ZemerNasPlan.LocalSong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ZemerNasRecheckTest {
    private fun song(id: Long, size: Long = 1000) = LocalSong(id, "Song $id", "A", "A", "Album", 0, "Song $id.ogg", size, 5)

    private fun ledgerOf(vararg songs: LocalSong, nasSize: (LocalSong) -> Long = { it.size }): ZemerNasPlan.Ledger {
        val l = ZemerNasPlan.Ledger()
        for (s in songs) l.put(s, "Zemer\\A\\Album\\${s.title}.ogg", verified = true, nasSize = nasSize(s))
        return l
    }

    @Test
    fun everythingThereMeansNothingIsForgotten() {
        val a = song(1)
        val b = song(2)
        val r = ZemerNasRecheck.check(ledgerOf(a, b), listOf(a, b)) { 1000L }
        assertEquals(2, r.total)
        assertEquals(2, r.checked)
        assertTrue(r.missing.isEmpty())
        assertEquals(0, r.differentSize)
        assertNull(r.stoppedBy)
    }

    @Test
    fun aFileGoneFromTheNasIsListed() {
        val a = song(1)
        val b = song(2)
        val r = ZemerNasRecheck.check(ledgerOf(a, b), listOf(a, b)) { path -> if ("Song 2" in path) null else 1000L }
        assertEquals(listOf(2L), r.missing)
    }

    @Test
    fun aFileWithAnotherSizeIsCountedAndLeftAlone() {
        val a = song(1)
        val r = ZemerNasRecheck.check(ledgerOf(a), listOf(a)) { 999L }
        assertTrue(r.missing.isEmpty())
        assertEquals(1, r.differentSize)
    }

    @Test
    fun aConvertedSongIsComparedWithTheSizeOfItsMp3() {
        val a = song(1, size = 5000)
        val l = ledgerOf(a) { 2000L }
        val r = ZemerNasRecheck.check(l, listOf(a)) { 2000L }
        assertTrue(r.missing.isEmpty())
        assertEquals(0, r.differentSize)
    }

    @Test
    fun aSongChangedOnTheTabletIsNotAsked() {
        val old = song(1, size = 1000)
        val l = ledgerOf(old)
        val changed = old.copy(size = 2000)
        var asked = 0
        val r = ZemerNasRecheck.check(l, listOf(changed)) { asked++; null }
        assertEquals(0, asked)
        assertEquals(0, r.total)
    }

    @Test
    fun aSongThatWasNeverCopiedIsNotAsked() {
        var asked = 0
        val r = ZemerNasRecheck.check(ZemerNasPlan.Ledger(), listOf(song(1))) { asked++; null }
        assertEquals(0, asked)
        assertEquals(0, r.total)
    }

    @Test
    fun aCopyThatWasNeverCheckedIsNotAsked() {
        val a = song(1)
        val l = ZemerNasPlan.Ledger()
        l.put(a, "Zemer\\A\\Album\\Song 1.ogg", verified = false)
        var asked = 0
        ZemerNasRecheck.check(l, listOf(a)) { asked++; null }
        assertEquals(0, asked)
    }

    @Test
    fun whenTheNasStopsAnsweringWhatWasFoundIsKeptAndTheRestIsNotGuessed() {
        val songs = (1L..5L).map { song(it) }
        val l = ledgerOf(*songs.toTypedArray())
        var n = 0
        val r = ZemerNasRecheck.check(l, songs) { _ ->
            n++
            when {
                n == 2 -> null
                n >= 4 -> throw IOException("The connection to the NAS was closed.")
                else -> 1000L
            }
        }
        assertEquals(5, r.total)
        assertEquals(3, r.checked)
        assertEquals(listOf(songs[1].id), r.missing)
        assertNotNull(r.stoppedBy)
    }

    @Test
    fun theLedgerItselfIsNotChangedByTheCheck() {
        val a = song(1)
        val l = ledgerOf(a)
        ZemerNasRecheck.check(l, listOf(a)) { null }
        assertTrue(l.isCopied(a))
    }

    // ---- the words

    @Test
    fun messageForNothingToCheck() {
        val r = ZemerNasRecheck.check(ZemerNasPlan.Ledger(), emptyList()) { 1L }
        assertTrue(ZemerNasRecheck.message(r, null).startsWith("Nothing to check"))
    }

    @Test
    fun messageWhenAllAreThere() {
        val a = song(1)
        val b = song(2)
        val r = ZemerNasRecheck.check(ledgerOf(a, b), listOf(a, b)) { 1000L }
        assertEquals("Checked all 2 songs. Every one is on the NAS.", ZemerNasRecheck.message(r, null))
    }

    @Test
    fun messageWhenOneIsGoneUsesTheSingular() {
        val a = song(1)
        val r = ZemerNasRecheck.check(ledgerOf(a), listOf(a)) { null }
        val text = ZemerNasRecheck.message(r, null)
        assertTrue(text, "1 song was gone" in text)
        assertTrue(text, "it is forgotten" in text)
        assertFalse(text, "songs" in text)
    }

    @Test
    fun messageWhenSeveralAreGoneUsesThePlural() {
        val a = song(1)
        val b = song(2)
        val r = ZemerNasRecheck.check(ledgerOf(a, b), listOf(a, b)) { null }
        val text = ZemerNasRecheck.message(r, null)
        assertTrue(text, "2 songs were gone" in text)
        assertTrue(text, "they are forgotten" in text)
    }

    @Test
    fun messageWhenItStoppedSaysWhere() {
        val songs = (1L..3L).map { song(it) }
        var n = 0
        val r = ZemerNasRecheck.check(ledgerOf(*songs.toTypedArray()), songs) { _ -> if (++n == 2) throw IOException("x") else 1000L }
        val text = ZemerNasRecheck.message(r, "The connection to the NAS was closed.")
        assertTrue(text, text.startsWith("Stopped after 1 of 3 (The connection to the NAS was closed.)."))
        assertTrue(text, "None of those was missing." in text)
    }

    @Test
    fun messageMentionsFilesWithAnotherSize() {
        val a = song(1)
        val r = ZemerNasRecheck.check(ledgerOf(a), listOf(a)) { 7L }
        assertTrue(ZemerNasRecheck.message(r, null).contains("1 file(s) on the NAS have a different size"))
    }
}
