package app.camdeck.music

/**
 * What the first bytes of a file say it is, in words. Used by [Mp3Convert] when Android finds no audio in a song's file, so the log
 * says whether the file is an Ogg file that Android can't read, something else (a web page saved under the song's name, a video), or empty.
 * No Android in here (AudioSniffTest).
 */
object AudioSniff {
    private fun at(b: ByteArray, n: Int, s: String, off: Int = 0): Boolean =
        n >= off + s.length && s.indices.all { b[off + it] == s[it].code.toByte() }

    /** [n] bytes of [b] (at most the first sixteen are looked at). */
    fun kind(b: ByteArray, n: Int = b.size): String {
        val len = minOf(n, b.size, 16)
        if (len <= 0) return "empty"
        if (len < 4) return "only $len byte(s)"
        return when {
            at(b, len, "OggS") -> "an Ogg file"
            at(b, len, "ID3") -> "an MP3 with a tag"
            at(b, len, "fLaC") -> "a FLAC file"
            at(b, len, "RIFF") -> "a RIFF / WAV file"
            at(b, len, "ftyp", 4) -> "an MP4 / M4A file"
            at(b, len, "<") -> "text or a web page"
            b[0] == 0x1A.toByte() && b[1] == 0x45.toByte() && b[2] == 0xDF.toByte() && b[3] == 0xA3.toByte() -> "a WebM / Matroska file"
            (0 until len).all { b[it] == 0.toByte() } -> "all zero bytes"
            (b[0].toInt() and 0xFF) == 0xFF && (b[1].toInt() and 0xE0) == 0xE0 -> "raw MPEG audio"
            else -> "unrecognised (first bytes " + (0 until minOf(len, 8)).joinToString(" ") { String.format("%02X", b[it].toInt() and 0xFF) } + ")"
        }
    }
}
