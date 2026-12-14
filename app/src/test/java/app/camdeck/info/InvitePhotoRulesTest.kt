package app.camdeck.info

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class InvitePhotoRulesTest {
    private val h = 3_600_000L

    @Test fun sizeCheck() {
        assertFalse(InvitePhotoRules.tooBig(null))
        assertFalse(InvitePhotoRules.tooBig(InvitePhotoRules.MAX_BYTES))
        assertTrue(InvitePhotoRules.tooBig(InvitePhotoRules.MAX_BYTES + 1))
    }

    @Test fun readAtMostStopsPastTheLimit() {
        val small = ByteArray(1000) { it.toByte() }
        assertArrayEquals(small, InvitePhotoRules.readAtMost(ByteArrayInputStream(small), 1000))
        assertNull(InvitePhotoRules.readAtMost(ByteArrayInputStream(ByteArray(200_000)), 100_000))
    }

    /** IS-3: an open draft's photo survives the hourly clean-up; a real orphan doesn't. */
    @Test fun openDraftIsKept() {
        val now = 100 * h
        val drafts = InvitePhotoRules.liveDrafts(mapOf("/d1.jpg" to now - 2 * h), now)
        assertFalse(InvitePhotoRules.shouldDelete("/d1.jpg", now - 2 * h, now, emptySet(), drafts))
        assertTrue(InvitePhotoRules.shouldDelete("/old.jpg", now - 2 * h, now, emptySet(), drafts))
    }

    @Test fun savedAndFreshPhotosAreKept() {
        val now = 100 * h
        assertFalse(InvitePhotoRules.shouldDelete("/saved.jpg", 0, now, setOf("/saved.jpg"), emptySet()))
        assertFalse(InvitePhotoRules.shouldDelete("/new.jpg", now - 10 * 60_000L, now, emptySet(), emptySet()))
    }

    @Test fun draftsExpireAfterADayAndAreCapped() {
        val now = 100 * h
        assertTrue(InvitePhotoRules.liveDrafts(mapOf("/x.jpg" to now - 25 * h), now).isEmpty())
        val many = (1..8).associate { "/d$it.jpg" to now - it * 60_000L }
        val live = InvitePhotoRules.liveDrafts(many, now)
        assertEquals(InvitePhotoRules.MAX_DRAFTS, live.size)
        assertTrue("/d1.jpg" in live)
        assertFalse("/d8.jpg" in live)
    }
}
