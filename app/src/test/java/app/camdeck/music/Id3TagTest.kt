package app.camdeck.music

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Id3TagTest {
    private fun fields(title: String = "Song", artist: String = "A", albumArtist: String = "B", album: String = "C", track: Int = 3) =
        Id3Tag.Fields(title, artist, albumArtist, album, track)

    /** The frames of a tag as id -> data, read back the way a player reads them. */
    private fun frames(tag: ByteArray): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        var at = 10
        val end = 10 + sizeOf(tag)
        while (at + 10 <= end) {
            val id = String(tag, at, 4, Charsets.ISO_8859_1)
            val size = ((tag[at + 4].toInt() and 0xFF) shl 24) or ((tag[at + 5].toInt() and 0xFF) shl 16) or
                ((tag[at + 6].toInt() and 0xFF) shl 8) or (tag[at + 7].toInt() and 0xFF)
            out[id] = tag.copyOfRange(at + 10, at + 10 + size)
            at += 10 + size
        }
        assertEquals(end, at)
        return out
    }

    private fun sizeOf(tag: ByteArray): Int =
        (tag[6].toInt() shl 21) or (tag[7].toInt() shl 14) or (tag[8].toInt() shl 7) or tag[9].toInt()

    /** Where the first zero byte at or after [from] is. */
    private fun zeroAt(d: ByteArray, from: Int): Int {
        var i = from
        while (d[i].toInt() != 0) i++
        return i
    }

    private fun utf16(data: ByteArray): String {
        assertEquals(1, data[0].toInt()) // UTF-16 with a byte-order mark
        assertEquals(0xFF, data[1].toInt() and 0xFF)
        assertEquals(0xFE, data[2].toInt() and 0xFF)
        return String(data, 3, data.size - 3, Charsets.UTF_16LE)
    }

    @Test
    fun headerIsId3v23WithASyncsafeSize() {
        val tag = Id3Tag.build(fields(), null)
        assertEquals("ID3", String(tag, 0, 3, Charsets.ISO_8859_1))
        assertEquals(3, tag[3].toInt())
        assertEquals(0, tag[4].toInt())
        assertEquals(0, tag[5].toInt())
        // The size counts everything after the 10-byte header, and no size byte has its top bit set.
        assertEquals(tag.size - 10, sizeOf(tag))
        for (i in 6..9) assertTrue(tag[i].toInt() in 0..0x7F)
    }

    @Test
    fun syncsafeSplitsTheNumberIntoSevenBitGroups() {
        assertArrayEquals(byteArrayOf(0, 0, 0, 0), Id3Tag.syncsafe(0))
        assertArrayEquals(byteArrayOf(0, 0, 0, 127), Id3Tag.syncsafe(127))
        assertArrayEquals(byteArrayOf(0, 0, 1, 0), Id3Tag.syncsafe(128))
        assertArrayEquals(byteArrayOf(0, 0, 0x7F, 0x7F), Id3Tag.syncsafe(16383))
        assertArrayEquals(byteArrayOf(0, 1, 0, 0), Id3Tag.syncsafe(16384))
        assertArrayEquals(byteArrayOf(0, 0, 0x10, 0x27), Id3Tag.syncsafe(2087)) // 2087 = 16 * 128 + 39
    }

    @Test
    fun textFramesCarryHebrewAndTheTrackNumber() {
        val title = "\u05E9\u05DC\u05D5\u05DD \u05E2\u05DC\u05D9\u05DB\u05DD"
        val f = frames(Id3Tag.build(fields(title = title, artist = "A, Guest", albumArtist = "B", album = "C", track = 7), null))
        assertEquals(title, utf16(f.getValue("TIT2")))
        assertEquals("A, Guest", utf16(f.getValue("TPE1")))
        assertEquals("B", utf16(f.getValue("TPE2")))
        assertEquals("C", utf16(f.getValue("TALB")))
        assertEquals("7", utf16(f.getValue("TRCK")))
    }

    @Test
    fun emptyValuesAreLeftOutAndAnEmptyTagIsEmpty() {
        val f = frames(Id3Tag.build(fields(artist = "", albumArtist = " ", album = "", track = 0), null))
        assertEquals(setOf("TIT2"), f.keys)
        assertEquals(0, Id3Tag.build(fields(title = "", artist = "", albumArtist = "", album = "", track = 0), null).size)
    }

    @Test
    fun coverGoesInAnApicFrameAsAFrontCover() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 4, 5)
        val f = frames(Id3Tag.build(fields(), jpeg))
        val d = f.getValue("APIC")
        assertEquals(0, d[0].toInt()) // description is ISO-8859-1
        val mimeEnd = zeroAt(d, 1)
        assertEquals("image/jpeg", String(d, 1, mimeEnd - 1, Charsets.ISO_8859_1))
        assertEquals(3, d[mimeEnd + 1].toInt()) // front cover
        assertEquals(0, d[mimeEnd + 2].toInt()) // empty description
        assertArrayEquals(jpeg, d.copyOfRange(mimeEnd + 3, d.size))
    }

    @Test
    fun aPngIsLabelledAsPng() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A)
        val d = frames(Id3Tag.build(fields(), png)).getValue("APIC")
        assertEquals("image/png", String(d, 1, zeroAt(d, 1) - 1, Charsets.ISO_8859_1))
    }

    @Test
    fun noCoverMeansNoApicFrame() {
        assertTrue("APIC" !in frames(Id3Tag.build(fields(), null)).keys)
        assertTrue("APIC" !in frames(Id3Tag.build(fields(), ByteArray(0))).keys)
    }
}
