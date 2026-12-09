package app.camdeck.rip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RipNasPathTest {
    @Test fun join_skips_empty_pieces_and_uses_backslashes() {
        assertEquals("Music\\Rips\\Artist\\Album\\01 - T.flac", RipNas.join("Music/Rips", "Artist", "", "Album", "01 - T.flac"))
        assertEquals("Artist\\Album", RipNas.join("", "Artist", "Album"))
        assertEquals("", RipNas.join("", ""))
    }

    @Test fun parent_of_a_path() {
        assertEquals("A\\B", RipNas.parent("A\\B\\c.flac"))
        assertEquals("", RipNas.parent("c.flac"))
    }

    @Test fun the_server_and_folder_are_cleaned() {
        assertEquals("nas", RipDest.cleanHost("\\\\nas\\music"))
        assertEquals("192.168.1.5", RipDest.cleanHost(" 192.168.1.5/music "))
        assertEquals("Music\\Rips", RipDest.cleanPath("/Music/Rips/"))
    }

    @Test fun a_destination_needs_server_share_and_user() {
        assertFalse(RipDest(host = "nas", share = "music").ready)
        assertTrue(RipDest(host = "nas", share = "music", user = "me").ready)
        assertEquals("\\\\nas\\music\\Rips", RipDest(host = "nas", share = "music", folder = "Rips").display)
    }
}
