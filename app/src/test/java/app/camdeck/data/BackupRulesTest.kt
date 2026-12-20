package app.camdeck.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Review SEC-3: Android's own backup must leave out every preferences file that holds a secret, in both rule files (Android 11
 * and older read backup_rules.xml; 12 and newer read data_extraction_rules.xml, once for cloud backup and once for device transfer).
 */
class BackupRulesTest {
    /** The preferences files that hold the PIN, a key, a password or the private-album list. */
    private val SECRET_FILES = setOf("camdeck.xml", "camdeck_cache.xml", "camdeck_lights.xml", "protect_events.xml", "spotify_auth.xml")

    private fun res(name: String): String {
        val rel = "src/main/res/xml/$name"
        val f = listOf(File(rel), File("app/$rel")).firstOrNull { it.exists() } ?: throw AssertionError("$name not found")
        return f.readText()
    }

    private val EXCLUDE = Regex("""<exclude\s+domain="sharedpref"\s+path="([^"]+)"\s*/>""")

    private fun excluded(xml: String): Set<String> = EXCLUDE.findAll(xml).map { it.groupValues[1] }.toSet()

    private fun section(xml: String, tag: String): String {
        val start = xml.indexOf("<$tag>")
        val end = xml.indexOf("</$tag>")
        assertTrue("<$tag> missing", start >= 0 && end > start)
        return xml.substring(start, end)
    }

    @Test fun oldAndroidLeavesOutEverySecretFile() {
        assertEquals(SECRET_FILES, excluded(res("backup_rules.xml")))
    }

    @Test fun newAndroidLeavesOutEverySecretFileInBothKinds() {
        val xml = res("data_extraction_rules.xml")
        assertEquals(SECRET_FILES, excluded(section(xml, "cloud-backup")))
        assertEquals(SECRET_FILES, excluded(section(xml, "device-transfer")))
    }

    /** The rule files only work when the manifest points to them. */
    @Test fun manifestUsesBothRuleFiles() {
        val rel = "src/main/AndroidManifest.xml"
        val m = listOf(File(rel), File("app/$rel")).first { it.exists() }.readText()
        assertTrue("fullBackupContent not set", "android:fullBackupContent=\"@xml/backup_rules\"" in m)
        assertTrue("dataExtractionRules not set", "android:dataExtractionRules=\"@xml/data_extraction_rules\"" in m)
    }
}
