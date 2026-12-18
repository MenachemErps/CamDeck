package app.camdeck.music

import app.camdeck.music.ZemerNasPlan.LocalSong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZemerNasPlanTest {
    private fun song(
        id: Long, title: String, track: Int = 0, album: String = "Shalom", artist: String = "Baruch Levine",
        albumArtist: String = "", name: String = "$title.ogg", size: Long = 1000, modified: Long = 1,
    ) = LocalSong(id, title, artist, albumArtist, album, track, name, size, modified)

    @Test fun namesAreSafeOnAnyNas() {
        assertEquals("AC_DC", ZemerNasPlan.safeName("AC/DC"))
        assertEquals("What_ Why_", ZemerNasPlan.safeName("What? Why*"))
        assertEquals("Trailing", ZemerNasPlan.safeName("Trailing. . "))
        assertEquals("Unknown", ZemerNasPlan.safeName("  "))
        assertEquals("Unknown", ZemerNasPlan.safeName(".."))
        assertEquals(120, ZemerNasPlan.safeName("x".repeat(300)).length)
        assertEquals("שלום עליכם", ZemerNasPlan.safeName("שלום עליכם"))
    }

    @Test fun songsGoUnderArtistAndAlbum() {
        val s = song(1, "Neshama", track = 3, albumArtist = "Baruch Levine")
        assertEquals("Music\\Zemer\\Baruch Levine\\Shalom", ZemerNasPlan.folderOf("Music/Zemer", s))
        assertEquals("03 Neshama.ogg", ZemerNasPlan.fileNameOf(s))
        // No album artist: the song's artist. No album: Singles. No track number: just the title.
        val single = song(2, "Hineni", album = "", name = "x.m4a")
        assertEquals("Baruch Levine\\Singles", ZemerNasPlan.folderOf("", single))
        assertEquals("Hineni.m4a", ZemerNasPlan.fileNameOf(single))
    }

    @Test fun anOddExtensionBecomesOgg() {
        assertEquals("Song.ogg", ZemerNasPlan.fileNameOf(song(1, "Song", name = "Song")))
        assertEquals("Song.ogg", ZemerNasPlan.fileNameOf(song(1, "Song", name = "Song.weird-ext")))
    }

    @Test fun clashingNamesAreNumberedAndAlbumOrderKept() {
        val p = ZemerNasPlan.plan(listOf(song(2, "B", track = 2), song(1, "A", track = 1), song(3, "B", track = 2)), "M")
        assertEquals(listOf("M\\Baruch Levine\\Shalom\\01 A.ogg", "M\\Baruch Levine\\Shalom\\02 B.ogg", "M\\Baruch Levine\\Shalom\\02 B (2).ogg"), p.map { it.path })
    }

    @Test fun onlyACheckedCopyOfTheSameFileMayBeDeleted() {
        val s = song(1, "A")
        val l = ZemerNasPlan.Ledger()
        assertFalse(l.isCopied(s))
        l.put(s, "M\\A.ogg", verified = false)
        assertTrue(l.isCopied(s))
        assertFalse(l.mayDelete(s))
        l.put(s, "M\\A.ogg", verified = true)
        assertTrue(l.mayDelete(s))
        // The file changed on the tablet: copy again, don't delete.
        val changed = s.copy(size = 2000, modified = 2)
        assertFalse(l.isCopied(changed))
        assertFalse(l.mayDelete(changed))
    }

    @Test fun theLedgerSurvivesSavingAndJunkIsEmpty() {
        val l = ZemerNasPlan.Ledger()
        l.put(song(1, "A"), "M\\A.ogg", true)
        l.put(song(2, "B"), "M\\B.ogg", false)
        val back = ZemerNasPlan.Ledger.fromJson(l.toJson())
        assertEquals(l.entries, back.entries)
        assertTrue(ZemerNasPlan.Ledger.fromJson("not json").entries.isEmpty())
        assertTrue(ZemerNasPlan.Ledger.fromJson(null).entries.isEmpty())
    }

    @Test fun pruneForgetsOnlyUncheckedSongsThatAreGone() {
        val l = ZemerNasPlan.Ledger()
        l.put(song(1, "A"), "p1", true)
        l.put(song(2, "B"), "p2", false)
        l.put(song(3, "C"), "p3", false)
        l.prune(setOf(3L))
        assertEquals(setOf(1L, 3L), l.entries.keys)
    }

    @Test fun refreshedDownloadListForgetsAllMissingHistory() {
        val l = ZemerNasPlan.Ledger()
        l.put(song(1, "A"), "p1", true)
        l.put(song(2, "B"), "p2", false)
        l.put(song(3, "C"), "p3", true)

        assertEquals(2, l.forgetMissing(setOf(3L)))
        assertEquals(setOf(3L), l.entries.keys)
    }
}
