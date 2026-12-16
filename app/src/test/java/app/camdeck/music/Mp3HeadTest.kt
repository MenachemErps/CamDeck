package app.camdeck.music

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class Mp3HeadTest {
    /** An MPEG-1 Layer III frame header: 256 kbps, 44.1 kHz, no CRC, joint stereo (or mono). */
    private fun frame(len: Int, marker: String?, mono: Boolean = false, fill: Int = 0x55): ByteArray {
        val b = ByteArray(len) { fill.toByte() }
        b[0] = 0xFF.toByte()
        b[1] = 0xFB.toByte()
        b[2] = 0xD0.toByte() // bitrate index 13 (256 kbps), 44.1 kHz, no padding
        b[3] = (if (mono) 0xC4 else 0x44).toByte()
        if (marker != null) {
            val at = 4 + if (mono) 17 else 32
            marker.toByteArray(Charsets.ISO_8859_1).copyInto(b, at)
        }
        return b
    }

    // 144000 * 256 / 44100 = 835 bytes for one frame at 256 kbps, 44.1 kHz.
    private val len = 835

    @Test
    fun anInfoFrameIsFound() {
        assertEquals(len, Mp3Head.infoFrameLength(frame(len, "Info") + frame(len, null)))
        assertEquals(len, Mp3Head.infoFrameLength(frame(len, "Xing") + frame(len, null)))
        assertEquals(len, Mp3Head.infoFrameLength(frame(len, "Info", mono = true) + frame(len, null)))
    }

    @Test
    fun anAudioFrameIsKept() {
        assertEquals(0, Mp3Head.infoFrameLength(frame(len, null) + frame(len, null)))
    }

    @Test
    fun notAnMp3FrameOrTooShortIsKept() {
        assertEquals(0, Mp3Head.infoFrameLength(ByteArray(3000)))
        assertEquals(0, Mp3Head.infoFrameLength(frame(len, "Info").copyOf(400)))
        assertEquals(0, Mp3Head.infoFrameLength(ByteArray(2)))
    }

    @Test
    fun theFilterLeavesOutOnlyTheInfoFrame() {
        val audio = frame(len, null, fill = 0x11) + frame(len, null, fill = 0x22) + frame(len, null, fill = 0x33)
        val out = ByteArrayOutputStream()
        val f = Mp3Head.Filter(out)
        val all = frame(len, "Info") + audio
        // In small pieces, as the encoder hands them out.
        var i = 0
        while (i < all.size) {
            val n = minOf(300, all.size - i)
            f.write(all, i, n)
            i += n
        }
        f.finish()
        assertTrue(f.dropped)
        assertArrayEquals(audio, out.toByteArray())
    }

    @Test
    fun theFilterKeepsEverythingWithoutAnInfoFrame() {
        val audio = frame(len, null, fill = 0x11) + frame(len, null, fill = 0x22) + frame(len, null, fill = 0x33)
        val out = ByteArrayOutputStream()
        val f = Mp3Head.Filter(out)
        f.write(audio, 0, audio.size)
        f.finish()
        assertFalse(f.dropped)
        assertArrayEquals(audio, out.toByteArray())
    }

    @Test
    fun aVeryShortSongIsStillWritten() {
        val tiny = frame(len, null)
        val out = ByteArrayOutputStream()
        val f = Mp3Head.Filter(out)
        f.write(tiny, 0, tiny.size)
        f.finish()
        assertArrayEquals(tiny, out.toByteArray())
    }
}
