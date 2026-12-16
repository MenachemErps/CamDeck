package app.camdeck.music

import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * The empty "Info" / "Xing" frame LAME puts at the start of an MP3 ([Mp3Convert]).
 *
 * LAME keeps the first frame free for a summary (how many frames, a seek table) and only fills it in when the program calls
 * `lame_mp3_tags_fid` at the end, which the TAndroidLame wrapper never does. The frame then stays with zeros in it, and some players
 * read "0 frames" from it and show a wrong length. For a constant bit rate file the frame isn't needed at all, so it is left out.
 * No Android in here (Mp3HeadTest).
 */
object Mp3Head {
    /** Enough bytes for the longest possible first frame (MPEG-1 Layer III, 320 kbps at 32 kHz is 1441 bytes). */
    const val NEED = 2048

    private val KBPS_V1 = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
    private val KBPS_V2 = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0)
    private val RATE_V1 = intArrayOf(44100, 48000, 32000, 0)
    private val RATE_V2 = intArrayOf(22050, 24000, 16000, 0)
    private val RATE_V25 = intArrayOf(11025, 12000, 8000, 0)

    /**
     * When [b] starts with an MPEG Layer III frame that is an "Info" or "Xing" frame, how long that frame is; else 0 (keep everything).
     * Also 0 when [b] doesn't hold the whole frame.
     */
    fun infoFrameLength(b: ByteArray, size: Int = b.size): Int {
        if (size < 4) return 0
        val h0 = b[0].toInt() and 0xFF
        val h1 = b[1].toInt() and 0xFF
        val h2 = b[2].toInt() and 0xFF
        val h3 = b[3].toInt() and 0xFF
        if (h0 != 0xFF || (h1 and 0xE0) != 0xE0) return 0
        val version = (h1 shr 3) and 3 // 3 = MPEG-1, 2 = MPEG-2, 0 = MPEG-2.5, 1 = reserved
        val layer = (h1 shr 1) and 3 // 1 = Layer III
        if (version == 1 || layer != 1) return 0
        val crc = (h1 and 1) == 0
        val kbps = (if (version == 3) KBPS_V1 else KBPS_V2)[(h2 shr 4) and 15]
        val rate = when (version) {
            3 -> RATE_V1
            2 -> RATE_V2
            else -> RATE_V25
        }[(h2 shr 2) and 3]
        if (kbps == 0 || rate == 0) return 0
        val padding = (h2 shr 1) and 1
        val mono = ((h3 shr 6) and 3) == 3
        val frameLen = (if (version == 3) 144_000 else 72_000) * kbps / rate + padding
        val side = if (version == 3) (if (mono) 17 else 32) else (if (mono) 9 else 17)
        val at = 4 + (if (crc) 2 else 0) + side
        if (frameLen <= at + 4 || frameLen > size) return 0
        val tag = String(b, at, 4, Charsets.ISO_8859_1)
        return if (tag == "Info" || tag == "Xing") frameLen else 0
    }

    /**
     * Passes MP3 bytes on to [out], leaving out the first frame when it is an Info / Xing frame. Holds the first [NEED] bytes back
     * until it can tell; [finish] writes whatever is still held (a very short song).
     */
    class Filter(private val out: OutputStream) {
        private var head: ByteArrayOutputStream? = ByteArrayOutputStream(NEED)

        /** True once the Info frame was found and left out. */
        var dropped = false
            private set

        fun write(b: ByteArray, off: Int, len: Int) {
            if (len <= 0) return
            val h = head
            if (h == null) {
                out.write(b, off, len)
                return
            }
            h.write(b, off, len)
            if (h.size() >= NEED) decide(h)
        }

        fun finish() {
            head?.let { decide(it) }
        }

        private fun decide(h: ByteArrayOutputStream) {
            head = null
            val bytes = h.toByteArray()
            val skip = infoFrameLength(bytes)
            dropped = skip > 0
            out.write(bytes, skip, bytes.size - skip)
        }
    }
}
