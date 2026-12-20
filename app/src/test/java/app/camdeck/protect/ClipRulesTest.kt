package app.camdeck.protect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipRulesTest {
    private val now = 10_000_000L

    private fun f(name: String, size: Long = 1_000_000L, age: Long = 0L) = ClipRules.ClipFile(name, size, now - age)

    @Test
    fun theLengthIsHeldToTenThroughSixtySeconds() {
        assertEquals(10, ClipRules.clampSeconds(-5))
        assertEquals(10, ClipRules.clampSeconds(3))
        assertEquals(20, ClipRules.clampSeconds(20))
        assertEquals(60, ClipRules.clampSeconds(600))
    }

    @Test
    fun theWindowStartsThreeSecondsBeforeTheDetection() {
        val w = ClipRules.window(100_000L, 20)
        assertEquals(97_000L, w.startMs)
        assertEquals(117_000L, w.endMs)
        assertEquals(20_000L, w.lengthMs)
        assertEquals(60_000L, ClipRules.window(100_000L, 999).lengthMs)
    }

    @Test
    fun theWaitIsUntilFourSecondsAfterTheEndAndNeverMoreThanSeventySeconds() {
        val w = ClipRules.Window(1_000L, 21_000L)
        assertEquals(0L, ClipRules.waitMs(w, 25_000L))
        assertEquals(0L, ClipRules.waitMs(w, 90_000L))
        assertEquals(4_000L, ClipRules.waitMs(w, 21_000L))
        assertEquals(10_000L, ClipRules.waitMs(w, 15_000L))
        // A tablet clock far behind the console's: the wait is cut, not hours long.
        assertEquals(ClipRules.MAX_WAIT_MS, ClipRules.waitMs(w, -5_000_000L))
    }

    @Test
    fun theQueryHasTheCameraTheChannelAndTheTimes() {
        val q = ClipRules.query("abc123", ClipRules.Window(5L, 9L))
        assertEquals("camera=abc123&channel=0&start=5&end=9", q)
        assertEquals("camera=a%26b%3Dc&channel=0&start=1&end=2", ClipRules.query("a&b=c", ClipRules.Window(1L, 2L)))
    }

    @Test
    fun fileNamesKeepOnlySafeCharacters() {
        assertEquals("clip_abc-123_x.mp4", ClipRules.fileName("abc-123_x"))
        assertEquals("clip_etcpasswd.mp4", ClipRules.fileName("../etc/passwd"))
        assertEquals("clip_x.mp4", ClipRules.fileName("///"))
        assertEquals("clip_x.mp4", ClipRules.fileName(""))
        assertEquals(ClipRules.FILE_PREFIX.length + 64 + ClipRules.FILE_SUFFIX.length, ClipRules.fileName("a".repeat(200)).length)
        assertEquals("clip_abc.mp4.part", ClipRules.partName("abc"))
    }

    @Test
    fun aClipOverTheLimitOrWithNoRoomIsRefusedBeforeItIsDownloaded() {
        assertEquals(ClipRules.Verdict.OK, ClipRules.verdict(0L, 0L))
        assertEquals(ClipRules.Verdict.OK, ClipRules.verdict(-1L, 0L))
        assertEquals(ClipRules.Verdict.OK, ClipRules.verdict(ClipRules.MAX_BYTES, 0L))
        assertEquals(ClipRules.Verdict.TOO_BIG, ClipRules.verdict(ClipRules.MAX_BYTES + 1, 0L))
        assertEquals(ClipRules.Verdict.NO_ROOM, ClipRules.verdict(50L * 1024 * 1024, ClipRules.BUDGET_BYTES - 40L * 1024 * 1024))
        assertEquals(ClipRules.Verdict.OK, ClipRules.verdict(50L * 1024 * 1024, ClipRules.BUDGET_BYTES - 50L * 1024 * 1024))
    }

    @Test
    fun theFreeSpaceReserveIsKept() {
        assertFalse(ClipRules.fitsFreeSpace(1L, 100L * 1024 * 1024))
        assertTrue(ClipRules.fitsFreeSpace(10L * 1024 * 1024, 300L * 1024 * 1024))
        assertFalse(ClipRules.fitsFreeSpace(100L * 1024 * 1024, 300L * 1024 * 1024))
    }

    @Test
    fun onlyVideoAnswersAreAccepted() {
        assertTrue(ClipRules.looksLikeVideo("video/mp4"))
        assertTrue(ClipRules.looksLikeVideo(null))
        assertFalse(ClipRules.looksLikeVideo("application/json"))
        assertFalse(ClipRules.looksLikeVideo("text/html"))
    }

    @Test
    fun wipingAllDeletesEveryClipFileAndNothingElse() {
        val files = listOf(f("clip_a.mp4"), f("clip_b.mp4.part"), f("other.txt"), f("clip_c.mp4", age = 1))
        assertEquals(listOf("clip_a.mp4", "clip_b.mp4.part", "clip_c.mp4"), ClipRules.toDelete(files, now, null, null, true))
    }

    @Test
    fun theSweepDeletesOldClipsAndIdleHalfWrittenOnesButNotTheOneWrittenOrShown() {
        val files = listOf(
            f("clip_old.mp4", age = ClipRules.MAX_AGE_MS + 1),
            f("clip_edge.mp4", age = ClipRules.MAX_AGE_MS),
            f("clip_shownold.mp4", age = ClipRules.MAX_AGE_MS + 5_000),
            f("clip_idle.mp4.part"),
            f("clip_busy.mp4.part"),
            f("notmine.mp4", age = ClipRules.MAX_AGE_MS * 5),
        )
        val gone = ClipRules.toDelete(files, now, "clip_shownold.mp4", "clip_busy.mp4.part", false)
        assertEquals(listOf("clip_old.mp4", "clip_idle.mp4.part"), gone)
    }

    @Test
    fun theSweepKeepsAtMostThreeClipsAndTheNewestSurvive() {
        val files = (1..6).map { f("clip_$it.mp4", size = 1_000L, age = (7 - it) * 1_000L) }
        val gone = ClipRules.toDelete(files, now, null, null, false)
        assertEquals(listOf("clip_1.mp4", "clip_2.mp4", "clip_3.mp4"), gone)
    }

    @Test
    fun theSweepKeepsTheTotalSizeUnderTheBudgetButNeverDeletesTheShownClip() {
        val big = 70L * 1024 * 1024
        val files = listOf(
            f("clip_a.mp4", size = big, age = 3_000L),
            f("clip_b.mp4", size = big, age = 2_000L),
            f("clip_c.mp4", size = big, age = 1_000L),
        )
        // 210 MB against a 160 MB budget: the oldest goes.
        assertEquals(listOf("clip_a.mp4"), ClipRules.toDelete(files, now, null, null, false))
        // The oldest is the one on screen: it stays and the next oldest goes instead.
        assertEquals(listOf("clip_b.mp4"), ClipRules.toDelete(files, now, "clip_a.mp4", null, false))
    }

    @Test
    fun failuresMapToPlainWordsAndTheKeyStopsBeingTriedAfterThreeRefusals() {
        assertEquals(ClipRules.Failure.AUTH, ClipRules.failureOfHttp(401))
        assertEquals(ClipRules.Failure.AUTH, ClipRules.failureOfHttp(403))
        assertEquals(ClipRules.Failure.NOT_FOUND, ClipRules.failureOfHttp(404))
        assertEquals(ClipRules.Failure.NOT_FOUND, ClipRules.failureOfHttp(400))
        assertEquals(ClipRules.Failure.SERVER, ClipRules.failureOfHttp(500))
        assertEquals(ClipRules.Failure.SERVER, ClipRules.failureOfHttp(429))
        for (f in ClipRules.Failure.values()) assertTrue(ClipRules.message(f).isNotBlank())
        assertFalse(ClipRules.stopAsking(2))
        assertTrue(ClipRules.stopAsking(3))
        assertTrue(ClipRules.stopAsking(5))
    }

    @Test
    fun sizeTextUsesKbBelowOneMb() {
        assertEquals("0 KB", ClipRules.sizeText(-5L))
        assertEquals("340 KB", ClipRules.sizeText(340L * 1024))
        assertEquals("12 MB", ClipRules.sizeText(12L * 1024 * 1024 + 5))
    }

    @Test
    fun cookieHeaderExtractsNameValuePairsAndAuthMessageReflectsLocalUser() {
        val header = ClipRules.cookieHeader(
            listOf(
                "TOKEN=; Path=/; Max-Age=0",
                "TOKEN=abc123; Path=/; HttpOnly; Secure",
                "other=xyz; Path=/; SameSite=Lax",
                "wrongPath=ignore; Path=/api/auth",
                "wrongDomain=ignore; Domain=other.example; Path=/",
                "expired=ignore; Max-Age=0; Path=/",
                "TOKEN=new456; Path=/",
                "dropme=; Path=/",
                "noequals",
            ),
            "https" + "://" + "console.example"
        )
        assertEquals("TOKEN=new456; other=xyz", header)
        assertTrue(ClipRules.message(ClipRules.Failure.AUTH, usingLocalUser = false).contains("API key"))
        assertTrue(ClipRules.message(ClipRules.Failure.AUTH, usingLocalUser = true).contains("local user login"))
    }
    @Test
    fun localLoginIsBoundToCanonicalConsoleAndCertificateChoice() {
        val cfg = ProtectConfig(host = "Console.Example:443", trustSelfSigned = true)
        val login = ClipLogin(clipOrigin(cfg.host), cfg.trustSelfSigned, "viewer", "pass")
        assertTrue(login.matches(cfg.copy(host = "console.example")))
        assertFalse(login.matches(cfg.copy(host = "other.example")))
        assertFalse(login.matches(cfg.copy(host = "console.example:8443")))
        assertFalse(login.matches(cfg.copy(trustSelfSigned = false)))
        for (bad in listOf("user@console.example", "console.example?redirect=other", "console.example#bad")) {
            assertTrue(runCatching { clipOrigin(bad) }.isFailure)
        }
    }

    @Test
    fun cookieDeletionOverridesEarlierCookieAndNonHttpsNeverReturnsCookies() {
        val host = "console.example"
        val cookies = listOf("TOKEN=abc; Path=/; Secure", "TOKEN=gone; Path=/; Max-Age=0")
        assertEquals("", ClipRules.cookieHeader(cookies, "https" + "://" + host))
        assertEquals("", ClipRules.cookieHeader(listOf("TOKEN=abc; Path=/"), "http" + "://" + host))
    }
}
