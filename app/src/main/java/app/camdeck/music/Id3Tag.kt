package app.camdeck.music

import java.io.ByteArrayOutputStream

/**
 * The ID3v2.3 tag that goes at the very start of an MP3 file: title, artist, album artist, album, track number and the cover
 * picture ([Mp3Convert] writes it, then the audio). No Android in here, so every byte can be tested (Id3TagTest).
 *
 * Text is saved as UTF-16 with a byte-order mark (the form every player reads for version 2.3), so Hebrew stays Hebrew. Empty values
 * are left out. A frame size in version 2.3 is a plain 32-bit number; only the size of the whole tag is "sync-safe" (7 bits a byte).
 */
object Id3Tag {
    data class Fields(
        val title: String,
        val artist: String,
        val albumArtist: String,
        val album: String,
        /** Its number on the album, 0 when unknown. */
        val track: Int,
    )

    /** The finished tag, or an empty array when there is nothing to write. */
    fun build(f: Fields, cover: ByteArray?): ByteArray {
        val frames = ByteArrayOutputStream()
        text(frames, "TIT2", f.title)
        text(frames, "TPE1", f.artist)
        text(frames, "TPE2", f.albumArtist)
        text(frames, "TALB", f.album)
        if (f.track in 1..999) text(frames, "TRCK", f.track.toString())
        if (cover != null && cover.isNotEmpty()) picture(frames, cover)
        val body = frames.toByteArray()
        if (body.isEmpty()) return ByteArray(0)
        val out = ByteArrayOutputStream(body.size + 10)
        out.write("ID3".toByteArray(Charsets.ISO_8859_1))
        out.write(3) // version 2.3 ...
        out.write(0) // ... revision 0
        out.write(0) // no flags
        out.write(syncsafe(body.size))
        out.write(body)
        return out.toByteArray()
    }

    /**
     * The cover as one finished picture frame (its 10-byte header and its data), the same bytes [build] puts after the text frames.
     * [Id3Scan.withPicture] adds it to a tag that was made without a cover.
     */
    fun pictureFrame(cover: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(cover.size + 64)
        picture(out, cover)
        return out.toByteArray()
    }

    /** [n] as four bytes of 7 bits each, most significant first. */
    fun syncsafe(n: Int): ByteArray = byteArrayOf(
        ((n ushr 21) and 0x7F).toByte(),
        ((n ushr 14) and 0x7F).toByte(),
        ((n ushr 7) and 0x7F).toByte(),
        (n and 0x7F).toByte(),
    )

    private fun bigEndian(n: Int): ByteArray = byteArrayOf(
        (n ushr 24).toByte(),
        (n ushr 16).toByte(),
        (n ushr 8).toByte(),
        n.toByte(),
    )

    private fun frame(out: ByteArrayOutputStream, id: String, data: ByteArray) {
        out.write(id.toByteArray(Charsets.ISO_8859_1))
        out.write(bigEndian(data.size))
        out.write(0) // flags
        out.write(0)
        out.write(data)
    }

    private fun text(out: ByteArrayOutputStream, id: String, value: String) {
        val v = value.trim()
        if (v.isEmpty()) return
        val data = ByteArrayOutputStream()
        data.write(1) // text encoding: UTF-16 with a byte-order mark
        data.write(0xFF) // the mark, little-endian
        data.write(0xFE)
        data.write(v.toByteArray(Charsets.UTF_16LE))
        frame(out, id, data.toByteArray())
    }

    private fun picture(out: ByteArrayOutputStream, cover: ByteArray) {
        val png = cover.size > 4 && cover[0] == 0x89.toByte() && cover[1] == 0x50.toByte() // 0x50 is "P"
        val data = ByteArrayOutputStream()
        data.write(0) // text encoding of the description: ISO-8859-1
        data.write((if (png) "image/png" else "image/jpeg").toByteArray(Charsets.ISO_8859_1))
        data.write(0)
        data.write(3) // picture type: front cover
        data.write(0) // empty description
        data.write(cover)
        frame(out, "APIC", data.toByteArray())
    }
}
