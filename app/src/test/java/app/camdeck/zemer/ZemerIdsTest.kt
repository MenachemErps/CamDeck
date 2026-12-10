package app.camdeck.zemer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ZemerIdsTest {
    @Test fun the_same_text_gives_the_same_id() {
        assertEquals(ZemerIds.hash("artist/UC1/song9"), ZemerIds.hash("artist/UC1/song9"))
    }

    @Test fun different_text_gives_different_ids() {
        assertNotEquals(ZemerIds.hash("artist/UC1/song9"), ZemerIds.hash("artist/UC1/song8"))
        assertNotEquals(ZemerIds.hash("a"), ZemerIds.hash("b"))
        assertNotEquals(ZemerIds.hash(""), ZemerIds.hash(" "))
    }

    @Test fun ids_are_negative_so_they_never_meet_android_media_ids() {
        listOf("", "a", "artist/UC1/song9", "\u05E9\u05D9\u05E8", "x".repeat(500)).forEach { assertTrue(ZemerIds.hash(it) < 0) }
    }
}
