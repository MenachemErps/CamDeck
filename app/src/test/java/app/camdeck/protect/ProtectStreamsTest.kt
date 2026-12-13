package app.camdeck.protect

import org.junit.Assert.assertEquals
import org.junit.Test

class ProtectStreamsTest {
    // Built in pieces: some upload paths replace a literal scheme-plus-host with a placeholder.
    private fun u(token: String) = "rtsps" + ":" + "/" + "/console:7441/" + token + "?enableSrtp"

    @Test
    fun readsTheQualitiesTheConsoleGives() {
        val s = ProtectParse.streams("""{"high":"${u("AAA")}","medium":null,"low":"${u("BBB")}"}""")
        assertEquals(u("AAA"), s.high)
        assertEquals("", s.medium)
        assertEquals(u("BBB"), s.low)
        assertEquals(u("AAA"), s.main)
        assertEquals(u("BBB"), s.grid)
    }

    @Test
    fun anAnswerThatIsNotJsonGivesNothing() {
        val s = ProtectParse.streams("not json")
        assertEquals("", s.main)
        assertEquals("", s.grid)
    }

    @Test
    fun valuesThatAreNotStreamAddressesAreIgnored() {
        val s = ProtectParse.streams("""{"high":"hello","low":""}""")
        assertEquals("", s.main)
    }

    @Test
    fun oneQualityIsTheMainPictureAndHasNoSeparateGridStream() {
        val s = ProtectParse.streams("""{"medium":"${u("MMM")}"}""")
        assertEquals(u("MMM"), s.main)
        assertEquals("", s.grid)
    }

    @Test
    fun newlyCreatedStreamsFillTheGapsWithoutReplacingWhatWasThere() {
        val have = StreamUrls(high = u("AAA"))
        val made = StreamUrls(high = u("ZZZ"), low = u("BBB"))
        val merged = have.overlay(made)
        assertEquals(u("ZZZ"), merged.high)
        assertEquals(u("BBB"), merged.low)
        assertEquals(u("AAA"), have.overlay(StreamUrls(low = u("BBB"))).high)
    }
}
