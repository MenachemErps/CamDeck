package app.camdeck.spotify

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val ARTIST_ID = "0TnOYISbd1XYRBk9myaseg"
private const val OTHER_ARTIST_ID = "1vCWHaC5f2uS3yhpwWbIA6"

class SpotifyConfigTest {
    @Test
    fun configSurvivesAJsonRoundTrip() {
        val config = SpotifyConfig(
            enabled = true,
            clientId = "  0123456789abcdef0123456789abcdef  ",
            approved = listOf(SpotifyArtist(ARTIST_ID, "Artist", "cover")),
            deviceId = "device",
            deviceName = "Tablet",
        )

        val restored = SpotifyConfig.fromJson(config.toJson())

        assertEquals(config.copy(clientId = config.clientId.trim()), restored)
        assertEquals(config.clientId.trim(), config.toJson().optString("cid"))
    }

    @Test
    fun approvingAnExistingIdKeepsOnlyOneArtist() {
        val original = SpotifyArtist(ARTIST_ID, "Artist", "cover")
        val config = SpotifyConfig(approved = listOf(original))
            .withApproved(SpotifyArtist(ARTIST_ID, "Renamed", "new-cover"))

        assertEquals(listOf(original), config.approved)
    }

    @Test
    fun approvingAnInvalidIdChangesNothing() {
        val config = SpotifyConfig(approved = listOf(SpotifyArtist(ARTIST_ID, "Artist")))

        assertEquals(config, config.withApproved(SpotifyArtist("short", "Invalid")))
    }

    @Test
    fun approvedArtistsAreSortedByLowercaseName() {
        val config = SpotifyConfig(approved = listOf(SpotifyArtist(ARTIST_ID, "Zulu")))
            .withApproved(SpotifyArtist(OTHER_ARTIST_ID, "alpha"))

        assertEquals(listOf("alpha", "Zulu"), config.approved.map { it.name })
    }

    @Test
    fun withoutIdRemovesOnlyTheMatchingArtist() {
        val config = SpotifyConfig(
            approved = listOf(
                SpotifyArtist(ARTIST_ID, "Artist"),
                SpotifyArtist(OTHER_ARTIST_ID, "Other"),
            ),
        )

        assertEquals(
            listOf(SpotifyArtist(OTHER_ARTIST_ID, "Other")),
            config.withoutId(ARTIST_ID).approved,
        )
        assertEquals(config, config.withoutId("missing"))
    }

    @Test
    fun fromJsonDropsInvalidArtistsAndKeepsValidOnes() {
        val json = JSONObject(
            """{"on":true,"cid":" client ","ok":[
                {"i":"$ARTIST_ID","n":"Good","t":"cover"},
                {"i":"short","n":"Bad id"},
                {"i":null,"n":"Null id"},
                {"i":"$OTHER_ARTIST_ID","n":"  "},
                null
            ],"dev":"device","devn":"Tablet"}""",
        )

        val config = SpotifyConfig.fromJson(json)

        assertTrue(config.enabled)
        assertEquals("client", config.clientId)
        assertEquals(listOf(SpotifyArtist(ARTIST_ID, "Good", "cover")), config.approved)
        assertEquals("device", config.deviceId)
        assertEquals("Tablet", config.deviceName)
        assertFalse(config.approvedIds.contains("short"))
    }
}
