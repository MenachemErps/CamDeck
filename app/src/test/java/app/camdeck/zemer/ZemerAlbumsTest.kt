package app.camdeck.zemer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZemerAlbumsTest {
    private val approved = setOf("avraham fried", "benny friedman")

    @Test fun credits_are_split_at_a_comma_and_keep_their_spelling() {
        assertEquals(listOf("Avraham Fried", "Benny Friedman"), ZemerNames.credits("Avraham Fried, Benny Friedman"))
        assertEquals(listOf("A"), ZemerNames.credits("  A  "))
        assertTrue(ZemerNames.credits("").isEmpty())
    }

    @Test fun a_song_belongs_to_its_first_approved_artist() {
        assertEquals("avraham fried", ZemerNames.ownerKey("Avraham Fried, Benny Friedman", approved))
        assertEquals("benny friedman", ZemerNames.ownerKey("Benny Friedman, Avraham Fried", approved))
        assertEquals("benny friedman", ZemerNames.ownerKey("Some Guest, Benny Friedman", approved))
    }

    @Test fun a_name_with_a_comma_that_is_approved_as_a_whole_is_its_own_owner() {
        assertEquals("fried, avraham", ZemerNames.ownerKey("Fried, Avraham", setOf("fried, avraham")))
    }

    @Test fun with_no_approved_artist_the_first_credit_is_used() {
        assertEquals("someone", ZemerNames.ownerKey("Someone, Else", approved))
        assertEquals("", ZemerNames.ownerKey("", approved))
    }

    @Test fun album_titles_are_cleaned() {
        assertEquals("Chavrusa", ZemerNames.cleanAlbum("  Chavrusa \u200F"))
        assertEquals("A B", ZemerNames.cleanAlbum("A    B"))
    }

    @Test fun a_slash_never_starts_a_new_folder_level() {
        assertEquals("AC-DC", ZemerNames.folderPart("AC/DC", "x"))
        assertEquals("Album", ZemerNames.folderPart("  ", "Album"))
    }

    @Test fun the_same_album_has_the_same_id_and_other_albums_and_artists_do_not() {
        assertEquals(ZemerNames.albumKey("Avraham Fried", "Chavrusa"), ZemerNames.albumKey(" avraham  FRIED", "chavrusa "))
        assertNotEquals(ZemerNames.albumKey("Avraham Fried", "Chavrusa"), ZemerNames.albumKey("Avraham Fried", "Other"))
        assertNotEquals(ZemerNames.albumKey("Avraham Fried", "Chavrusa"), ZemerNames.albumKey("Benny Friedman", "Chavrusa"))
        assertNotEquals(ZemerNames.otherKey("Avraham Fried"), ZemerNames.otherKey("Benny Friedman"))
    }

    @Test fun an_album_is_remembered_and_a_blank_one_is_not() {
        val m = AlbumMemory()
        assertTrue(m.learn("s1", " Chavrusa "))
        assertEquals("Chavrusa", m.get("s1"))
        assertFalse(m.learn("s1", "Chavrusa"))
        assertFalse(m.learn("", "x"))
        assertFalse(m.learn("s2", "   "))
        assertNull(m.get("s2"))
        assertEquals(1, m.size())
    }

    @Test fun a_changed_album_replaces_the_old_one() {
        val m = AlbumMemory()
        m.learn("s1", "Old")
        assertTrue(m.learn("s1", "New"))
        assertEquals("New", m.get("s1"))
    }

    @Test fun learning_many_says_whether_anything_was_new() {
        val m = AlbumMemory()
        assertTrue(m.learnAll(listOf("a" to "One", "b" to "Two")))
        assertFalse(m.learnAll(listOf("a" to "One", "b" to "Two")))
        assertTrue(m.learnAll(listOf("a" to "One", "c" to "Three")))
        assertEquals(3, m.size())
    }

    @Test fun the_oldest_are_forgotten_first() {
        val m = AlbumMemory(max = 3)
        m.learnAll(listOf("1" to "a", "2" to "b", "3" to "c"))
        m.learn("1", "a2")
        m.learn("4", "d")
        assertNull(m.get("2"))
        assertEquals("a2", m.get("1"))
        assertEquals("d", m.get("4"))
        assertEquals(3, m.size())
    }

    @Test fun it_survives_being_saved_and_loaded() {
        val m = AlbumMemory()
        m.learnAll(listOf("s1" to "\u05E9\u05D9\u05E8", "s2" to "Two"))
        val back = AlbumMemory()
        back.fromJson(org.json.JSONObject(m.toJson().toString()))
        assertEquals("\u05E9\u05D9\u05E8", back.get("s1"))
        assertEquals("Two", back.get("s2"))
        assertEquals(2, back.size())
    }
}
