package app.camdeck.music

/**
 * Reads the ID3v2 tag at the start of an MP3 and, when it is safe, adds a cover picture to it ([ZemerNasCopy.addMissingCovers]).
 * No Android and no network in here, so every rule is unit tested (Id3ScanTest).
 *
 * "Safe" is deliberately narrow. Only the tag [Id3Tag] writes is touched: version 2.3, no flags, frames that run exactly to the end
 * of the tag (no padding, no footer, no extended header). Anything else (another program's tag, a version 2.4 tag, a damaged one) gives
 * `null`, which the caller takes as "leave this file alone". A tag that already has a picture (an APIC frame) is never changed.
 *
 * The picture goes after the last frame, which is also where [Id3Tag.build] puts it, so adding one to a tag made without a cover gives
 * exactly the bytes building it with a cover would have given.
 */
object Id3Scan {
    /** A tag this big is taken to hold a picture already (the tags CamDeck writes without a cover are a few hundred bytes). */
    const val MAX_TAG = 64 * 1024

    private fun u(b: ByteArray, i: Int): Int = b[i].toInt() and 0xFF

    /**
     * The length of the whole tag (header, body and a version 2.4 footer when the header says there is one) read from the first ten bytes
     * of a file, or 0 when [head] is not an ID3v2 header.
     */
    fun tagLength(head: ByteArray, size: Int = head.size): Int {
        if (size < 10) return 0
        if (u(head, 0) != 'I'.code || u(head, 1) != 'D'.code || u(head, 2) != '3'.code) return 0
        val major = u(head, 3)
        if (major !in 2..4) return 0
        // The size is four bytes of 7 bits: a byte with the top bit set means this isn't a real tag.
        for (i in 6..9) if (u(head, i) and 0x80 != 0) return 0
        val body = (u(head, 6) shl 21) or (u(head, 7) shl 14) or (u(head, 8) shl 7) or u(head, 9)
        val footer = if (major == 4 && (u(head, 5) and 0x10) != 0) 10 else 0
        return 10 + body + footer
    }

    /** The ids of the frames of a plain version 2.3 [tag], or null when it isn't one or its frames don't run exactly to the end. */
    private fun frameIds(tag: ByteArray): List<String>? {
        if (tag.size < 10 || tagLength(tag) != tag.size) return null
        // Version 2.3 and no flags only (no unsynchronisation, no extended header, nothing experimental).
        if (u(tag, 3) != 3 || u(tag, 5) != 0) return null
        val ids = ArrayList<String>()
        var at = 10
        while (at < tag.size) {
            if (tag.size - at < 10) return null
            val id = String(tag, at, 4, Charsets.ISO_8859_1)
            // A zero byte here is padding; a frame id is capital letters and digits.
            if (!id.all { it in 'A'..'Z' || it in '0'..'9' }) return null
            val len = (u(tag, at + 4) shl 24) or (u(tag, at + 5) shl 16) or (u(tag, at + 6) shl 8) or u(tag, at + 7)
            if (len < 0 || len > tag.size - at - 10) return null
            ids += id
            at += 10 + len
        }
        return if (at == tag.size) ids else null
    }

    /** True or false when [tag] is a plain version 2.3 tag; null when this can't be said for sure (leave the file alone). */
    fun hasPicture(tag: ByteArray): Boolean? = frameIds(tag)?.let { "APIC" in it }

    /**
     * [tag] with [picture] (one finished APIC frame, [Id3Tag.pictureFrame]) added after its last frame and the tag's size changed to
     * match; null when the tag isn't a plain version 2.3 one or already has a picture.
     */
    fun withPicture(tag: ByteArray, picture: ByteArray): ByteArray? {
        val ids = frameIds(tag) ?: return null
        if ("APIC" in ids) return null
        val body = tag.size - 10 + picture.size
        if (body <= 0 || body > 0x0FFFFFFF) return null
        val out = ByteArray(10 + body)
        System.arraycopy(tag, 0, out, 0, tag.size)
        System.arraycopy(Id3Tag.syncsafe(body), 0, out, 6, 4)
        System.arraycopy(picture, 0, out, tag.size, picture.size)
        return out
    }

    /** What an "Add covers to MP3s that have none" pass found, for [message]. */
    class Tally(
        var total: Int = 0,
        var added: Int = 0,
        var had: Int = 0,
        var noPicture: Int = 0,
        var unknown: Int = 0,
        var gone: Int = 0,
        var failed: Int = 0,
        var stopped: Boolean = false,
        var error: String = "",
    )

    private fun count(n: Int, one: String, many: String): String = "$n " + if (n == 1) one else many

    /** What to tell the person. */
    fun message(t: Tally): String {
        if (t.total == 0) return "No MP3 made by CamDeck is on the NAS yet."
        val parts = ArrayList<String>()
        parts += if (t.added > 0) "Added a cover to ${count(t.added, "MP3", "MP3s")}." else "No MP3 needed a cover that could be added."
        if (t.had > 0) parts += "${t.had} already had one."
        if (t.noPicture > 0) {
            parts += "${count(t.noPicture, "song has", "songs have")} no picture to add yet (the cover check keeps looking; tap again later)."
        }
        if (t.unknown > 0) parts += "${t.unknown} couldn't be read safely and ${if (t.unknown == 1) "was" else "were"} left alone."
        if (t.gone > 0) parts += "${t.gone} ${if (t.gone == 1) "isn't" else "aren't"} on the NAS (tap Check the NAS for missing songs)."
        if (t.failed > 0) parts += "${t.failed} couldn't be changed; ${if (t.failed == 1) "its original stays" else "their originals stay"} as ${if (t.failed == 1) "it" else "they"} ${if (t.failed == 1) "was" else "were"}."
        if (t.stopped) parts += "Stopped early (Shabbos / Yom Tov)."
        if (t.error.isNotBlank()) parts += "Stopped: ${t.error}"
        return parts.joinToString(" ")
    }
}
