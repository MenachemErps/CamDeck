package app.camdeck.data

import app.camdeck.util.FakeCipher
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecretFieldsTest {
    private fun settings() = JSONObject(
        """{"visionKey":"sk-abc123","googleWeatherKey":"gw-999999","updateToken":"ghp_token1","updateRepo":"a/b","pin":"4321",
        "cameras":[{"name":"Door","url":"rtsp-door","username":"admin","password":"hunter22"},{"name":"Yard","url":"rtsp-yard","password":""}]}"""
    )

    // Cameras with ids, as the real settings document has them (CameraConfig.toJson always writes "id").
    private fun twoCameras() = JSONObject(
        """{"visionKey":"","googleWeatherKey":"","updateToken":"",
        "cameras":[{"id":"c1","name":"Door","password":"hunter22"},{"id":"c2","name":"Yard","password":"swordfish"}]}"""
    )

    @Test
    fun everySecretIsLockedAndNothingElseIs() {
        val f = SecretFields(FakeCipher())
        val o = f.sealSettings(settings())
        assertTrue(o.getString("visionKey").startsWith("enc1:"))
        assertTrue(o.getString("googleWeatherKey").startsWith("enc1:"))
        assertTrue(o.getString("updateToken").startsWith("enc1:"))
        val door = o.getJSONArray("cameras").getJSONObject(0)
        assertTrue(door.getString("password").startsWith("enc1:"))
        assertEquals("admin", door.getString("username"))
        assertEquals("rtsp-door", door.getString("url"))
        assertEquals("a/b", o.getString("updateRepo"))
        assertEquals("4321", o.getString("pin"))
        // A camera without a password stays blank, not locked.
        assertEquals("", o.getJSONArray("cameras").getJSONObject(1).getString("password"))
    }

    @Test
    fun noSecretIsReadableInTheSavedText() {
        val s = SecretFields(FakeCipher()).sealSettings(settings()).toString()
        for (secret in listOf("sk-abc123", "gw-999999", "ghp_token1", "hunter22")) assertFalse(s.contains(secret))
    }

    @Test
    fun unlockingGivesTheOriginalBack() {
        val f = SecretFields(FakeCipher())
        val o = f.sealSettings(settings())
        assertEquals(0, SecretFields(FakeCipher()).openSettings(o))
        assertEquals("sk-abc123", o.getString("visionKey"))
        assertEquals("gw-999999", o.getString("googleWeatherKey"))
        assertEquals("ghp_token1", o.getString("updateToken"))
        assertEquals("hunter22", o.getJSONArray("cameras").getJSONObject(0).getString("password"))
    }

    @Test
    fun theSameKeyKeepsTheSameLockedTextSoNothingIsRewrittenForNoReason() {
        val c = FakeCipher()
        val f = SecretFields(c)
        val first = f.sealSettings(settings()).getString("visionKey")
        val calls = c.encryptCalls
        val second = f.sealSettings(settings()).getString("visionKey")
        assertEquals(first, second)
        assertEquals(calls, c.encryptCalls)
    }

    @Test
    fun readingThenSavingAgainGivesTheSavedTextBack() {
        val saved = SecretFields(FakeCipher()).sealSettings(settings())
        val f = SecretFields(FakeCipher())
        val o = JSONObject(saved.toString())
        f.openSettings(o)
        f.sealSettings(o)
        assertEquals(saved.getString("visionKey"), o.getString("visionKey"))
        assertEquals(saved.getString("updateToken"), o.getString("updateToken"))
    }

    @Test
    fun keysThatCantBeUnlockedBecomeBlankAndAreCounted() {
        val saved = SecretFields(FakeCipher()).sealSettings(settings())
        val o = JSONObject(saved.toString())
        val f = SecretFields(FakeCipher(failDecrypt = true))
        // visionKey, googleWeatherKey, updateToken and one camera password.
        assertEquals(4, f.openSettings(o))
        assertEquals(4, f.heldCount.value)
        assertEquals("", o.getString("visionKey"))
        assertEquals("a/b", o.getString("updateRepo"))
    }

    @Test
    fun aKeyThatCantBeUnlockedIsKeptAndWrittenBackAsItWas() {
        val saved = SecretFields(FakeCipher()).sealSettings(settings())
        val lockedVision = saved.getString("visionKey")
        val lockedPassword = saved.getJSONArray("cameras").getJSONObject(0).getString("password")
        val f = SecretFields(FakeCipher(failDecrypt = true))
        val o = JSONObject(saved.toString())
        f.openSettings(o)
        // Saving while the keys are still blank puts their locked text back instead of blanks.
        f.sealSettings(o)
        assertEquals(lockedVision, o.getString("visionKey"))
        assertEquals(lockedPassword, o.getJSONArray("cameras").getJSONObject(0).getString("password"))
        // A later start with a working key store opens them.
        assertEquals(0, SecretFields(FakeCipher()).openSettings(o))
        assertEquals("sk-abc123", o.getString("visionKey"))
        assertEquals("hunter22", o.getJSONArray("cameras").getJSONObject(0).getString("password"))
    }

    @Test
    fun aNewKeyReplacesTheHeldOneAndForgettingDropsTheRest() {
        val saved = SecretFields(FakeCipher()).sealSettings(settings())
        val f = SecretFields(FakeCipher(failDecrypt = true))
        val o = JSONObject(saved.toString())
        f.openSettings(o)
        o.put("visionKey", "sk-new-9999")
        f.sealSettings(o)
        assertTrue(o.getString("visionKey").startsWith("enc1:"))
        assertFalse(o.toString().contains("sk-new-9999"))
        assertEquals(3, f.heldCount.value)
        f.discardHeld()
        assertEquals(0, f.heldCount.value)
        val blank = JSONObject("""{"visionKey":"","googleWeatherKey":"","updateToken":""}""")
        f.sealSettings(blank)
        assertEquals("", blank.getString("visionKey"))
        assertEquals("", blank.getString("googleWeatherKey"))
    }

    @Test
    fun aHeldCameraPasswordIsDroppedWhenItsCameraIsGone() {
        val saved = SecretFields(FakeCipher()).sealSettings(twoCameras())
        val f = SecretFields(FakeCipher(failDecrypt = true))
        val o = JSONObject(saved.toString())
        assertEquals(2, f.openSettings(o))
        assertEquals(2, f.heldCount.value)
        // The Door camera is deleted; the Yard camera stays and keeps its held password.
        o.getJSONArray("cameras").remove(0)
        f.sealSettings(o)
        assertEquals(1, f.heldCount.value)
        assertEquals(
            saved.getJSONArray("cameras").getJSONObject(1).getString("password"),
            o.getJSONArray("cameras").getJSONObject(0).getString("password")
        )
    }

    @Test
    fun aDocumentWithoutACamerasListDoesNotDropHeldCameraPasswords() {
        val f = SecretFields(FakeCipher())
        f.hold("camera:c1:password", "enc1:x")
        f.sealSettings(JSONObject("""{"visionKey":""}"""))
        assertEquals(1, f.heldCount.value)
        assertEquals("enc1:x", f.heldText("camera:c1:password"))
        // An empty list does say that there are no cameras.
        f.sealSettings(JSONObject("""{"visionKey":"","cameras":[]}"""))
        assertEquals(0, f.heldCount.value)
    }

    @Test
    fun pruningOnlyTouchesTheGivenKind() {
        val f = SecretFields(FakeCipher())
        f.hold("visionKey", "enc1:a")
        f.hold("ai:b1", "{}")
        f.hold("camera:gone:password", "enc1:b")
        f.pruneHeld(SecretFields.CAMERA_PREFIX, emptySet())
        assertEquals(2, f.heldCount.value)
        assertEquals("enc1:a", f.heldText("visionKey"))
        assertEquals("{}", f.heldText("ai:b1"))
        assertEquals(null, f.heldText("camera:gone:password"))
    }

    @Test
    fun heldTextIsReleasedOnceTheKeyOpensAgain() {
        val saved = SecretFields(FakeCipher()).sealSettings(settings())
        val f = SecretFields(FakeCipher())
        f.hold("visionKey", "enc1:old")
        assertEquals(1, f.heldCount.value)
        f.openSettings(JSONObject(saved.toString()))
        assertEquals(0, f.heldCount.value)
    }

    @Test
    fun valuesFromAnOlderVersionAreSeenAsNotYetLocked() {
        val f = SecretFields(FakeCipher())
        assertTrue(f.hasPlain(settings()))
        assertFalse(f.hasPlain(f.sealSettings(settings())))
        assertEquals(0, f.openSettings(settings()))
    }

    /**
     * Review SC-1: a key store that can't lock leaves no key readable in the saved text (before, they were saved plain), and the
     * failures are counted so Settings can say so.
     */
    @Test
    fun aKeyStoreThatFailsSavesNoKeyReadableAndSaysSo() {
        val f = SecretFields(FakeCipher(failEncrypt = true))
        val o = f.sealSettings(settings())
        assertEquals("", o.getString("visionKey"))
        assertFalse(f.hasPlain(o))
        for (secret in listOf("sk-abc123", "gw-999999", "ghp_token1", "hunter22")) assertFalse(o.toString().contains(secret))
        assertTrue(f.sealFailures.value >= 4)
        // Settings that aren't secrets are saved as usual.
        assertEquals("a/b", o.getString("updateRepo"))
    }

    @Test
    fun aSingleFieldInsideAnArrayWorksToo() {
        val f = SecretFields(FakeCipher())
        val list = JSONArray().put(JSONObject().put("id", "b1").put("key", "or-key-123")).put(JSONObject().put("id", "b2").put("key", ""))
        for (i in 0 until list.length()) f.sealIn(list.getJSONObject(i), "key")
        assertTrue(list.getJSONObject(0).getString("key").startsWith("enc1:"))
        assertEquals("", list.getJSONObject(1).getString("key"))
        assertTrue(f.openIn(list.getJSONObject(0), "key"))
        assertEquals("or-key-123", list.getJSONObject(0).getString("key"))
    }
}
