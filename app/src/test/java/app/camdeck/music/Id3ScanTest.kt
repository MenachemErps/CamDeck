package app.camdeck.music

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Id3ScanTest {
    private val fields = Id3Tag.Fields("Title", "Artist", "Artist", "Album", 3)

    /** Bigger than 127 bytes and than 16 KB, so every byte of the sync-safe size matters. */
    private val cover = ByteArray(300_000) { (it % 251).toByte() }.also { it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte() }
    private val picture = Id3Tag.pictureFrame(cover)

    private fun header(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }
    private val I = 'I'.code
    private val D = 'D'.code
    private val three = '3'.code

    // ---- the length of a tag

    @Test
    fun theLengthOfATagComesFromItsHeader() {
        val tag = Id3Tag.build(fields, null)
        assertEquals(tag.size, Id3Scan.tagLength(tag.copyOf(10)))
        val big = Id3Tag.build(fields, cover)
        assertEquals(big.size, Id3Scan.tagLength(big.copyOf(10)))
    }

    @Test
    fun somethingThatIsNotAnId3HeaderIsLengthZero() {
        assertEquals(0, Id3Scan.tagLength(ByteArray(10)))
        assertEquals(0, Id3Scan.tagLength("ID3".toByteArray()))
        assertEquals(0, Id3Scan.tagLength(header(I, D, three, 3, 0, 0, 0x80, 0, 0, 5)))
        assertEquals(0, Id3Scan.tagLength(header(I, D, three, 9, 0, 0, 0, 0, 0, 5)))
    }

    @Test
    fun aVersion24FooterIsCounted() {
        assertEquals(10 + 5, Id3Scan.tagLength(header(I, D, three, 4, 0, 0x00, 0, 0, 0, 5)))
        assertEquals(10 + 5 + 10, Id3Scan.tagLength(header(I, D, three, 4, 0, 0x10, 0, 0, 0, 5)))
    }

    // ---- is there a picture?

    @Test
    fun aTagMadeWithoutACoverHasNoPicture() {
        assertEquals(false, Id3Scan.hasPicture(Id3Tag.build(fields, null)))
    }

    @Test
    fun aTagMadeWithACoverHasOne() {
        assertEquals(true, Id3Scan.hasPicture(Id3Tag.build(fields, cover)))
    }

    @Test
    fun anotherVersionIsNotJudged() {
        val v24 = Id3Tag.build(fields, null).copyOf().also { it[3] = 4 }
        assertNull(Id3Scan.hasPicture(v24))
        val v22 = Id3Tag.build(fields, null).copyOf().also { it[3] = 2 }
        assertNull(Id3Scan.hasPicture(v22))
    }

    @Test
    fun aTagWithFlagsIsNotJudged() {
        val flagged = Id3Tag.build(fields, null).copyOf().also { it[5] = 0x40 }
        assertNull(Id3Scan.hasPicture(flagged))
    }

    @Test
    fun paddingAfterTheFramesIsNotJudged() {
        val plain = Id3Tag.build(fields, null)
        val padded = plain + ByteArray(20)
        val size = Id3Tag.syncsafe(padded.size - 10)
        for (i in 0..3) padded[6 + i] = size[i]
        assertNull(Id3Scan.hasPicture(padded))
        assertNull(Id3Scan.withPicture(padded, picture))
    }

    @Test
    fun aCutOffTagIsNotJudged() {
        val tag = Id3Tag.build(fields, null)
        assertNull(Id3Scan.hasPicture(tag.copyOf(tag.size - 5)))
    }

    @Test
    fun aFrameThatClaimsToBeLongerThanTheTagIsNotJudged() {
        val tag = Id3Tag.build(fields, null).copyOf()
        // The first frame's size (bytes 14..17) made huge.
        tag[14] = 0x7F
        assertNull(Id3Scan.hasPicture(tag))
    }

    // ---- adding one

    @Test
    fun addingAPictureGivesExactlyWhatBuildingWithACoverWould() {
        val added = Id3Scan.withPicture(Id3Tag.build(fields, null), picture)
        assertNotNull(added)
        assertArrayEquals(Id3Tag.build(fields, cover), added)
    }

    @Test
    fun theTagWithThePictureHasTheRightLengthAndOnePicture() {
        val added = Id3Scan.withPicture(Id3Tag.build(fields, null), picture)!!
        assertEquals(added.size, Id3Scan.tagLength(added.copyOf(10)))
        assertEquals(true, Id3Scan.hasPicture(added))
    }

    @Test
    fun aTagThatAlreadyHasAPictureIsNeverChanged() {
        assertNull(Id3Scan.withPicture(Id3Tag.build(fields, cover), picture))
    }

    @Test
    fun theOriginalTagIsNotChangedInPlace() {
        val plain = Id3Tag.build(fields, null)
        val copy = plain.copyOf()
        Id3Scan.withPicture(plain, picture)
        assertArrayEquals(copy, plain)
    }

    @Test
    fun aTagWithOnlyAPictureFrameStillWorks() {
        val empty = Id3Tag.build(Id3Tag.Fields("", "", "", "", 0), null)
        // Nothing to write: an empty array, which is not a tag, so nothing is added to it.
        assertEquals(0, empty.size)
        assertNull(Id3Scan.withPicture(empty, picture))
    }

    // ---- what is said

    @Test
    fun nothingToLookAtIsSaidPlainly() {
        assertTrue(Id3Scan.message(Id3Scan.Tally(total = 0)).startsWith("No MP3 made by CamDeck"))
    }

    @Test
    fun theMessageCountsWhatHappened() {
        val t = Id3Scan.Tally(total = 10, added = 2, had = 3, noPicture = 4, unknown = 1)
        val text = Id3Scan.message(t)
        assertTrue(text, text.startsWith("Added a cover to 2 MP3s."))
        assertTrue(text, "3 already had one." in text)
        assertTrue(text, "4 songs have no picture" in text)
        assertTrue(text, "1 couldn't be read safely and was left alone." in text)
    }

    @Test
    fun oneIsSaidInTheSingular() {
        val text = Id3Scan.message(Id3Scan.Tally(total = 1, added = 1))
        assertTrue(text, text.startsWith("Added a cover to 1 MP3."))
        assertFalse(text, "MP3s" in text)
    }

    @Test
    fun nothingAddedIsNotSaidAsSuccess() {
        val text = Id3Scan.message(Id3Scan.Tally(total = 5, had = 5))
        assertTrue(text, text.startsWith("No MP3 needed a cover"))
    }

    @Test
    fun aStopAndAnErrorAreSaid() {
        val text = Id3Scan.message(Id3Scan.Tally(total = 5, stopped = true, error = "The server didn't answer."))
        assertTrue(text, "Stopped early" in text)
        assertTrue(text, "Stopped: The server didn't answer." in text)
    }
}
