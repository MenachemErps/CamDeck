package app.camdeck.music

import org.junit.Assert.assertEquals
import org.junit.Test

class ZemerNasNameClashTest {
    private fun song(id: Long, title: String) =
        ZemerNasPlan.LocalSong(id, title, "Artist", "Artist", "Album", 0, "$title.ogg", 100, 1)

    @Test fun aSongTitledLikeANumberedCopyGetsItsOwnName() {
        val plan = ZemerNasPlan.plan(listOf(song(1, "X"), song(2, "X"), song(3, "X (2)")), "Music")
        val names = plan.map { it.path.substringAfterLast('\\') }
        assertEquals(3, plan.map { it.path.lowercase() }.toSet().size)
        assertEquals(listOf("X.ogg", "X (2).ogg", "X (2) (2).ogg"), names)
    }

    @Test fun threeOfTheSameNameAreNumberedInOrder() {
        val plan = ZemerNasPlan.plan(listOf(song(1, "Y"), song(2, "Y"), song(3, "Y")), "Music")
        assertEquals(listOf("Y.ogg", "Y (2).ogg", "Y (3).ogg"), plan.map { it.path.substringAfterLast('\\') })
    }
}
