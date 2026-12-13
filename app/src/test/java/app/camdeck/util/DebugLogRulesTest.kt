package app.camdeck.util

import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DebugLogRulesTest {
    private val now = 1_700_000_000_000L
    private val hour = DebugConfig.HOUR_MS

    // ---- the switches

    @Test
    fun everythingIsOffByDefault() {
        val c = DebugConfig()
        for (a in DebugArea.entries) assertFalse(c.isOn(a, now))
        assertFalse(c.anyOn(now))
        assertEquals(DebugConfig.DEFAULT_HOURS, c.hours)
    }

    @Test
    fun switchingOnLastsTheChosenHoursAndThenItIsOff() {
        val c = DebugConfig().withHours(1).turnOn(DebugArea.STRIP, now)
        assertTrue(c.isOn(DebugArea.STRIP, now))
        assertTrue(c.isOn(DebugArea.STRIP, now + hour - 1))
        assertFalse(c.isOn(DebugArea.STRIP, now + hour))
        // Other areas are untouched.
        assertFalse(c.isOn(DebugArea.MOTION, now))
        assertEquals(now + hour, c.untilOf(DebugArea.STRIP))
    }

    @Test
    fun theHoursAreOneSixOrTwentyFourAndAnythingElseIsSix() {
        assertEquals(1, DebugConfig().withHours(1).hours)
        assertEquals(24, DebugConfig().withHours(24).hours)
        assertEquals(6, DebugConfig().withHours(7).hours)
        assertEquals(6, DebugConfig().withHours(-5).hours)
        assertEquals(6, DebugConfig().withHours(1000).hours)
    }

    @Test
    fun switchingOffAndAllOffWork() {
        val c = DebugConfig().turnOn(DebugArea.STRIP, now).turnOn(DebugArea.PHOTOS, now)
        assertTrue(c.anyOn(now))
        val one = c.turnOff(DebugArea.STRIP)
        assertFalse(one.isOn(DebugArea.STRIP, now))
        assertTrue(one.isOn(DebugArea.PHOTOS, now))
        assertFalse(c.allOff().anyOn(now))
    }

    // ---- reading what was saved

    @Test
    fun aSavedChoiceComesBackTheSame() {
        val c = DebugConfig().withHours(24).turnOn(DebugArea.NETWORK, now).turnOn(DebugArea.MOTION, now)
        val back = DebugConfig.fromJson(c.toJson(), now + 1000)
        assertEquals(c, back)
    }

    @Test
    fun aTimeThatHasRunOutIsGoneWhenItIsRead() {
        val c = DebugConfig().withHours(1).turnOn(DebugArea.STRIP, now)
        val later = DebugConfig.fromJson(c.toJson(), now + 2 * hour)
        assertFalse(later.isOn(DebugArea.STRIP, now + 2 * hour))
        assertTrue(later.until.isEmpty())
    }

    @Test
    fun aFarOffTimeIsCappedAtTwentyFourHoursFromNow() {
        val text = """{"hours":6,"until":{"strip":${now + 365L * 24 * hour}}}"""
        val c = DebugConfig.fromJson(text, now)
        assertEquals(now + 24 * hour, c.untilOf(DebugArea.STRIP))
    }

    @Test
    fun anythingUnreadableOrUnknownIsIgnored() {
        for (junk in listOf(null, "", "not json", "[1,2]", "{\"until\":5}", "{\"until\":{\"nope\":99999999999999}}")) {
            val c = DebugConfig.fromJson(junk, now)
            assertTrue(junk.toString(), c.until.isEmpty())
            assertEquals(DebugConfig.DEFAULT_HOURS, c.hours)
        }
        // A bad value for hours falls back, a good area is kept.
        val c = DebugConfig.fromJson("""{"hours":13,"until":{"photos":${now + hour}}}""", now)
        assertEquals(6, c.hours)
        assertTrue(c.isOn(DebugArea.PHOTOS, now))
    }

    @Test
    fun everyAreaHasAKeyThatIsFoundAgain() {
        for (a in DebugArea.entries) assertEquals(a, DebugArea.of(a.key))
        assertNull(DebugArea.of("nonsense"))
        assertEquals(DebugArea.entries.size, DebugArea.entries.map { it.key }.toSet().size)
    }

    // ---- not flooding

    @Test
    fun identicalLinesInARowAreCountedAndSummedUpAtTheNextDifferentLine() {
        val g = LineGate()
        assertEquals(listOf("a"), g.offer("a", 0))
        assertEquals(emptyList<String>(), g.offer("a", 1_000))
        assertEquals(emptyList<String>(), g.offer("a", 2_000))
        assertEquals(listOf("(the line above was repeated 2 more time(s))", "b"), g.offer("b", 3_000))
    }

    @Test
    fun theSameLineAgainAfterTheRepeatWindowIsWrittenAgain() {
        val g = LineGate()
        assertEquals(listOf("a"), g.offer("a", 0))
        assertEquals(listOf("a"), g.offer("a", 6_000))
    }

    @Test
    fun moreThanTheLimitInAMinuteIsDroppedAndTheNextMinuteSaysSo() {
        val g = LineGate(maxPerMinute = 3)
        assertEquals(listOf("m1"), g.offer("m1", 0))
        assertEquals(listOf("m2"), g.offer("m2", 100))
        assertEquals(listOf("m3"), g.offer("m3", 200))
        assertEquals(emptyList<String>(), g.offer("m4", 300))
        assertEquals(emptyList<String>(), g.offer("m5", 400))
        assertEquals(
            listOf("... 2 more line(s) were not kept: more than 3 a minute", "m6"),
            g.offer("m6", 61_000)
        )
    }

    @Test
    fun aDroppedLineIsNotLaterReportedAsARepeat() {
        val g = LineGate(maxPerMinute = 1)
        assertEquals(listOf("x"), g.offer("x", 0))
        assertEquals(emptyList<String>(), g.offer("y", 100))
        assertEquals(emptyList<String>(), g.offer("y", 200))
        // Nothing was written for y, so there is nothing to say about repeats when the minute turns.
        assertEquals(listOf("... 2 more line(s) were not kept: more than 1 a minute", "z"), g.offer("z", 70_000))
    }

    @Test
    fun aClockThatGoesBackwardsStartsANewMinuteInsteadOfBreaking() {
        val g = LineGate(maxPerMinute = 1)
        assertEquals(listOf("a"), g.offer("a", 100_000))
        assertEquals(listOf("b"), g.offer("b", 1_000))
    }

    // ---- one line

    @Test
    fun aLineIsOneLineAndNotTooLong() {
        assertEquals("a b c", DebugLogRules.clip("a\nb\r\nc".replace("\r\n", " ")))
        assertFalse(DebugLogRules.clip("x\ny").contains('\n'))
        val long = "z".repeat(1000)
        val c = DebugLogRules.clip(long)
        assertEquals(DebugLogRules.MAX_MESSAGE + 3, c.length)
        assertTrue(c.endsWith("..."))
        assertEquals("short", DebugLogRules.clip("short"))
    }

    @Test
    fun aLineStartsWithTheTimeAndTheArea() {
        assertEquals("01-01 00:00:00.000 [strip] hello", DebugLogRules.format(0L, DebugArea.STRIP, "hello", ZoneOffset.UTC))
        assertEquals("01-01 00:00:01.250 [photos] x", DebugLogRules.format(1_250L, DebugArea.PHOTOS, "x", ZoneOffset.UTC))
    }

    @Test
    fun secretsAreRemovedBeforeALineIsKept() {
        // The logger runs every line through the same redactor as the normal log.
        val s = LogRedactor.redact(DebugLogRules.clip("camera rtsp://admin:hunter2@192.168.1.5/live token=abc123"))
        assertFalse(s, s.contains("hunter2"))
        assertFalse(s, s.contains("abc123"))
        assertNotNull(s)
    }
}
