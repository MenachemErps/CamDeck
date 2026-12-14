package app.camdeck.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectionsSearchTest {
    private val all = SettingsIndex.all

    @Test
    fun theDetectionsPageIsInTheCamerasGroupNextToYourCameras() {
        val cameras = SettingsPage.entries.filter { it.group == "Cameras" }
        assertEquals(
            listOf(SettingsPage.CAMERAS, SettingsPage.DETECTIONS, SettingsPage.UNIFI, SettingsPage.MOTION, SettingsPage.PIP),
            cameras
        )
        assertEquals("Cameras \u2192 Detections", SettingsPage.DETECTIONS.path)
    }

    @Test
    fun theUnifiAndMovementPagesKeepTheNamesTheRestOfTheAppUses() {
        assertEquals("Cameras \u2192 UniFi detections", SettingsPage.UNIFI.path)
        assertEquals("Cameras \u2192 Movement detection on this tablet", SettingsPage.MOTION.path)
    }

    @Test
    fun theSettingsBothSourcesShareAreFoundOnTheDetectionsPage() {
        for (q in listOf("keep each detection", "most shown", "close the big picture", "several detections", "strip on the left")) {
            val r = SettingsSearch.search(q, all)
            assertTrue(q, r.isNotEmpty())
            assertEquals(q, SettingsPage.DETECTIONS, r.first().page)
        }
    }

    @Test
    fun skippingDuplicatePhotosIsFoundOnTheDetectionsPage() {
        val r = SettingsSearch.search("skip duplicate", all)
        assertTrue(r.any { it.page == SettingsPage.DETECTIONS })
    }

    @Test
    fun theSameMomentSettingsAreFound() {
        val r = SettingsSearch.search("same moment", all)
        assertTrue(r.isNotEmpty())
        assertTrue(r.all { it.page == SettingsPage.DETECTIONS })
        assertTrue(SettingsSearch.search("both sources", all).any { it.page == SettingsPage.DETECTIONS })
    }

    @Test
    fun theConnectionSettingsStayOnTheUnifiPage() {
        for (q in listOf("console address", "protect api key", "live status", "self-signed")) {
            val r = SettingsSearch.search(q, all)
            assertTrue(q, r.isNotEmpty())
            assertEquals(q, SettingsPage.UNIFI, r.first().page)
        }
    }

    @Test
    fun peopleOnlyIsFoundOnBothPagesItIsShownOn() {
        val pages = SettingsSearch.search("people only", all).map { it.page }.toSet()
        assertTrue(SettingsPage.DETECTIONS in pages)
        assertTrue(SettingsPage.UNIFI in pages)
    }
}
