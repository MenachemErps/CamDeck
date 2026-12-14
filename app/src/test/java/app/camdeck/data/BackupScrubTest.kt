package app.camdeck.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class BackupScrubTest {
    private val cam = CameraConfig(
        id = "c1", name = "Door", url = "rtsp://admin:s3cret@192.168.1.20:554/stream1",
        subUrl = "rtsp://admin:s3cret@192.168.1.20:554/stream2", username = "admin", password = "s3cret",
    )
    private val full = AppSettings(
        cameras = listOf(cam), pin = "1234", updateToken = "ghp_x", googleWeatherKey = "gk", visionKey = "vk",
    )

    @Test fun stripsLoginFromAddresses() {
        assertEquals("rtsp://192.168.1.20:554/s", BackupScrub.stripLogin("rtsp://u:p@192.168.1.20:554/s"))
        assertEquals("rtsps://host/s", BackupScrub.stripLogin("rtsps://onlyuser@host/s"))
        assertEquals("rtsp://host/a@b", BackupScrub.stripLogin("rtsp://host/a@b"))
        assertEquals("", BackupScrub.stripLogin(""))
        assertEquals("not a url", BackupScrub.stripLogin("not a url"))
    }

    /** The whole backup text must not contain any secret: password, login in an address, PIN, token or key. */
    @Test fun backupTextHasNoSecrets() {
        val text = BackupScrub.settings(full).toJson().toString()
        for (secret in listOf("s3cret", "admin:", "\"1234\"", "ghp_x", "\"gk\"", "\"vk\"")) {
            assertFalse("backup contains $secret", text.contains(secret))
        }
        val c = BackupScrub.settings(full).cameras.single()
        assertEquals("", c.password)
        assertEquals("admin", c.username)
        assertEquals("rtsp://192.168.1.20:554/stream1", c.url)
    }

    @Test fun restoreOnSameTabletKeepsItsPasswordAndLogin() {
        val file = AppSettings.fromJson(BackupScrub.settings(full).toJson())
        val back = BackupScrub.restoreCameras(file.cameras, full.cameras).single()
        assertEquals(cam, back)
    }

    @Test fun restoreOnNewTabletLeavesPasswordEmpty() {
        val file = AppSettings.fromJson(BackupScrub.settings(full).toJson())
        val back = BackupScrub.restoreCameras(file.cameras, emptyList()).single()
        assertEquals("", back.password)
        assertFalse(BackupScrub.hasLogin(back.url))
        assertEquals(listOf("Door"), BackupScrub.needPassword(listOf(back)))
    }

    @Test fun olderBackupWithPasswordIsUsedAsItIs() {
        val old = cam.copy(password = "older")
        assertEquals("older", BackupScrub.restoreCameras(listOf(old), listOf(cam)).single().password)
    }

    @Test fun changedAddressIsNotGivenTheOldLogin() {
        val moved = cam.copy(url = "rtsp://192.168.1.99:554/stream1", password = "")
        val back = BackupScrub.restoreCameras(listOf(moved), listOf(cam)).single()
        assertEquals("rtsp://192.168.1.99:554/stream1", back.url)
        assertEquals("s3cret", back.password)
    }
}
