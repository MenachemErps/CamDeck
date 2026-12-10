package app.camdeck.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupPruneTest {
    private val p = "CamDeck-backup-"
    private fun e(day: String, suffix: String, at: Long) =
        BackupPrune.Entry("$p$day-$suffix.json", at, "$day-$suffix")

    @Test fun newestFileOfTheDayIsKeptEvenWithARandomSuffix() {
        // "ffff" sorts after "0000" by name, but "0000" was written later.
        val files = listOf(e("2026-12-10", "ffffffff", 1), e("2026-12-10", "00000000", 2))
        val del = BackupPrune.toDelete(p, files, 7, null).map { it.handle }
        assertEquals(listOf("2026-12-10-ffffffff"), del)
    }

    @Test fun justWrittenFileIsNeverDeleted() {
        val files = listOf(e("2026-12-10", "aaaa", 5), e("2026-12-10", "bbbb", 1))
        val del = BackupPrune.toDelete(p, files, 7, "2026-12-10-bbbb").map { it.handle }
        assertTrue("2026-12-10-bbbb" !in del)
    }

    @Test fun aBusyDayDoesNotPushOutEarlierDays() {
        val files = (1..20).map { e("2026-12-10", "x$it", it.toLong()) } +
            (1..9).map { e("2026-12-0$it", "y", 0) }
        val del = BackupPrune.toDelete(p, files, 7, null).map { it.handle }.toSet()
        val kept = files.map { it.handle }.filter { it !in del }
        assertEquals(7, kept.size)
        assertTrue("2026-12-10-x20" in kept)
        assertTrue("2026-12-09-y" in kept)
        assertTrue("2026-12-04-y" in kept)
        assertTrue("2026-12-03-y" !in kept)
    }

    @Test fun unexpectedNamesAreLeftAlone() {
        val files = listOf(BackupPrune.Entry("notes.json", 0, "n"), e("2026-12-10", "a", 1))
        assertTrue(BackupPrune.toDelete(p, files, 0, null).none { it.handle == "n" })
    }
}
