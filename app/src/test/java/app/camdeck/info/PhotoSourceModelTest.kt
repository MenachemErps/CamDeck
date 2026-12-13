package app.camdeck.info

import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoSourceModelTest {
    @Test
    fun aSavedChoiceComesBackTheSame() {
        val c = PhotoSourceConfig(PhotoSource.NETWORK, "abc123", "Photos\\2019", "", "", 40, false)
        assertEquals(c, PhotoSourceConfig.fromJson(c.toJson()))
        val d = PhotoSourceConfig(PhotoSource.DEVICE, "", "", "content://tree/x", "Pictures", 25, true)
        assertEquals(d, PhotoSourceConfig.fromJson(d.toJson()))
    }

    @Test
    fun anythingUnreadableIsTheDefaultWhichIsImmich() {
        for (junk in listOf(null, "", "not json", "[1]", "{\"source\":\"nonsense\"}")) {
            assertEquals(PhotoSource.IMMICH, PhotoSourceConfig.fromJson(junk).source)
        }
        assertEquals(PhotoSourceConfig(), PhotoSourceConfig.fromJson(""))
    }

    @Test
    fun theCountIsHeldToItsRange() {
        assertEquals(10, PhotoSourceConfig.fromJson("{\"count\":1}").count)
        assertEquals(60, PhotoSourceConfig.fromJson("{\"count\":9999}").count)
        assertEquals(PhotoSourceConfig.DEFAULT_COUNT, PhotoSourceConfig.fromJson("{\"source\":\"device\"}").count)
    }

    @Test
    fun theListDependsOnTheFoldersTheCountAndTheSubfoldersSwitch() {
        val a = PhotoSourceConfig(PhotoSource.NETWORK, "s1", "Photos", count = 30)
        assertNotEquals(a.tag(), a.copy(netPath = "Other").tag())
        assertNotEquals(a.tag(), a.copy(count = 40).tag())
        assertNotEquals(a.tag(), a.copy(subfolders = false).tag())
        assertNotEquals(a.tag(), a.copy(netShareId = "s2").tag())
        // The tablet's folder doesn't depend on the network fields, and Immich's tag stays the same whatever they hold.
        val d = PhotoSourceConfig(PhotoSource.DEVICE, deviceUri = "content://t")
        assertEquals(d.tag(), d.copy(netPath = "x", netShareId = "y").tag())
        assertEquals("immich", PhotoSourceConfig(netPath = "x", count = 50).tag())
    }

    @Test
    fun onlyPictureFilesAreRead() {
        assertTrue(PhotoFileRules.isImageName("IMG_0001.JPG"))
        assertTrue(PhotoFileRules.isImageName("a.b.jpeg"))
        assertTrue(PhotoFileRules.isImageName("x.png"))
        assertTrue(PhotoFileRules.isImageName("x.webp"))
        assertFalse(PhotoFileRules.isImageName("x.heic"))
        assertFalse(PhotoFileRules.isImageName("x.mp4"))
        assertFalse(PhotoFileRules.isImageName("noextension"))
        assertFalse(PhotoFileRules.isImageName("jpg"))
    }

    @Test
    fun hiddenAndHousekeepingFoldersAreSkipped() {
        assertTrue(PhotoFileRules.skipDir("@eaDir"))
        assertTrue(PhotoFileRules.skipDir("#recycle"))
        assertTrue(PhotoFileRules.skipDir(".thumbnails"))
        assertTrue(PhotoFileRules.skipDir("\$RECYCLE.BIN"))
        assertTrue(PhotoFileRules.skipDir("System Volume Information"))
        assertFalse(PhotoFileRules.skipDir("Holiday 2019"))
        assertFalse(PhotoFileRules.skipDir("Thumbnails"))
    }

    @Test
    fun anAddressCanBeReadBack() {
        val net = PhotoFileRules.parseRef(PhotoFileRules.netRef("abc123", "Photos\\2019\\a.jpg"))
        assertTrue(net is PhotoRef.Net)
        assertEquals("abc123", (net as PhotoRef.Net).shareId)
        assertEquals("Photos\\2019\\a.jpg", net.path)
        val dev = PhotoFileRules.parseRef("d:content://tree/primary%3APictures/document/x")
        assertTrue(dev is PhotoRef.Dev)
        assertEquals("content://tree/primary%3APictures/document/x", (dev as PhotoRef.Dev).uri)
    }

    @Test
    fun anythingElseIsNotAnAddress() {
        for (bad in listOf("", "x", "n:", "n:abc", "n::p", "n:abc:", "d:", "http:x")) assertNull(bad, PhotoFileRules.parseRef(bad))
    }

    @Test
    fun aPicturesIdIsShortStableAndSafeAsAFileName() {
        val id = PhotoFileRules.idFor("n:abc123:Photos\\a.jpg")
        assertEquals(17, id.length)
        assertTrue(PhotoFileRules.isFileId(id))
        assertEquals(id, PhotoFileRules.idFor("n:abc123:Photos\\a.jpg"))
        assertNotEquals(id, PhotoFileRules.idFor("n:abc123:Photos\\b.jpg"))
    }

    @Test
    fun immichIdsAreNeverTakenForFileIds() {
        assertFalse(PhotoFileRules.isFileId("3fa85f64-5717-4562-b3fc-2c963f66afa6"))
        assertFalse(PhotoFileRules.isFileId(""))
        assertFalse(PhotoFileRules.isFileId("f123"))
        assertFalse(PhotoFileRules.isFileId("F0123456789abcdef"))
        assertFalse(PhotoFileRules.isFileId("f0123456789ABCDEF"))
        assertTrue(PhotoFileRules.isFileId("f0123456789abcdef"))
    }

    @Test
    fun theFolderNameIsTheOneBeforeTheFile() {
        assertEquals("2019", PhotoFileRules.folderOf("Photos\\2019\\a.jpg"))
        assertEquals("Photos", PhotoFileRules.folderOf("Photos/a.jpg"))
        assertEquals("", PhotoFileRules.folderOf("a.jpg"))
        assertEquals("", PhotoFileRules.folderOf(""))
    }

    @Test
    fun theDailySetIsTheSameAllDayWhateverOrderTheFilesWereFoundIn() {
        val items = (1..50).map { "p" + String.format("%02d", it) }
        val a = PhotoFileRules.pick(items, 7, 123L) { it }
        val b = PhotoFileRules.pick(items.reversed(), 7, 123L) { it }
        assertEquals(7, a.size)
        assertEquals(a, b)
        assertEquals(7, a.toSet().size)
        assertTrue(items.containsAll(a))
    }

    @Test
    fun aShortListIsTakenWholeAndSorted() {
        assertEquals(listOf("a", "b", "c"), PhotoFileRules.pick(listOf("c", "a", "b"), 10, 5L) { it })
        assertTrue(PhotoFileRules.pick(emptyList<String>(), 5, 5L) { it }.isEmpty())
        assertTrue(PhotoFileRules.pick(listOf("a"), 0, 5L) { it }.isEmpty())
        assertTrue(PhotoFileRules.pick(listOf("a"), -3, 5L) { it }.isEmpty())
    }

    @Test
    fun theCamerasDateIsReadAndNonsenseIsNot() {
        assertEquals(LocalDateTime.of(2019, 11, 5, 20, 15, 0), PhotoFileRules.parseExifDate("2019:11:05 20:15:00"))
        assertEquals(LocalDateTime.of(2019, 11, 5, 20, 15, 0), PhotoFileRules.parseExifDate(" 2019:11:05 20:15:00 "))
        assertNull(PhotoFileRules.parseExifDate(null))
        assertNull(PhotoFileRules.parseExifDate(""))
        assertNull(PhotoFileRules.parseExifDate("junk"))
        assertNull(PhotoFileRules.parseExifDate("0000:00:00 00:00:00"))
        assertNull(PhotoFileRules.parseExifDate("1904:01:01 00:00:00"))
    }

    @Test
    fun aFilesOwnDateIsUsedWhenThereIsNoCameraDate() {
        val zone = java.time.ZoneOffset.UTC
        assertEquals(LocalDateTime.of(1970, 1, 2, 0, 0, 0), PhotoFileRules.fromMillis(86_400_000L, zone))
        assertNull(PhotoFileRules.fromMillis(0L, zone))
        assertNull(PhotoFileRules.fromMillis(-5L, zone))
    }

    @Test
    fun theDateIsKeptInTheListsOwnForm() {
        assertEquals("2019-11-05T20:15:00", PhotoFileRules.takenText(LocalDateTime.of(2019, 11, 5, 20, 15)))
        assertEquals("2019-11-05T00:00:00", PhotoFileRules.takenText(LocalDateTime.of(2019, 11, 5, 0, 0)))
        // The photo viewer reads the first ten characters as the date.
        assertEquals("2019-11-05", PhotoFileRules.takenText(LocalDateTime.of(2019, 11, 5, 20, 15)).take(10))
    }

    @Test
    fun aPictureIsTurnedUprightByItsOrientation() {
        assertEquals(0, PhotoFileRules.rotationFor(1))
        assertEquals(180, PhotoFileRules.rotationFor(3))
        assertEquals(90, PhotoFileRules.rotationFor(6))
        assertEquals(270, PhotoFileRules.rotationFor(8))
        assertEquals(0, PhotoFileRules.rotationFor(0))
        assertEquals(0, PhotoFileRules.rotationFor(99))
    }

    @Test
    fun aBigPictureIsReadAtAHalfOrQuarterSizeNotInFull() {
        assertEquals(1, PhotoFileRules.sampleFor(1000, 800, 1920))
        assertEquals(2, PhotoFileRules.sampleFor(4000, 3000, 1920))
        assertEquals(4, PhotoFileRules.sampleFor(8000, 6000, 1920))
        assertEquals(1, PhotoFileRules.sampleFor(0, 0, 1920))
        assertEquals(1, PhotoFileRules.sampleFor(4000, 3000, 0))
    }

    @Test
    fun aPictureIsScaledDownKeepingItsShapeAndNeverUp() {
        assertEquals(1920 to 1440, PhotoFileRules.fitSize(4000, 3000, 1920))
        assertEquals(1440 to 1920, PhotoFileRules.fitSize(3000, 4000, 1920))
        assertEquals(1000 to 800, PhotoFileRules.fitSize(1000, 800, 1920))
        assertEquals(480 to 270, PhotoFileRules.fitSize(1920, 1080, 480))
        assertNotNull(PhotoFileRules.fitSize(0, 0, 100))
    }
}
