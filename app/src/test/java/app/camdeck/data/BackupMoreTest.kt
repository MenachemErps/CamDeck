package app.camdeck.data

import app.camdeck.spotify.SpotifyArtist
import app.camdeck.spotify.SpotifyConfig
import app.camdeck.zemer.ZemerArtist
import app.camdeck.zemer.ZemerConfig
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupMoreTest {
    // ---- the small settings kept in the cache

    @Test
    fun theCacheCopyHoldsOnlyTheKnownKeysThatHaveAValue() {
        val store = mapOf(
            "motion_ai" to "{\"tag\":true}", "tint_tweaks" to "t", "extras" to "SECRET", "zemer_cfg" to "PIN", "photo_source" to "a folder choice",
        )
        val o = BackupMore.cacheJson { store[it] }
        assertEquals(setOf("motion_ai", "tint_tweaks"), o.keys().asSequence().toSet())
        assertEquals("{\"tag\":true}", o.getString("motion_ai"))
    }

    @Test
    fun theMainSettingsThePinsAndTheFolderChoiceAreNeverCopiedFromTheCache() {
        for (k in listOf("extras", "zemer_cfg", "photo_source", "zemer_lib3", "zemer_albums", "autobackup_hash", "autobackup_on")) {
            assertFalse(k, k in BackupMore.CACHE_KEYS)
        }
        assertEquals(BackupMore.CACHE_KEYS.size, BackupMore.CACHE_KEYS.toSet().size)
    }

    @Test
    fun aValueThatIsTooLongIsLeftOutAndOneAtTheLimitStays() {
        val store = mapOf("motion_ai" to "x".repeat(BackupMore.MAX_VALUE + 1), "tint_tweaks" to "y".repeat(BackupMore.MAX_VALUE))
        val o = BackupMore.cacheJson { store[it] }
        assertFalse(o.has("motion_ai"))
        assertTrue(o.has("tint_tweaks"))
    }

    @Test
    fun aReadThatFailsLeavesOnlyThatKeyOut() {
        val o = BackupMore.cacheJson { if (it == "motion_ai") throw IllegalStateException("boom") else "v" }
        assertFalse(o.has("motion_ai"))
        assertTrue(o.has("tint_tweaks"))
    }

    @Test
    fun whatIsReadBackIsOnlyKnownKeysAsText() {
        val o = JSONObject().put("motion_ai", "a").put("unknown", "b").put("extras", "c").put("tint_tweaks", 5)
            .put("det_group_sec", "x".repeat(BackupMore.MAX_VALUE + 1)).put("det_cross_on", "1")
        assertEquals(mapOf("motion_ai" to "a", "det_cross_on" to "1"), BackupMore.cacheEntries(o))
        assertTrue(BackupMore.cacheEntries(null).isEmpty())
        assertTrue(BackupMore.cacheEntries(JSONObject()).isEmpty())
    }

    @Test
    fun theCacheCopyWrittenAndReadBackIsTheSame() {
        val store = BackupMore.CACHE_KEYS.associateWith { "value of " + it }
        val back = BackupMore.cacheEntries(BackupMore.cacheJson { store[it] })
        assertEquals(store, back)
    }

    // ---- Zemer: the list, never the PIN

    private val withPin = ZemerConfig(
        enabled = true, pinSalt = "salt", pinHash = "hash", pinLength = 6,
        approved = listOf(ZemerArtist("id1", "Artist One", "thumb-one"), ZemerArtist("name:two", "Two")),
        relockMinutes = 15, guardAll = true,
    )

    @Test
    fun theZemerPartNeverHoldsThePin() {
        val text = BackupMore.zemerJson(withPin).toString()
        assertFalse(text, text.contains("salt\":\"salt") || text.contains("hash\":\"hash"))
        assertEquals("", BackupMore.zemerJson(withPin).optString("salt"))
        assertEquals("", BackupMore.zemerJson(withPin).optString("hash"))
        assertEquals(0, BackupMore.zemerJson(withPin).optInt("plen"))
    }

    @Test
    fun restoringTheZemerPartKeepsThePinOfThisTablet() {
        val here = ZemerConfig(enabled = false, pinSalt = "mine", pinHash = "myhash", pinLength = 4, approved = emptyList(), relockMinutes = 10, guardAll = false)
        val merged = BackupMore.zemerMerged(here, BackupMore.zemerJson(withPin))
        assertEquals("mine", merged.pinSalt)
        assertEquals("myhash", merged.pinHash)
        assertEquals(4, merged.pinLength)
        assertTrue(merged.enabled)
        assertEquals(listOf("id1", "name:two"), merged.approved.map { it.id })
        assertEquals("thumb-one", merged.approved.first().thumb)
        assertEquals(15, merged.relockMinutes)
        assertTrue(merged.guardAll)
    }

    @Test
    fun aDamagedZemerPartChangesNothingBadlyAndNeverThrows() {
        val here = withPin.copy(pinSalt = "mine")
        val merged = BackupMore.zemerMerged(here, JSONObject().put("ok", "not a list").put("relock", 9999))
        assertEquals("mine", merged.pinSalt)
        // The re-lock time is held to its range, the list is empty because there was none, Zemer is off because the part didn't say it was on.
        assertEquals(60, merged.relockMinutes)
        assertTrue(merged.approved.isEmpty())
        assertFalse(merged.enabled)
    }

    // ---- UniFi: everything but the key

    @Test
    fun theUnifiPartWrittenAndReadBackIsTheSame() {
        val u = UnifiBackup(
            enabled = true, host = "10.0.0.1", peopleOnly = false, sideRight = true, keepMinutes = 1440, maxShown = 30,
            trustSelfSigned = true, closeSeconds = 30, links = mapOf("cam-a" to "protect-1", "cam-b" to "*", "cam-c" to ""),
        )
        assertEquals(u, UnifiBackup.fromJson(u.toJson()))
    }

    @Test
    fun theUnifiPartHasNoRoomForAKey() {
        val text = UnifiBackup(enabled = true, host = "h").toJson().toString()
        assertFalse(text.contains("apiKey", ignoreCase = true))
        assertFalse(text.contains("key", ignoreCase = true))
    }

    @Test
    fun aMissingPartIsNullAndMissingFieldsAreNullSoTheTabletsOwnValuesStay() {
        assertNull(UnifiBackup.fromJson(null))
        val u = UnifiBackup.fromJson(JSONObject().put("host", "192.168.1.1"))!!
        assertEquals("192.168.1.1", u.host)
        assertNull(u.enabled)
        assertNull(u.peopleOnly)
        assertNull(u.sideRight)
        assertNull(u.keepMinutes)
        assertNull(u.maxShown)
        assertNull(u.trustSelfSigned)
        assertNull(u.closeSeconds)
        assertNull(u.links)
    }

    @Test
    fun aValueOfTheWrongTypeIsTreatedAsMissing() {
        val o = JSONObject().put("enabled", "yes").put("maxShown", "many").put("host", 5).put("sideRight", 1)
        val u = UnifiBackup.fromJson(o)!!
        assertNull(u.enabled)
        assertNull(u.maxShown)
        assertNull(u.host)
        assertNull(u.sideRight)
    }

    @Test
    fun theHostIsTrimmedAndCutAndTheLinksAreCappedAndOnlyTextIsKept() {
        val long = "h".repeat(500)
        assertEquals(UnifiBackup.MAX_HOST, UnifiBackup.fromJson(JSONObject().put("host", "  $long  "))!!.host!!.length)
        val links = JSONObject()
        for (i in 0 until 80) links.put("cam-$i", "p-$i")
        links.put("bad", 5)
        links.put("x".repeat(UnifiBackup.MAX_ID + 1), "v")
        links.put("cam-long", "v".repeat(UnifiBackup.MAX_ID + 1))
        val read = UnifiBackup.fromJson(JSONObject().put("links", links))!!.links!!
        assertEquals(UnifiBackup.MAX_LINKS, read.size)
        assertFalse(read.containsKey("bad"))
        assertFalse(read.containsKey("cam-long"))
    }

    // ---- UniFi clips and Spotify

    @Test
    fun theClipSwitchAndLengthAreBackedUpButNeverTheSavedUnifiLogin() {
        assertTrue("clip_on" in BackupMore.CACHE_KEYS)
        assertTrue("clip_sec" in BackupMore.CACHE_KEYS)
        for (k in listOf("clip_local_login", "spotify_auth", "spotify_cfg", "spotify_cfg_corrupt")) assertFalse(k, k in BackupMore.CACHE_KEYS)
    }

    private val rockId = "0TnOYISbd1XYRBk9myaseg"

    @Test
    fun theSpotifyPartHoldsTheSwitchClientIdAndApprovedArtistsButNotTheChosenTablet() {
        val cfg = SpotifyConfig(
            enabled = true, clientId = "public-client", approved = listOf(SpotifyArtist(rockId, "Rock", "t")),
            deviceId = "DEVICE-OF-THIS-TABLET", deviceName = "Kitchen tablet",
        )
        val o = BackupMore.spotifyJson(cfg)
        assertTrue(o.getBoolean("on"))
        assertEquals("public-client", o.getString("cid"))
        assertEquals(1, o.getJSONArray("ok").length())
        assertFalse(o.has("dev"))
        assertFalse(o.has("devn"))
        assertFalse(o.toString().contains("DEVICE-OF-THIS-TABLET"))
    }

    @Test
    fun restoringSpotifyKeepsThisTabletsDeviceAndTakesTheRest() {
        val saved = SpotifyConfig(
            enabled = true, clientId = "c", approved = listOf(SpotifyArtist(rockId, "Rock")),
            deviceId = "OLD-TABLET", deviceName = "Old",
        )
        val here = SpotifyConfig(deviceId = "NEW-TABLET", deviceName = "New")
        val merged = BackupMore.spotifyMerged(here, BackupMore.spotifyJson(saved))
        assertTrue(merged.enabled)
        assertEquals("c", merged.clientId)
        assertEquals(listOf(rockId), merged.approved.map { it.id })
        assertEquals("NEW-TABLET", merged.deviceId)
        assertEquals("New", merged.deviceName)
    }

    @Test
    fun aSpotifyPartWithMissingFieldsLeavesThisTabletsValues() {
        val here = SpotifyConfig(
            enabled = true, clientId = "mine", approved = listOf(SpotifyArtist(rockId, "Rock")), deviceId = "D", deviceName = "N",
        )
        assertEquals(here, BackupMore.spotifyMerged(here, JSONObject()))
        assertEquals("mine", BackupMore.spotifyMerged(here, JSONObject().put("cid", "  ")).clientId)
    }
}
