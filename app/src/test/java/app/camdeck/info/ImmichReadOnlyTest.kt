package app.camdeck.info

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Owner's rule: CamDeck never changes anything on the Immich server. This test reads the Immich source files and fails if a
 * call to a new Immich address appears, if anything but the read-only search is sent with POST, or if PUT, PATCH or DELETE is
 * used at all. A new read-only address can be added to [ALLOWED] on purpose, after checking that it only reads.
 */
class ImmichReadOnlyTest {
    private val ALLOWED = setOf(
        "/api/memories",
        "/api/assets/memory-lane",
        "/api/albums",
        "/api/albums/{}",
        "/api/api-keys/me",
        "/api/search/metadata",
        "/api/assets/{}/thumbnail",
        "/api/assets/{}/video/playback",
    )

    private fun source(name: String): String {
        val rel = "src/main/java/app/camdeck/info/$name"
        val f = listOf(File(rel), File("app/$rel")).firstOrNull { it.exists() } ?: throw AssertionError("$name not found")
        return f.readText()
    }

    private val files = listOf("ImmichMemories.kt", "PrivateAlbumIds.kt")

    @Test fun onlyKnownReadOnlyAddresses() {
        val path = Regex("""\${'$'}base(/api/[^"?\s]*)""")
        val found = files.flatMap { n -> path.findAll(source(n)).map { it.groupValues[1] }.toList() }
            .map { it.replace(Regex("""\$\{[^}]*\}"""), "{}").replace(Regex("""\$[A-Za-z_][A-Za-z0-9_.]*"""), "{}") }
        assertTrue("no Immich addresses found; the test is reading the wrong file", found.isNotEmpty())
        val unknown = found.filterNot { it in ALLOWED }
        assertTrue("Immich addresses not on the read-only list: $unknown", unknown.isEmpty())
    }

    @Test fun postIsOnlyTheSearch() {
        val calls = files.flatMap { n -> source(n).lines() }.filter { "postText(" in it && "fun postText" !in it }
        assertTrue("no search calls found", calls.isNotEmpty())
        for (line in calls) assertTrue("POST to something other than the search: $line", "/api/search/metadata" in line)
    }

    @Test fun noWritingMethods() {
        for (n in files) {
            val s = source(n)
            for (m in listOf("\"PUT\"", "\"PATCH\"", "\"DELETE\"")) assertFalse("$n uses $m", m in s)
        }
    }
}
