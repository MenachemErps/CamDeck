package app.camdeck.data

/**
 * Decides which backup files to delete.
 *
 * Before: files were sorted by name and the 7 "highest" names were kept. Names end in a random
 * suffix, so within one day the order was random and the file just written could be the one
 * deleted. A busy day (many settings changes) could also push out every earlier day.
 *
 * Now: keep the newest file of each of the most recent [keepDays] days (by the time the file was
 * written, not by its name), and never delete the file that was just written.
 */
object BackupPrune {
    data class Entry<T>(val name: String, val writtenAt: Long, val handle: T)

    /** The day part of "CamDeck-backup-2026-12-10-…json", or null for an unexpected name. */
    fun dayOf(prefix: String, name: String): String? {
        if (!name.startsWith(prefix)) return null
        val rest = name.removePrefix(prefix)
        if (rest.length < 10) return null
        val day = rest.substring(0, 10)
        return if (Regex("""\d{4}-\d{2}-\d{2}""").matches(day)) day else null
    }

    fun <T> toDelete(prefix: String, files: List<Entry<T>>, keepDays: Int, justWritten: T?): List<Entry<T>> {
        val dated = files.mapNotNull { f -> dayOf(prefix, f.name)?.let { it to f } }
        val newestPerDay = dated.groupBy({ it.first }, { it.second })
            .mapValues { (_, list) -> list.maxByOrNull { it.writtenAt }!! }
        val keepDaysSet = newestPerDay.keys.sortedDescending().take(keepDays).toSet()
        val keep = newestPerDay.filterKeys { it in keepDaysSet }.values.map { it.handle }.toMutableSet()
        if (justWritten != null) keep += justWritten
        return dated.map { it.second }.filter { it.handle !in keep }
    }
}
