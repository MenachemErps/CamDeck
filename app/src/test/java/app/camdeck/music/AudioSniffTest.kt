package app.camdeck.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioSniffTest {
    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }
    private fun text(s: String) = s.toByteArray(Charsets.ISO_8859_1)

    @Test
    fun anOggFileIsRecognised() = assertEquals("an Ogg file", AudioSniff.kind(text("OggS\u0000\u0002abcdefgh")))

    @Test
    fun aWebmFileIsRecognised() = assertEquals("a WebM / Matroska file", AudioSniff.kind(bytes(0x1A, 0x45, 0xDF, 0xA3, 0x9F, 0x42, 0x86, 0x81)))

    @Test
    fun anMp3WithATagIsRecognised() = assertEquals("an MP3 with a tag", AudioSniff.kind(text("ID3\u0003\u0000\u0000\u0000\u0000\u0000\u0005")))

    @Test
    fun anMp4IsRecognisedByItsSecondWord() = assertEquals("an MP4 / M4A file", AudioSniff.kind(bytes(0, 0, 0, 0x20) + text("ftypM4A ")))

    @Test
    fun aSavedWebPageIsRecognised() = assertEquals("text or a web page", AudioSniff.kind(text("<!DOCTYPE html>")))

    @Test
    fun nothingIsEmpty() {
        assertEquals("empty", AudioSniff.kind(ByteArray(0)))
        assertEquals("empty", AudioSniff.kind(ByteArray(16), 0))
    }

    @Test
    fun aFewBytesAreSaidToBeAFewBytes() = assertEquals("only 3 byte(s)", AudioSniff.kind(bytes(1, 2, 3), 3))

    @Test
    fun zerosAreSaidToBeZeros() = assertEquals("all zero bytes", AudioSniff.kind(ByteArray(16)))

    @Test
    fun rawMpegAudioIsRecognised() = assertEquals("raw MPEG audio", AudioSniff.kind(bytes(0xFF, 0xFB, 0x90, 0x44, 0, 0, 0, 0)))

    @Test
    fun onlyTheBytesReadAreLookedAt() {
        // 16 bytes of buffer, but only 3 of them were read: the rest is old data and must not count.
        val buf = text("OggS") + ByteArray(12)
        assertEquals("only 3 byte(s)", AudioSniff.kind(buf, 3))
    }

    @Test
    fun anythingElseShowsItsFirstBytes() {
        val s = AudioSniff.kind(bytes(0x12, 0x34, 0x56, 0x78, 0x9A, 0xBC, 0xDE, 0xF0, 1, 2))
        assertTrue(s, s.startsWith("unrecognised (first bytes 12 34 56 78 9A BC DE F0)"))
    }
}
