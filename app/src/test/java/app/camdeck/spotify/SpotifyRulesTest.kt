package app.camdeck.spotify

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val A_ID = "0TnOYISbd1XYRBk9myaseg"
private const val B_ID = "1vCWHaC5f2uS3yhpwWbIA6"
private const val C_ID = "3WrFJ7ztbogyGnTHbHJFl2"
private const val DEV = "DEV"
private const val IMAGES = """[{"url":"i1","width":640},{"url":"i2","width":300},{"url":"i3","width":64}]"""

class SpotifyRulesTest {
    private val approvedA = setOf(A_ID)

    // ---- Fixtures ----------------------------------------------------------------------------------------------------------

    /** A list of credited artists as JSON; a null id becomes a JSON null (a local file has none). */
    private fun artistsJson(vararg ids: String?): String =
        ids.joinToString(",", "[", "]") { if (it == null) """{"id":null,"name":"Local"}""" else """{"id":"$it","name":"Name"}""" }

    /** A track as the player reports it. For pickImage(..., 300) its album gives "x2". */
    private fun trackItem(
        type: String = "track",
        local: Boolean = false,
        artists: String = artistsJson(A_ID),
        albumArtists: String = artistsJson(A_ID),
    ): String =
        """{"type":"$type","id":"T1","name":"Song","duration_ms":200000,"is_local":$local,"artists":$artists,"album":{"id":"AL1","name":"Album","artists":$albumArtists,"images":[{"url":"x1","width":640,"height":640},{"url":"x2","width":300,"height":300},{"url":"x3","width":64,"height":64}]}}"""

    /** The whole answer of "GET /me/player". */
    private fun player(
        playing: Boolean = true,
        devId: String = DEV,
        devName: String = "Tablet",
        item: String = trackItem(),
    ): String =
        """{"device":{"id":"$devId","name":"$devName"},"is_playing":$playing,"shuffle_state":true,"repeat_state":"context","progress_ms":1000,"currently_playing_type":"track","item":$item}"""

    private fun judge(body: String, approved: Set<String> = approvedA, deviceId: String = DEV, deviceName: String = "Tablet") =
        SpotifyRules.judge(body, approved, deviceId, deviceName)

    private fun albumJson(id: String, name: String, artists: String = artistsJson(A_ID), images: String = IMAGES): String =
        """{"id":"$id","name":"$name","album_type":"album","artists":$artists,"images":$images,"total_tracks":10}"""

    private fun trackJson(
        id: String,
        name: String,
        disc: Int,
        no: Int,
        artists: String = artistsJson(A_ID),
        type: String = "track",
        local: Boolean = false,
        uri: String = "spotify:track:$id",
    ): String =
        """{"id":"$id","name":"$name","uri":"$uri","type":"$type","track_number":$no,"disc_number":$disc,"duration_ms":${no * 1000},"is_local":$local,"artists":$artists}"""

    private fun page(vararg items: String): String = """{"items":[${items.joinToString(",")}],"next":null}"""

    private fun playingNow(isPlaying: Boolean) = Playing("T1", "Song", "Artist", "Album", "x2", isPlaying, 1000L, 200_000L, false, "off")

    // ---- PKCE ---------------------------------------------------------------------------------------------------------------

    @Test fun pkceMatchesRfcVector() {
        // RFC 7636, appendix B.
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", SpotifyPkce.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
    }

    @Test fun verifierIs64CharsFromAllowedSet() {
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~".toSet()
        repeat(20) {
            val v = SpotifyPkce.newVerifier()
            assertEquals(64, v.length)
            assertTrue(v.all { c -> c in chars })
        }
        assertNotEquals(SpotifyPkce.newVerifier(), SpotifyPkce.newVerifier())
    }

    @Test fun challengeOfAnyVerifierIs43UrlSafeChars() {
        assertTrue(Regex("^[A-Za-z0-9_-]{43}$").matches(SpotifyPkce.challenge(SpotifyPkce.newVerifier())))
    }

    @Test fun stateIs32HexChars() {
        repeat(20) { assertTrue(Regex("^[0-9a-f]{32}$").matches(SpotifyPkce.newState())) }
        assertNotEquals(SpotifyPkce.newState(), SpotifyPkce.newState())
    }

    // ---- Ids and links ------------------------------------------------------------------------------------------------------

    @Test fun validIdsAreExactly22LettersAndDigits() {
        assertTrue(SpotifyRules.isValidId(A_ID))
        assertFalse(SpotifyRules.isValidId(null))
        assertFalse(SpotifyRules.isValidId(""))
        assertFalse(SpotifyRules.isValidId(A_ID.dropLast(1)))
        assertFalse(SpotifyRules.isValidId(A_ID + "x"))
        assertFalse(SpotifyRules.isValidId(A_ID.dropLast(1) + "-"))
    }

    @Test fun artistIdFromUriLinkAndBare() {
        assertEquals(A_ID, SpotifyRules.artistIdFrom("spotify:artist:$A_ID"))
        val link = "https" + "://" + "open." + "spotify." + "com" + "/artist/" + A_ID + "?si=abc"
        assertEquals(A_ID, SpotifyRules.artistIdFrom(link))
        val localized = "https" + "://" + "open." + "spotify." + "com" + "/intl-de/artist/" + A_ID
        assertEquals(A_ID, SpotifyRules.artistIdFrom(localized))
        assertEquals(A_ID, SpotifyRules.artistIdFrom(A_ID))
        assertEquals(A_ID, SpotifyRules.artistIdFrom("  spotify:artist:$A_ID \n"))
        assertNull(SpotifyRules.artistIdFrom("nonsense"))
        assertNull(SpotifyRules.artistIdFrom(""))
        assertNull(SpotifyRules.artistIdFrom("spotify:track:$A_ID"))
        assertNull(SpotifyRules.artistIdFrom("spotify:artist:short"))
        assertNull(SpotifyRules.artistIdFrom("open." + "spotify." + "com/album/" + A_ID))
    }

    @Test fun allowedNeedsEveryArtist() {
        assertTrue(SpotifyRules.allowed(listOf(A_ID), setOf(A_ID)))
        assertTrue(SpotifyRules.allowed(listOf(A_ID, C_ID), setOf(A_ID, C_ID)))
        assertFalse(SpotifyRules.allowed(listOf(A_ID, B_ID), setOf(A_ID)))
        assertFalse(SpotifyRules.allowed(emptyList(), setOf(A_ID)))
        assertFalse(SpotifyRules.allowed(listOf(A_ID, null), setOf(A_ID)))
        assertFalse(SpotifyRules.allowed(listOf("short"), setOf("short")))
        assertFalse(SpotifyRules.allowed(listOf(A_ID), emptySet()))
    }

    // ---- Sign-in -----------------------------------------------------------------------------------------------------------

    @Test fun encEncodesSpacesAsPercent20AndKeepsARealPlusSafe() {
        assertEquals("a%20b%2Bc%2Fd", SpotifyRules.enc("a b+c/d"))
        assertEquals("%C3%A9", SpotifyRules.enc("\u00E9"))
        assertEquals("camdeck-spotify%3A%2F%2Fcallback", SpotifyRules.enc(SpotifyHosts.REDIRECT))
    }

    @Test fun authorizeUrlHasEverythingEncoded() {
        val url = SpotifyRules.authorizeUrl("CID", "abc-DEF_123", "st4te")
        assertTrue(url.startsWith(SpotifyHosts.ACCOUNTS + "/authorize?"))
        assertTrue(url.contains("client_id=CID"))
        assertTrue(url.contains("response_type=code"))
        assertTrue(url.contains("redirect_uri=camdeck-spotify%3A%2F%2Fcallback"))
        assertTrue(url.contains("code_challenge_method=S256"))
        assertTrue(url.contains("code_challenge=abc-DEF_123"))
        assertTrue(url.contains("state=st4te"))
        assertTrue(url.contains("scope=user-read-playback-state%20user-modify-playback-state%20user-read-currently-playing"))
        assertFalse(url.contains(" "))
        assertFalse(url.contains("+"))
    }

    @Test fun parseTokensWithARefreshToken() {
        val t = SpotifyRules.parseTokens("""{"access_token":"AT","token_type":"Bearer","expires_in":3600,"refresh_token":"RT","scope":"x"}""")
        assertEquals(Tokens("AT", "RT", 3600), t)
    }

    @Test fun parseTokensWithoutARefreshToken() {
        assertEquals(Tokens("AT", null, 1800), SpotifyRules.parseTokens("""{"access_token":"AT","expires_in":1800}"""))
    }

    @Test fun parseTokensWithAJsonNullRefreshToken() {
        assertEquals(Tokens("AT", null, 3600), SpotifyRules.parseTokens("""{"access_token":"AT","refresh_token":null}"""))
        assertEquals(Tokens("AT", null, 3600), SpotifyRules.parseTokens("""{"access_token":"AT","refresh_token":""}"""))
    }

    @Test fun parseTokensRefusesGarbageAndMissingAccessTokens() {
        assertNull(SpotifyRules.parseTokens("oops"))
        assertNull(SpotifyRules.parseTokens(""))
        assertNull(SpotifyRules.parseTokens("""{"refresh_token":"RT"}"""))
        assertNull(SpotifyRules.parseTokens("""{"access_token":""}"""))
        assertNull(SpotifyRules.parseTokens("""{"access_token":"  "}"""))
        assertNull(SpotifyRules.parseTokens("""{"access_token":null}"""))
    }

    // ---- judge: the gate ---------------------------------------------------------------------------------------------------

    @Test fun judgeEmptyBodyIsIdle() {
        for (body in listOf("", "   ", "\n")) {
            val d = judge(body)
            assertEquals(Verdict.IDLE, d.verdict)
            assertFalse(d.mustPause)
            assertNull(d.playing)
        }
    }

    @Test fun judgeLeavesAnotherDeviceAlone() {
        val phone = player(devId = "PHONE", devName = "Phone")
        assertEquals(Decision(Verdict.OTHER_DEVICE), judge(phone))
        // Even something not approved on someone else's device is never paused.
        val phoneWithUnapproved = player(devId = "PHONE", devName = "Phone", item = trackItem(artists = artistsJson(B_ID)))
        assertEquals(Decision(Verdict.OTHER_DEVICE), judge(phoneWithUnapproved))
        // No device object at all, or a JSON null one, is not the tablet either.
        assertEquals(Verdict.OTHER_DEVICE, judge("""{"is_playing":true,"item":${trackItem()}}""").verdict)
        assertEquals(Verdict.OTHER_DEVICE, judge("""{"device":null,"is_playing":true,"item":${trackItem()}}""").verdict)
    }

    @Test fun judgeFindsTheTabletByIdOrByName() {
        assertEquals(Verdict.ALLOWED, judge(player(devId = DEV, devName = "Other name"), deviceId = DEV, deviceName = "").verdict)
        assertEquals(Verdict.ALLOWED, judge(player(devId = "OLD", devName = "Tablet"), deviceId = DEV, deviceName = "Tablet").verdict)
        assertEquals(Verdict.OTHER_DEVICE, judge(player(devId = "OLD", devName = "Other"), deviceId = DEV, deviceName = "Tablet").verdict)
        // With no device chosen at all, nothing counts as the tablet.
        assertEquals(Verdict.OTHER_DEVICE, judge(player(), deviceId = "", deviceName = "").verdict)
    }

    @Test fun judgeAllowsAnApprovedTrackThatIsPlaying() {
        val d = judge(player())
        assertEquals(Verdict.ALLOWED, d.verdict)
        assertFalse(d.mustPause)
        assertEquals(Playing("T1", "Song", "Name", "Album", "x2", true, 1000L, 200_000L, true, "context"), d.playing)
    }

    @Test fun judgeAllowsAnApprovedTrackThatIsPaused() {
        val d = judge(player(playing = false))
        assertEquals(Verdict.ALLOWED, d.verdict)
        assertFalse(d.mustPause)
        assertEquals(false, d.playing?.isPlaying)
        assertEquals("Song", d.playing?.title)
    }

    @Test fun judgeJoinsTheArtistNamesOfAnApprovedTrack() {
        val artists = """[{"id":"$A_ID","name":"First"},{"id":"$C_ID","name":"Second"}]"""
        val d = judge(player(item = trackItem(artists = artists, albumArtists = artists)), approved = setOf(A_ID, C_ID))
        assertEquals(Verdict.ALLOWED, d.verdict)
        assertEquals("First, Second", d.playing?.artists)
    }

    @Test fun judgeBlocksWhenOneArtistIsNotApproved() {
        val two = trackItem(artists = artistsJson(A_ID, B_ID))
        val playing = judge(player(playing = true, item = two))
        assertEquals(Verdict.BLOCKED, playing.verdict)
        assertTrue(playing.mustPause)
        assertNull(playing.playing)
        val paused = judge(player(playing = false, item = two))
        assertEquals(Verdict.BLOCKED, paused.verdict)
        assertFalse(paused.mustPause)
        assertNull(paused.playing)
    }

    @Test fun judgeBlocksWhenTheAlbumArtistIsNotApproved() {
        val d = judge(player(item = trackItem(albumArtists = artistsJson(B_ID))))
        assertEquals(Verdict.BLOCKED, d.verdict)
        assertTrue(d.mustPause)
        assertNull(d.playing)
    }

    @Test fun judgeBlocksWhenTheAlbumIsMissing() {
        val noAlbum = """{"type":"track","id":"T1","name":"Song","duration_ms":1,"is_local":false,"artists":${artistsJson(A_ID)}}"""
        val d = judge(player(item = noAlbum))
        assertEquals(Verdict.BLOCKED, d.verdict)
        assertTrue(d.mustPause)
    }

    @Test fun judgeBlocksAnEpisode() {
        val d = judge(player(item = trackItem(type = "episode")))
        assertEquals(Verdict.BLOCKED, d.verdict)
        assertTrue(d.mustPause)
        assertNull(d.playing)
    }

    @Test fun judgeBlocksALocalFile() {
        val d = judge(player(item = trackItem(local = true)))
        assertEquals(Verdict.BLOCKED, d.verdict)
        assertTrue(d.mustPause)
        assertNull(d.playing)
    }

    @Test fun judgeBlocksAnArtistIdThatIsTooShort() {
        val d = judge(player(item = trackItem(artists = artistsJson("short"))), approved = setOf("short"))
        assertEquals(Verdict.BLOCKED, d.verdict)
        assertTrue(d.mustPause)
    }

    @Test fun judgeBlocksATrackWithNoArtists() {
        val d = judge(player(item = trackItem(artists = "[]")))
        assertEquals(Verdict.BLOCKED, d.verdict)
        assertTrue(d.mustPause)
    }

    @Test fun judgeBlocksAnItemMissingWhilePlaying() {
        val d = judge(player(playing = true, item = "null"))
        assertEquals(Verdict.BLOCKED, d.verdict)
        assertTrue(d.mustPause)
        assertNull(d.playing)
    }

    @Test fun judgeIsIdleWhenTheItemIsMissingWhilePaused() {
        val d = judge(player(playing = false, item = "null"))
        assertEquals(Verdict.IDLE, d.verdict)
        assertFalse(d.mustPause)
    }

    @Test fun judgeBlocksAnArtistWithAJsonNullIdWithoutAnException() {
        val d = judge(player(item = trackItem(artists = artistsJson(A_ID, null))))
        assertEquals(Verdict.BLOCKED, d.verdict)
        assertTrue(d.mustPause)
        val onlyLocal = judge(player(item = trackItem(artists = artistsJson(null))), approved = setOf("null"))
        assertEquals(Verdict.BLOCKED, onlyLocal.verdict)
    }

    @Test fun judgeBlocksAndPausesWhenTheAnswerIsNotJson() {
        for (body in listOf("not json", """{"device":""", "[]")) {
            val d = judge(body)
            assertEquals(Verdict.BLOCKED, d.verdict)
            assertTrue(d.mustPause)
            assertNull(d.playing)
        }
    }

    @Test fun judgeBlocksEverythingWhenNothingIsApproved() {
        val d = judge(player(), approved = emptySet())
        assertEquals(Verdict.BLOCKED, d.verdict)
        assertTrue(d.mustPause)
    }

    // ---- Parsing the library -----------------------------------------------------------------------------------------------

    @Test fun parseArtistReadsIdNameAndThumbnail() {
        val body = """{"id":"$A_ID","name":"Artist","images":[{"url":"s","width":640},{"url":"m","width":160},{"url":"t","width":64}]}"""
        assertEquals(ArtistRow(A_ID, "Artist", "m"), SpotifyRules.parseArtist(body))
    }

    @Test fun parseArtistRefusesABadIdABlankNameAndGarbage() {
        assertNull(SpotifyRules.parseArtist("""{"id":"short","name":"Artist"}"""))
        assertNull(SpotifyRules.parseArtist("""{"id":null,"name":"Artist"}"""))
        assertNull(SpotifyRules.parseArtist("""{"id":"$A_ID","name":" "}"""))
        assertNull(SpotifyRules.parseArtist("""{"id":"$A_ID"}"""))
        assertNull(SpotifyRules.parseArtist("garbage"))
    }

    @Test fun searchParsesTheValidArtistsAndSkipsTheRest() {
        val body = """{"artists":{"items":[{"id":"$A_ID","name":"One","images":[]},null,{"id":"bad","name":"Two"},{"id":"$B_ID","name":"Three","images":[{"url":"p","width":64}]}]}}"""
        assertEquals(listOf(ArtistRow(A_ID, "One", ""), ArtistRow(B_ID, "Three", "p")), SpotifyRules.parseArtistSearch(body))
        assertTrue(SpotifyRules.parseArtistSearch("garbage").isEmpty())
        assertTrue(SpotifyRules.parseArtistSearch("""{"tracks":{}}""").isEmpty())
    }

    @Test fun searchParsesUpToTenArtists() {
        val ids = listOf(
            "0TnOYISbd1XYRBk9myaseg", "1vCWHaC5f2uS3yhpwWbIA6", "3WrFJ7ztbogyGnTHbHJFl2", "5ht7ItJgpBH7W6vJ5BqpPr", "2noRn2Aes5aoNVsU6iWThc",
            "6QaVfG1pHYl1z15ZxkvVDW", "7dGJo4pcD2V6oG8kP0tJRR", "4q3ewBCX7sLwd24euuV69X", "06HL4z0CvFAxyc27GXpf02", "1Xyo4u8uXC1ZmMpatF05PJ",
        )
        val items = ids.mapIndexed { i, id -> """{"id":"$id","name":"Artist $i","images":[]}""" }.joinToString(",")
        val rows = SpotifyRules.parseArtistSearch("""{"artists":{"items":[$items]}}""")
        assertEquals(10, rows.size)
        assertEquals(ids, rows.map { it.id })
    }

    @Test fun parseAlbumsDropsUnapprovedAndDuplicates() {
        val body = page(
            albumJson("AL1", "First"),
            albumJson("AL2", "FIRST "),
            albumJson("AL3", "Guest Album", artists = artistsJson(A_ID, B_ID)),
            albumJson("AL4", "Second", images = "[]"),
            "null",
            """{"name":"No id","artists":${artistsJson(A_ID)}}""",
            albumJson("AL5", ""),
            albumJson("AL6", "No artists", artists = "[]"),
            albumJson("AL7", "Null id", artists = artistsJson(null)),
        )
        assertEquals(listOf(AlbumRow("AL1", "First", "i2"), AlbumRow("AL4", "Second", "")), SpotifyRules.parseAlbums(body, approvedA))
        // With the guest approved too, the guest album appears and the duplicate name is still dropped.
        assertEquals(listOf("First", "Guest Album", "Second"), SpotifyRules.parseAlbums(body, setOf(A_ID, B_ID)).map { it.name })
        // Nothing approved, nothing listed.
        assertTrue(SpotifyRules.parseAlbums(body, emptySet()).isEmpty())
        assertTrue(SpotifyRules.parseAlbums("garbage", approvedA).isEmpty())
    }

    @Test fun anAlbumThatIsNotApprovedDoesNotUseUpItsName() {
        val body = page(albumJson("AL1", "Same", artists = artistsJson(B_ID)), albumJson("AL2", "same"))
        assertEquals(listOf(AlbumRow("AL2", "same", "i2")), SpotifyRules.parseAlbums(body, approvedA))
    }

    @Test fun parseTracksDropsGuestAndSorts() {
        val body = page(
            trackJson("T2", "Two", disc = 1, no = 2),
            trackJson("T4", "Disc2One", disc = 2, no = 1),
            trackJson("T1", "One", disc = 1, no = 1),
            trackJson("T3", "Guest", disc = 1, no = 3, artists = artistsJson(A_ID, B_ID)),
            trackJson("T5", "Local", disc = 1, no = 4, local = true),
            trackJson("T6", "Episode", disc = 1, no = 5, type = "episode"),
            trackJson("T7", "NoUri", disc = 1, no = 6, uri = ""),
            "null",
            trackJson("T8", "Wrong address", disc = 1, no = 7, uri = "spotify:episode:T8"),
            trackJson("T9", "No artists", disc = 1, no = 8, artists = "[]"),
        )
        val expected = listOf(
            TrackRow("T1", "One", "spotify:track:T1", 1, 1, 1000L),
            TrackRow("T2", "Two", "spotify:track:T2", 2, 1, 2000L),
            TrackRow("T4", "Disc2One", "spotify:track:T4", 1, 2, 1000L),
        )
        assertEquals(expected, SpotifyRules.parseTracks(body, approvedA))
        // With the guest approved, the guest song joins its place in the order.
        assertEquals(listOf("One", "Two", "Guest", "Disc2One"), SpotifyRules.parseTracks(body, setOf(A_ID, B_ID)).map { it.name })
        assertTrue(SpotifyRules.parseTracks(body, emptySet()).isEmpty())
        assertTrue(SpotifyRules.parseTracks("garbage", approvedA).isEmpty())
    }

    @Test fun hasNextIsFalseForJsonNullMissingOrGarbage() {
        assertFalse(SpotifyRules.hasNext("""{"items":[],"next":null}"""))
        assertFalse(SpotifyRules.hasNext("""{"items":[]}"""))
        assertFalse(SpotifyRules.hasNext("garbage"))
        assertFalse(SpotifyRules.hasNext(""))
        assertTrue(SpotifyRules.hasNext("""{"items":[],"next":"page2"}"""))
    }

    @Test fun pickImageTakesTheSmallestThatIsBigEnoughElseTheLargest() {
        assertEquals("", SpotifyRules.pickImage(null, 300))
        assertEquals("", SpotifyRules.pickImage(JSONArray("[]"), 300))
        assertEquals("x2", SpotifyRules.pickImage(JSONArray("""[{"url":"x1","width":640},{"url":"x2","width":300},{"url":"x3","width":64}]"""), 300))
        // Order doesn't matter.
        assertEquals("x2", SpotifyRules.pickImage(JSONArray("""[{"url":"x3","width":64},{"url":"x1","width":640},{"url":"x2","width":300}]"""), 300))
        // Nothing big enough: the largest one.
        assertEquals("b", SpotifyRules.pickImage(JSONArray("""[{"url":"a","width":64},{"url":"b","width":160}]"""), 300))
        // An image without a url is ignored, one without a width counts as 0 wide, the first of two equal ones wins.
        assertEquals("p", SpotifyRules.pickImage(JSONArray("""[{"width":300},{"url":"p"},{"url":"q"}]"""), 300))
        assertEquals("", SpotifyRules.pickImage(JSONArray("""[{"width":300}]"""), 300))
    }

    // ---- Timing helpers (section 11.8) -------------------------------------------------------------------------------------

    @Test fun isFreshNeedsMoreThanTheSkewLeft() {
        assertTrue(SpotifyRules.isFresh(expiresAtMs = 100_000L, nowMs = 39_999L))
        assertFalse(SpotifyRules.isFresh(expiresAtMs = 100_000L, nowMs = 40_000L))
        assertFalse(SpotifyRules.isFresh(expiresAtMs = 100_000L, nowMs = 100_000L))
        assertFalse(SpotifyRules.isFresh(expiresAtMs = 100_000L, nowMs = 200_000L))
        assertTrue(SpotifyRules.isFresh(expiresAtMs = 100_000L, nowMs = 90_000L, skewMs = 5_000L))
        assertFalse(SpotifyRules.isFresh(expiresAtMs = 100_000L, nowMs = 96_000L, skewMs = 5_000L))
    }

    @Test fun shouldRefreshAheadBelowFiveMinutesLeft() {
        assertFalse(SpotifyRules.shouldRefreshAhead(expiresAtMs = 1_000_000L, nowMs = 0L))
        assertFalse(SpotifyRules.shouldRefreshAhead(expiresAtMs = 1_000_000L, nowMs = 700_000L))
        assertTrue(SpotifyRules.shouldRefreshAhead(expiresAtMs = 1_000_000L, nowMs = 700_001L))
        assertTrue(SpotifyRules.shouldRefreshAhead(expiresAtMs = 1_000_000L, nowMs = 1_100_000L))
    }

    @Test fun nextPollDelayIsQuickAfterACommandAndNeverOver2Seconds() {
        val table = listOf(
            -5L to 350L, 0L to 350L, 1_499L to 350L,
            1_500L to 700L, 3_999L to 700L,
            4_000L to 2_000L, 100_000L to 2_000L, Long.MAX_VALUE to 2_000L,
        )
        for ((since, expected) in table) assertEquals("since $since", expected, SpotifyRules.nextPollDelayMs(since))
    }

    @Test fun backoffDoublesFrom2SecondsAndStopsAt30() {
        val table = listOf(
            -3 to 0L, 0 to 0L, 1 to 2_000L, 2 to 4_000L, 3 to 8_000L, 4 to 16_000L, 5 to 30_000L, 10 to 30_000L, Int.MAX_VALUE to 30_000L,
        )
        for ((failures, expected) in table) assertEquals("failures $failures", expected, SpotifyRules.backoffMs(failures))
    }

    @Test fun interpolateProgressAdvancesOnlyWhilePlayingAndStopsAtTheEnd() {
        // Playing: 10 s read at 1 s, now 3.5 s on the same clock, so 2.5 s have passed.
        assertEquals(12_500L, SpotifyRules.interpolateProgress(10_000L, 1_000L, 3_500L, 200_000L, true))
        // Paused: the progress as read.
        assertEquals(10_000L, SpotifyRules.interpolateProgress(10_000L, 1_000L, 3_500L, 200_000L, false))
        // Past the end of the song: the end.
        assertEquals(200_000L, SpotifyRules.interpolateProgress(199_000L, 0L, 5_000L, 200_000L, true))
        // A clock that went backwards counts as no time passed.
        assertEquals(10_000L, SpotifyRules.interpolateProgress(10_000L, 5_000L, 4_000L, 200_000L, true))
        // Never negative.
        assertEquals(0L, SpotifyRules.interpolateProgress(-5L, 0L, 0L, 200_000L, false))
        assertEquals(0L, SpotifyRules.interpolateProgress(-5L, 0L, 0L, 200_000L, true))
        // An unknown length (0) isn't a cap.
        assertEquals(1_500L, SpotifyRules.interpolateProgress(1_000L, 0L, 500L, 0L, true))
    }

    @Test fun isStaleWhenACommandOverlappedTheAnswer() {
        assertFalse(SpotifyRules.isStale(epochBefore = 1, epochAfter = 1, commandsInFlight = 0))
        assertTrue(SpotifyRules.isStale(epochBefore = 1, epochAfter = 2, commandsInFlight = 0))
        assertTrue(SpotifyRules.isStale(epochBefore = 1, epochAfter = 1, commandsInFlight = 1))
        assertTrue(SpotifyRules.isStale(epochBefore = 1, epochAfter = 2, commandsInFlight = 1))
        assertTrue(SpotifyRules.isStale(epochBefore = 3, epochAfter = 5, commandsInFlight = 0))
    }

    // ---- actionFor (Phase 5's one decision about pausing) -------------------------------------------------------------------

    @Test fun actionForTests() {
        // Something not approved is playing: always pause, locked or not.
        assertEquals(Action.PAUSE, SpotifyRules.actionFor(Decision(Verdict.BLOCKED, null, true), locked = false))
        assertEquals(Action.PAUSE, SpotifyRules.actionFor(Decision(Verdict.BLOCKED, null, true), locked = true))
        // Something not approved is already paused: nothing to do.
        assertEquals(Action.NONE, SpotifyRules.actionFor(Decision(Verdict.BLOCKED, null, false), locked = false))
        // An approved song plays: leave it alone, unless Shabbos / Yom Tov is on.
        assertEquals(Action.NONE, SpotifyRules.actionFor(Decision(Verdict.ALLOWED, playingNow(true)), locked = false))
        assertEquals(Action.PAUSE, SpotifyRules.actionFor(Decision(Verdict.ALLOWED, playingNow(true)), locked = true))
        // An approved song that is paused stays paused, locked or not.
        assertEquals(Action.NONE, SpotifyRules.actionFor(Decision(Verdict.ALLOWED, playingNow(false)), locked = true))
        // Nothing playing, or someone else's device: nothing to do, locked or not.
        assertEquals(Action.NONE, SpotifyRules.actionFor(Decision(Verdict.IDLE), locked = true))
        assertEquals(Action.NONE, SpotifyRules.actionFor(Decision(Verdict.OTHER_DEVICE), locked = true))
        assertEquals(Action.NONE, SpotifyRules.actionFor(Decision(Verdict.IDLE), locked = false))
    }

    @Test fun pendingWaitsForTheRequestedTrackAndTimesOutAtEightSeconds() {
        val same = Decision(Verdict.ALLOWED, playingNow(true))
        val paused = Decision(Verdict.ALLOWED, playingNow(false))
        val other = Decision(Verdict.ALLOWED, playingNow(true).copy(trackId = "T2"))
        val blocked = Decision(Verdict.BLOCKED, mustPause = true)
        val cases = listOf(
            Triple(1_500L, other, PendingResult.WAIT),
            Triple(7_999L, paused, PendingResult.WAIT),
            Triple(7_999L, null, PendingResult.WAIT),
            Triple(7_999L, Decision(Verdict.OTHER_DEVICE), PendingResult.WAIT),
            Triple(2_000L, same, PendingResult.STARTED),
            Triple(2_000L, blocked, PendingResult.BLOCKED),
            Triple(8_000L, null, PendingResult.TIMED_OUT),
            Triple(8_001L, other, PendingResult.TIMED_OUT),
        )
        for ((elapsed, decision, expected) in cases) {
            assertEquals(expected, SpotifyRules.pendingResult("T1", 100L, 100L + elapsed, decision))
        }
    }

    @Test fun queueRowsMustHaveMatchingValidIdsAndDistinctTrackUris() {
        val first = TrackRow(A_ID, "First", "spotify:track:" + A_ID, 1, 1, 1000L)
        val second = TrackRow(B_ID, "Second", "spotify:track:" + B_ID, 2, 1, 1000L)
        val cases = listOf(
            listOf(first, second) to true,
            emptyList<TrackRow>() to false,
            listOf(first, first) to false,
            listOf(first.copy(uri = second.uri)) to false,
            listOf(first.copy(uri = "spotify:episode:" + A_ID)) to false,
            listOf(first.copy(id = "bad", uri = "spotify:track:bad")) to false,
        )
        for ((rows, expected) in cases) assertEquals(expected, SpotifyRules.areLibraryRows(rows))
    }

    @Test fun aResolvedDeviceIdExcludesAnotherDeviceWithTheSameName() {
        val decision = judge(player(devId = "another", devName = "Tablet"), deviceId = DEV, deviceName = "")
        assertEquals(Verdict.OTHER_DEVICE, decision.verdict)
        assertEquals(Action.NONE, SpotifyRules.actionFor(decision, locked = true))
    }

    @Test fun aDeviceNameMustResolveUnambiguouslyBeforeItCanBeSaved() {
        val devices = listOf("tablet" to "Tablet", "phone" to "Phone")
        assertEquals("tablet", SpotifyRules.uniqueDeviceId(devices, "Tablet"))
        assertEquals("tablet", SpotifyRules.uniqueDeviceId(devices + devices.first(), "Tablet"))
        assertNull(SpotifyRules.uniqueDeviceId(devices + ("second" to "Tablet"), "Tablet"))
        assertNull(SpotifyRules.uniqueDeviceId(devices, "Unknown"))
        assertNull(SpotifyRules.uniqueDeviceId(devices, ""))
    }

    // ---- The tablet's Spotify registered again with a new id ----------------------------------------------------------------------

    private fun playerOn(id: String, name: String) = """{"is_playing":true,"device":{"id":"$id","name":"$name"}}"""

    @Test fun aNewIdOnTheSavedNameIsReportedButStillJudgedAsAnotherDevice() {
        val body = playerOn("NEW", "Tablet")
        assertEquals("NEW", SpotifyRules.renamedDeviceId(body, "OLD", "Tablet"))
        // The gate itself never trusts a name alone: the verdict is unchanged.
        assertEquals(Verdict.OTHER_DEVICE, SpotifyRules.judge(body, approvedA, "OLD", "").verdict)
    }

    @Test fun noRenamedDeviceWhenTheIdMatchesTheNameDiffersOrSomethingIsMissing() {
        assertNull(SpotifyRules.renamedDeviceId(playerOn("OLD", "Tablet"), "OLD", "Tablet"))
        assertNull(SpotifyRules.renamedDeviceId(playerOn("NEW", "Someone's phone"), "OLD", "Tablet"))
        assertNull(SpotifyRules.renamedDeviceId(playerOn("NEW", "Tablet"), "", "Tablet"))
        assertNull(SpotifyRules.renamedDeviceId(playerOn("NEW", "Tablet"), "OLD", ""))
        assertNull(SpotifyRules.renamedDeviceId(playerOn("", "Tablet"), "OLD", "Tablet"))
        assertNull(SpotifyRules.renamedDeviceId("", "OLD", "Tablet"))
        assertNull(SpotifyRules.renamedDeviceId("not json", "OLD", "Tablet"))
        assertNull(SpotifyRules.renamedDeviceId("""{"is_playing":true}""", "OLD", "Tablet"))
        assertNull(SpotifyRules.renamedDeviceId("""{"device":{"id":null,"name":"Tablet"}}""", "OLD", "Tablet"))
    }

    @Test fun playBodyWindowsAroundASongPastNumberOneHundred() {
        val uris = (1..250).map { trackUri(it) }
        val (sent, position) = readPlayBody(SpotifyRules.playBody(uris, 149))
        assertEquals(100, sent.size)
        assertEquals(trackUri(150), sent[position])
    }

    // ---- Phase 4: the API client's decisions ------------------------------------------------------------------------------------

    /** A valid 22-character track address; [n] makes it different from the others. */
    private fun trackUri(n: Int): String = "spotify:track:" + "t" + n.toString().padStart(21, '0')

    @Test fun isTrackUriAcceptsOnlyATrackAddressWithAValidId() {
        assertTrue(SpotifyRules.isTrackUri("spotify:track:" + A_ID))
        assertFalse(SpotifyRules.isTrackUri(null))
        assertFalse(SpotifyRules.isTrackUri(""))
        assertFalse(SpotifyRules.isTrackUri("spotify:episode:" + A_ID))
        assertFalse(SpotifyRules.isTrackUri("spotify:artist:" + A_ID))
        assertFalse(SpotifyRules.isTrackUri("spotify:local:Artist::Album::Song::200"))
        assertFalse(SpotifyRules.isTrackUri("spotify:track:short"))
        assertFalse(SpotifyRules.isTrackUri("spotify:track:" + A_ID + "x"))
        assertFalse(SpotifyRules.isTrackUri("xspotify:track:" + A_ID))
        assertFalse(SpotifyRules.isTrackUri("spotify:track:" + A_ID + "\n"))
    }

    @Test fun withQueryLeavesOutBlankValuesAndEncodesTheRest() {
        assertEquals("/me/player/pause", SpotifyRules.withQuery("/me/player/pause", emptyList()))
        assertEquals("/me/player/pause", SpotifyRules.withQuery("/me/player/pause", listOf("device_id" to "")))
        assertEquals("/me/player/pause", SpotifyRules.withQuery("/me/player/pause", listOf("device_id" to "   ")))
        assertEquals("/me/player/pause?device_id=abc", SpotifyRules.withQuery("/me/player/pause", listOf("device_id" to "abc")))
        assertEquals(
            "/me/player/shuffle?state=true&device_id=a%20b%26c",
            SpotifyRules.withQuery("/me/player/shuffle", listOf("state" to "true", "device_id" to "a b&c")),
        )
        assertEquals(
            "/me/player/shuffle?state=false",
            SpotifyRules.withQuery("/me/player/shuffle", listOf("state" to "false", "device_id" to "")),
        )
        assertEquals("/search?q=Caf%C3%A9&limit=10", SpotifyRules.withQuery("/search", listOf("q" to "Café", "limit" to "10")))
    }

    /** Reads a play body back as (the addresses, the position). */
    private fun readPlayBody(body: String?): Pair<List<String>, Int> {
        val o = org.json.JSONObject(body ?: error("no body"))
        val arr = o.getJSONArray("uris")
        return (0 until arr.length()).map { arr.getString(it) } to o.getJSONObject("offset").getInt("position")
    }

    @Test fun playBodyKeepsTheListAndThePosition() {
        val uris = listOf(trackUri(1), trackUri(2), trackUri(3))
        assertEquals(uris to 0, readPlayBody(SpotifyRules.playBody(uris, 0)))
        assertEquals(uris to 2, readPlayBody(SpotifyRules.playBody(uris, 2)))
    }

    @Test fun playBodyPutsAPositionOutsideTheListAtTheNearestEnd() {
        val uris = listOf(trackUri(1), trackUri(2), trackUri(3))
        assertEquals(uris to 2, readPlayBody(SpotifyRules.playBody(uris, 99)))
        assertEquals(uris to 0, readPlayBody(SpotifyRules.playBody(uris, -4)))
    }

    @Test fun playBodyNeverSendsAnythingButATrackAndKeepsThePositionOnTheSameSong() {
        val episode = "spotify:episode:" + A_ID
        val uris = listOf(episode, trackUri(1), "spotify:local:a::b::c::1", trackUri(2), trackUri(3))
        // Position 3 is trackUri(2); with the two refused entries gone it is song number 1 of 3.
        assertEquals(listOf(trackUri(1), trackUri(2), trackUri(3)) to 1, readPlayBody(SpotifyRules.playBody(uris, 3)))
        // Position 0 is the refused episode: playing starts at the first good song after it.
        assertEquals(listOf(trackUri(1), trackUri(2), trackUri(3)) to 0, readPlayBody(SpotifyRules.playBody(uris, 0)))
    }

    @Test fun playBodyIsNullWhenNoValidTrackIsLeft() {
        assertNull(SpotifyRules.playBody(emptyList(), 0))
        assertNull(SpotifyRules.playBody(listOf("spotify:episode:" + A_ID, "garbage"), 0))
    }

    @Test fun playBodyCutsALongListToAWindowAroundTheChosenSong() {
        val uris = (0 until 250).map { trackUri(it) }
        // Near the start: the first 100 songs, position unchanged.
        val start = readPlayBody(SpotifyRules.playBody(uris, 5))
        assertEquals(uris.subList(0, 100), start.first)
        assertEquals(5, start.second)
        // In the middle: the window starts 10 songs before the chosen one.
        val middle = readPlayBody(SpotifyRules.playBody(uris, 120))
        assertEquals(uris.subList(110, 210), middle.first)
        assertEquals(10, middle.second)
        assertEquals(uris[120], middle.first[middle.second])
        // At the end: the last 100 songs, and the chosen song is still the right one.
        val end = readPlayBody(SpotifyRules.playBody(uris, 249))
        assertEquals(uris.subList(150, 250), end.first)
        assertEquals(99, end.second)
        assertEquals(uris[249], end.first[end.second])
    }

    @Test fun parseDevicesListsTheDevicesThatHaveAnIdAndAName() {
        val body = """{"devices":[
            {"id":"d1","name":"Tablet","is_active":true,"type":"Tablet"},
            {"id":null,"name":"Restricted","is_active":false},
            {"id":"d3","name":"","is_active":false},
            {"name":"No id"},
            {"id":"d5","name":"Phone"}]}"""
        assertEquals(listOf("d1" to "Tablet", "d5" to "Phone"), SpotifyRules.parseDevices(body))
    }

    @Test fun parseDevicesGivesNothingForBadOrEmptyAnswers() {
        assertEquals(emptyList<Pair<String, String>>(), SpotifyRules.parseDevices(""))
        assertEquals(emptyList<Pair<String, String>>(), SpotifyRules.parseDevices("not json"))
        assertEquals(emptyList<Pair<String, String>>(), SpotifyRules.parseDevices("{}"))
        assertEquals(emptyList<Pair<String, String>>(), SpotifyRules.parseDevices("""{"devices":[]}"""))
        assertEquals(emptyList<Pair<String, String>>(), SpotifyRules.parseDevices("""{"devices":["x",1,null]}"""))
    }

    @Test fun rateLimitWaitIsAtLeastASecondAndNeverMoreThanThirty() {
        assertEquals(1_000L, SpotifyRules.rateLimitWaitMs(0))
        assertEquals(1_000L, SpotifyRules.rateLimitWaitMs(-5))
        assertEquals(1_000L, SpotifyRules.rateLimitWaitMs(1))
        assertEquals(3_000L, SpotifyRules.rateLimitWaitMs(3))
        assertEquals(30_000L, SpotifyRules.rateLimitWaitMs(30))
        assertNull(SpotifyRules.rateLimitWaitMs(31))
        assertNull(SpotifyRules.rateLimitWaitMs(3_600))
    }

    @Test fun copyIsOldAfterTwentyFourHoursOrWhenDatedInTheFuture() {
        val day = 24L * 60L * 60L * 1000L
        assertFalse(SpotifyRules.copyIsOld(fetchedAtMs = 1_000L, nowMs = 1_000L))
        assertFalse(SpotifyRules.copyIsOld(fetchedAtMs = 1_000L, nowMs = 1_000L + day))
        assertTrue(SpotifyRules.copyIsOld(fetchedAtMs = 1_000L, nowMs = 1_001L + day))
        assertTrue(SpotifyRules.copyIsOld(fetchedAtMs = 5_000L, nowMs = 4_999L))
        assertTrue(SpotifyRules.copyIsOld(fetchedAtMs = 0L, nowMs = 1_700_000_000_000L))
    }

    @Test fun mergeAlbumsKeepsTheFirstOfAnIdOrNameAcrossPages() {
        val page1 = listOf(AlbumRow(A_ID, "First", "a"), AlbumRow(B_ID, "Second", "b"))
        val page2 = listOf(AlbumRow(A_ID, "Other name, same id", "x"), AlbumRow(C_ID, " second ", "y"), AlbumRow("4aBcDeFgHiJkLmNoPqRsTu", "Third", "z"))
        assertEquals(
            listOf(AlbumRow(A_ID, "First", "a"), AlbumRow(B_ID, "Second", "b"), AlbumRow("4aBcDeFgHiJkLmNoPqRsTu", "Third", "z")),
            SpotifyRules.mergeAlbums(listOf(page1, page2)),
        )
        assertEquals(emptyList<AlbumRow>(), SpotifyRules.mergeAlbums(emptyList()))
        assertEquals(emptyList<AlbumRow>(), SpotifyRules.mergeAlbums(listOf(emptyList(), emptyList())))
    }

    @Test fun nextPageOffsetStopsWhenThereIsNoNextPageOrTheLimitIsReached() {
        assertEquals(50, SpotifyRules.nextPageOffset(offset = 0, pageSize = 50, hasNext = true, limit = 200))
        assertEquals(150, SpotifyRules.nextPageOffset(offset = 100, pageSize = 50, hasNext = true, limit = 200))
        assertNull(SpotifyRules.nextPageOffset(offset = 150, pageSize = 50, hasNext = true, limit = 200))
        assertNull(SpotifyRules.nextPageOffset(offset = 0, pageSize = 50, hasNext = false, limit = 200))
        assertEquals(250, SpotifyRules.nextPageOffset(offset = 200, pageSize = 50, hasNext = true, limit = 300))
        assertNull(SpotifyRules.nextPageOffset(offset = 250, pageSize = 50, hasNext = true, limit = 300))
    }
}
