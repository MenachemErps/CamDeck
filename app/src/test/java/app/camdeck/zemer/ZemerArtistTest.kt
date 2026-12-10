package app.camdeck.zemer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZemerArtistTest {
    @Test fun an_artist_approved_by_name_has_a_stable_flagged_id() {
        val a = ZemerArtist.byName("  Avraham  Fried ")
        assertTrue(a.byName)
        assertEquals("name:avraham fried", a.id)
        assertEquals("Avraham  Fried", a.name)
        assertFalse(ZemerArtist("UC1", "Avraham Fried").byName)
    }

    @Test fun approving_the_same_name_twice_keeps_one_entry() {
        val c = ZemerConfig().withApproved(ZemerArtist.byName("Avraham Fried")).withApproved(ZemerArtist.byName(" avraham   FRIED "))
        assertEquals(1, c.approved.size)
    }

    @Test fun a_real_zemer_id_replaces_a_name_only_entry_and_is_kept_over_it() {
        var c = ZemerConfig().withApproved(ZemerArtist.byName("Avraham Fried"))
        c = c.withApproved(ZemerArtist("UC1", "Avraham Fried"))
        assertEquals(listOf("UC1"), c.approved.map { it.id })
        c = c.withApproved(ZemerArtist.byName("avraham fried"))
        assertEquals(listOf("UC1"), c.approved.map { it.id })
    }

    @Test fun removing_by_name_removes_it_however_it_was_approved() {
        val byId = ZemerConfig().withApproved(ZemerArtist("UC1", "Avraham Fried")).withoutName("AVRAHAM fried")
        assertTrue(byId.approved.isEmpty())
        val byName = ZemerConfig().withApproved(ZemerArtist.byName("Benny Friedman")).withoutName("benny friedman")
        assertTrue(byName.approved.isEmpty())
    }

    @Test fun removing_by_id_leaves_the_others() {
        val c = ZemerConfig().withApproved(ZemerArtist("UC1", "A")).withApproved(ZemerArtist("UC2", "B")).withoutId("UC1")
        assertEquals(listOf("UC2"), c.approved.map { it.id })
    }

    @Test fun approves_ignores_case_spacing_and_direction_marks() {
        val c = ZemerConfig().withApproved(ZemerArtist.byName("Avraham Fried"))
        assertTrue(c.approves("avraham   FRIED"))
        assertTrue(c.approves("\u200Favraham fried\u200E"))
        assertFalse(c.approves("Someone Else"))
        assertFalse(c.approves(""))
    }

    @Test fun the_list_stays_sorted_by_name() {
        val c = ZemerConfig().withApproved(ZemerArtist.byName("Zed")).withApproved(ZemerArtist.byName("abe")).withApproved(ZemerArtist.byName("Mo"))
        assertEquals(listOf("abe", "Mo", "Zed"), c.approved.map { it.name })
    }
}
