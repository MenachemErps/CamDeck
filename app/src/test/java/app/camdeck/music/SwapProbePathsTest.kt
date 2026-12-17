package app.camdeck.music

import app.camdeck.rip.RipNas
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class SwapProbePathsTest {
    @Test
    fun skipsExistingProbeAndPartialFiles() {
        val occupied = setOf(
            RipNas.join("Album", ".camdeck-swap-test-first-old"),
            RipNas.join("Album", ".camdeck-swap-test-second-new.part"),
        )
        val tokens = listOf("first", "second", "third").iterator()

        val paths = unusedSwapProbePaths("Album", occupied::contains) { tokens.next() }

        assertEquals(RipNas.join("Album", ".camdeck-swap-test-third-old"), paths.oldPath)
        assertEquals(RipNas.join("Album", ".camdeck-swap-test-third-new"), paths.newPath)
    }

    @Test
    fun stopsWhenNoUnusedNamesCanBeFound() {
        try {
            unusedSwapProbePaths("Album", { true }) { "occupied" }
            fail("Expected the probe name search to stop")
        } catch (_: IOException) {
            // Every candidate, including its partial-file names, is already occupied.
        }
    }
}
