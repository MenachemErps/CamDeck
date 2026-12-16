package app.camdeck.music

import app.camdeck.music.ZemerNasPlan.LocalSong

/**
 * "Check the NAS for missing songs" ([ZemerNasCopy.recheckNas]): CamDeck remembers every song it copied ([ZemerNasPlan.Ledger]) and
 * never asks the NAS again, so files removed from the NAS by hand (the Ogg files, an album folder) still counted as copied and were never
 * copied again. The recheck asks the NAS about each one; a song whose file is gone is forgotten, so the next copy sends it again.
 *
 * No Android and no network here (the question to the NAS is a function that is handed in), so it is unit tested (ZemerNasRecheckTest).
 *
 * What counts:
 *  - Only songs still on the tablet whose copy is recorded as checked and unchanged ([ZemerNasPlan.Ledger.isCopied]): any other song is
 *    copied again anyway.
 *  - File gone from the NAS: forgotten.
 *  - File there, same size as when it was copied: left alone.
 *  - File there with another size: left alone and only counted. Something else is at that name (a file put there by hand, or an edited
 *    copy); sending the song again would put a second copy next to it.
 *  - The NAS stops answering partway: what was found missing until then is kept, nothing after it is guessed.
 */
object ZemerNasRecheck {
    class Result(
        /** How many copied songs there were to look at. */
        val total: Int,
        /** How many of them the NAS answered for. */
        val checked: Int,
        /** Songs (tablet ids) whose file is no longer on the NAS. */
        val missing: List<Long>,
        /** Songs whose file is there but at another size than when it was copied. */
        val differentSize: Int,
        /** Why the check stopped before the end, or null when it went through them all. */
        val stoppedBy: Throwable?,
    )

    /** Asks [size] (the file's size on the NAS, or null when there is no such file) about each copied song of [songs]. */
    fun check(ledger: ZemerNasPlan.Ledger, songs: List<LocalSong>, size: (String) -> Long?): Result {
        val todo = songs.filter { s -> ledger.isCopied(s) && ledger.entries[s.id]?.verified == true }
        val missing = ArrayList<Long>()
        var checked = 0
        var different = 0
        var stopped: Throwable? = null
        for (s in todo) {
            val e = ledger.entries[s.id] ?: continue
            val got = try {
                size(e.path)
            } catch (x: Exception) {
                stopped = x
                break
            }
            checked++
            if (got == null) missing += s.id else if (got != e.nasSize) different++
        }
        return Result(todo.size, checked, missing, different, stopped)
    }

    private fun songs(n: Int): String = "$n " + if (n == 1) "song" else "songs"

    /** What to tell the person. [reason] is the stop reason in words (from [Result.stoppedBy]). */
    fun message(r: Result, reason: String?): String {
        if (r.total == 0) return "Nothing to check: no song on the tablet is recorded as copied."
        val parts = ArrayList<String>()
        if (r.stoppedBy != null) {
            parts += "Stopped after ${r.checked} of ${r.total}" + (if (reason.isNullOrBlank()) "." else " ($reason).")
        } else {
            parts += "Checked all ${songs(r.total)}."
        }
        parts += when {
            r.missing.isEmpty() -> if (r.stoppedBy == null) "Every one is on the NAS." else "None of those was missing."
            else -> "${songs(r.missing.size)} ${if (r.missing.size == 1) "was" else "were"} gone from the NAS: " +
                (if (r.missing.size == 1) "it is" else "they are") + " forgotten and will be copied again at the next copy (tap Copy now)."
        }
        if (r.differentSize > 0) {
            parts += "${r.differentSize} file(s) on the NAS have a different size than when they were copied; they were left alone."
        }
        return parts.joinToString(" ")
    }
}
