package app.camdeck.rip

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class FlacTest {
    private fun pcm(samples: Int): ByteArray {
        val b = ByteArray(samples * 4)
        for (i in 0 until samples) {
            val l = (Math.sin(i * 0.05) * 12000).toInt()
            val r = (Math.sin(i * 0.031) * 9000).toInt()
            b[i * 4] = l.toByte(); b[i * 4 + 1] = (l shr 8).toByte()
            b[i * 4 + 2] = r.toByte(); b[i * 4 + 3] = (r shr 8).toByte()
        }
        return b
    }

    private fun encode(samples: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val sink = FlacSink(out, samples.toLong(), 3)
        val data = pcm(samples)
        sink.write(data, 0, data.size)
        sink.finish()
        return out.toByteArray()
    }

    /** Splits a FLAC file into its metadata blocks (type, body) and the audio frames after them. */
    private fun split(f: ByteArray): Pair<List<Pair<Int, ByteArray>>, ByteArray> {
        assertEquals("fLaC", String(f, 0, 4, Charsets.US_ASCII))
        var p = 4
        val blocks = ArrayList<Pair<Int, ByteArray>>()
        while (true) {
            val h = f[p].toInt() and 0xFF
            val len = ((f[p + 1].toInt() and 0xFF) shl 16) or ((f[p + 2].toInt() and 0xFF) shl 8) or (f[p + 3].toInt() and 0xFF)
            blocks += (h and 0x7F) to f.copyOfRange(p + 4, p + 4 + len)
            p += 4 + len
            if (h and 0x80 != 0) break
        }
        return blocks to f.copyOfRange(p, f.size)
    }

    @Test fun stream_info_says_how_long_the_track_is() {
        val (blocks, frames) = split(encode(10000))
        assertEquals(0, blocks[0].first)
        val si = blocks[0].second
        assertEquals(34, si.size)
        // Total samples: the low 4 bits of byte 13, then bytes 14..17.
        val total = ((si[13].toLong() and 0x0F) shl 32) or
            ((si[14].toLong() and 0xFF) shl 24) or ((si[15].toLong() and 0xFF) shl 16) or ((si[16].toLong() and 0xFF) shl 8) or (si[17].toLong() and 0xFF)
        assertEquals(10000L, total)
        assertTrue(frames.size > 100)
        // A frame starts with the sync code 0xFF 0xF8 (fixed block size).
        assertEquals(0xFF, frames[0].toInt() and 0xFF)
        assertEquals(0xF8, frames[1].toInt() and 0xFF)
    }

    @Test fun retag_keeps_the_audio_and_adds_the_tags_and_cover() {
        val plain = encode(10000)
        val (b0, frames0) = split(plain)
        val cover = RipCover("image/jpeg", ByteArray(100) { it.toByte() }, 10, 10)
        val out = ByteArrayOutputStream()
        FlacHeader.retag(ByteArrayInputStream(plain), out, listOf("TITLE" to "\u05E9\u05D9\u05E8", "ARTIST" to "A"), cover)
        val (b1, frames1) = split(out.toByteArray())
        assertArrayEquals(frames0, frames1)
        assertArrayEquals(b0[0].second, b1[0].second)
        val comments = String(b1.first { it.first == 4 }.second, Charsets.UTF_8)
        assertTrue(comments.contains("TITLE=\u05E9\u05D9\u05E8"))
        assertTrue(comments.contains("ARTIST=A"))
        assertTrue(b1.any { it.first == 6 })
    }
}
