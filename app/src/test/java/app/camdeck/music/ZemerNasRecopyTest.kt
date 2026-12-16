package app.camdeck.music

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which songs Recopy as MP3 may redo ([ZemerNasPlan.Ledger.copiedAsOriginal]). */
class ZemerNasRecopyTest {
    private fun song(id: Long, name: String = "Neshama.ogg", modified: Long = 5) =
        ZemerNasPlan.LocalSong(id, "Neshama", "Artist", "Album artist", "Album", 1, name, 1000, modified)

    @Test
    fun oggCopyCanBeRedone() {
        val s = song(1)
        val l = ZemerNasPlan.Ledger()
        l.put(s, "Zemer\\Album artist\\Album\\01 Neshama.ogg", verified = true)
        assertTrue(l.copiedAsOriginal(s))
    }

    @Test
    fun mp3CopyIsNotRedone() {
        val s = song(2)
        val l = ZemerNasPlan.Ledger()
        l.put(s, "Zemer\\Album artist\\Album\\01 Neshama.mp3", verified = true, nasSize = 3000)
        assertFalse(l.copiedAsOriginal(s))
    }

    @Test
    fun songThatIsAlreadyAnMp3IsNotRedone() {
        val s = song(3, name = "Neshama.mp3")
        val l = ZemerNasPlan.Ledger()
        l.put(s, "Zemer\\Album artist\\Album\\01 Neshama.mp3", verified = true)
        assertFalse(l.copiedAsOriginal(s))
    }

    @Test
    fun songThatChangedOnTheTabletIsNotRedone() {
        val s = song(4)
        val l = ZemerNasPlan.Ledger()
        l.put(s, "Zemer\\Album artist\\Album\\01 Neshama.ogg", verified = true)
        assertFalse(l.copiedAsOriginal(song(4, modified = 9)))
    }

    @Test
    fun uncheckedCopyIsNotRedone() {
        val s = song(5)
        val l = ZemerNasPlan.Ledger()
        l.put(s, "Zemer\\Album artist\\Album\\01 Neshama.ogg", verified = false)
        assertFalse(l.copiedAsOriginal(s))
    }

    @Test
    fun songNeverCopiedIsNotRedone() {
        assertFalse(ZemerNasPlan.Ledger().copiedAsOriginal(song(6)))
    }
}
