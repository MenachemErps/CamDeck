package app.camdeck.rip

import java.security.MessageDigest
import java.util.Base64
import java.util.Locale

/**
 * The MusicBrainz disc ID: a SHA-1 of the table of contents (first and last track, then the lead-out and 99 track
 * offsets, each +150 sectors for the lead-in), written in a Base64 whose + / = are replaced by . _ -
 * Data tracks are left out; an audio track that is followed by a data track ends 11400 sectors before it.
 */
object DiscId {
    fun compute(tracks: List<TocTrack>): String? {
        val audio = tracks.filter { it.isAudio && it.number in 1..99 }
        if (audio.isEmpty()) return null
        val offsets = IntArray(100)
        offsets[0] = audio.last().endLba + 150
        for (t in audio) offsets[t.number] = t.startLba + 150
        return compute(audio.first().number, audio.last().number, offsets)
    }

    /** [offsets] has 100 entries: [0] is the lead-out, [1..99] the start of each track; all include the 150-sector lead-in. */
    fun compute(first: Int, last: Int, offsets: IntArray): String {
        val md = MessageDigest.getInstance("SHA-1")
        md.update(String.format(Locale.US, "%02X", first).toByteArray(Charsets.US_ASCII))
        md.update(String.format(Locale.US, "%02X", last).toByteArray(Charsets.US_ASCII))
        for (i in 0 until 100) md.update(String.format(Locale.US, "%08X", offsets.getOrElse(i) { 0 }).toByteArray(Charsets.US_ASCII))
        return Base64.getEncoder().encodeToString(md.digest()).replace('+', '.').replace('/', '_').replace('=', '-')
    }
}
