package app.camdeck.protect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EventJudgeTest {
    private fun ev(type: String, kinds: List<String> = emptyList(), cam: String = "c1") =
        ParsedEvent("e1", cam, type, kinds, 1_700_000_000_000L)

    private val cams = setOf("c1", "c2")

    @Test
    fun aPersonIsShownWhateverElseIsSet() {
        assertEquals(Verdict.SHOW, EventJudge.judge(ev("smartDetectZone", listOf("person")), true))
        assertEquals(Verdict.SHOW, EventJudge.judge(ev("whatever", listOf("Person")), false))
        assertEquals(Verdict.SHOW, EventJudge.judge(ev("cameraSmartDetectZone", listOf("person", "vehicle")), true))
    }

    @Test
    fun withPeopleOnlyEverythingElseIsSkippedForThatReason() {
        assertEquals(Verdict.SKIP_PEOPLE_ONLY, EventJudge.judge(ev("motion"), true))
        assertEquals(Verdict.SKIP_PEOPLE_ONLY, EventJudge.judge(ev("smartDetectZone", listOf("vehicle")), true))
        assertEquals(Verdict.SKIP_PEOPLE_ONLY, EventJudge.judge(ev("ring"), true))
        assertEquals(Verdict.SKIP_PEOPLE_ONLY, EventJudge.judge(ev("cameraMotion"), true, cams))
    }

    @Test
    fun motionIsShownWhateverItIsCalled() {
        for (t in listOf("motion", "Motion", "cameraMotion", "CAMERAMOTION", "motionDetected", " motion ")) {
            assertEquals(t, Verdict.SHOW, EventJudge.judge(ev(t), false))
        }
    }

    @Test
    fun smartDetectionsAreShownWhateverTheyAreCalled() {
        for (t in listOf("smartDetectZone", "cameraSmartDetectZone", "smartDetectLine", "cameraSmartDetectLine", "smartDetectLoiterZone")) {
            assertEquals(t, Verdict.SHOW, EventJudge.judge(ev(t), false))
        }
    }

    @Test
    fun ringsAndDoorbellsAreShown() {
        for (t in listOf("ring", "Ring", "doorbellRing", "cameraRing", "doorbell")) {
            assertEquals(t, Verdict.SHOW, EventJudge.judge(ev(t), false))
        }
    }

    @Test
    fun ringIsRecognisedWhateverSeparatesTheWords() {
        for (t in listOf("ring", "RING", "Ring", "cameraRing", "doorbellRing", "camera_ring", "camera-ring", "doorbell.ring", "doorbell", " ring ")) {
            assertTrue(t, EventJudge.isRing(t))
        }
    }

    @Test
    fun aWordThatMerelyEndsInRingIsNotARing() {
        for (t in listOf("tampering", "cameraTampering", "monitoring", "offering", "deviceRestoring", "")) {
            assertFalse(t, EventJudge.isRing(t))
        }
        // A tamper event used to be taken for a doorbell and shown; now it is a housekeeping event.
        assertEquals(Verdict.SKIP_OTHER, EventJudge.judge(ev("cameraTampering"), false, cams))
        assertEquals("Motion", ProtectParse.label(ev("cameraTampering")))
    }

    @Test
    fun aSensorsOrALightsOwnEventsAreNotCameraDetections() {
        for (t in listOf("sensorMotion", "SensorMotion", "lightMotion", "sensorOpened", "sensorAlarm", "sensorBatteryLow")) {
            assertEquals(t, Verdict.SKIP_OTHER, EventJudge.judge(ev(t), false, cams))
        }
    }

    @Test
    fun theConsolesHousekeepingEventsAreNotDetections() {
        for (t in listOf("cameraDisconnected", "disconnect", "cameraOffline", "firmwareUpdate", "doorlockClosed")) {
            assertEquals(t, Verdict.SKIP_OTHER, EventJudge.judge(ev(t), false, cams))
        }
    }

    @Test
    fun aKindOfDetectionMakesItShownEvenWithATypeNobodyKnows() {
        assertEquals(Verdict.SHOW, EventJudge.judge(ev("whatever", listOf("package")), false))
        assertEquals(Verdict.SHOW, EventJudge.judge(ev("", listOf("animal")), false))
    }

    @Test
    fun anUnfamiliarTypeIsShownOnlyWhenItComesFromACameraTheConsoleListed() {
        assertEquals(Verdict.SHOW, EventJudge.judge(ev("cameraActivity"), false, cams))
        assertEquals(Verdict.SKIP_OTHER, EventJudge.judge(ev("cameraActivity"), false))
        assertEquals(Verdict.SKIP_OTHER, EventJudge.judge(ev("cameraActivity", cam = "elsewhere"), false, cams))
        assertEquals(Verdict.SHOW, EventJudge.judge(ev(""), false, cams))
        assertEquals(Verdict.SKIP_OTHER, EventJudge.judge(ev(""), false))
    }

    @Test
    fun theLabelsFollowTheSameNaming() {
        assertEquals("Doorbell", ProtectParse.label(ev("doorbellRing")))
        assertEquals("Doorbell", ProtectParse.label(ev("ring")))
        assertEquals("Motion", ProtectParse.label(ev("cameraMotion")))
        assertEquals("Package", ProtectParse.label(ev("smartDetectZone", listOf("package"))))
        assertEquals("Person", ProtectParse.label(ev("smartDetectZone", listOf("person"))))
    }

    @Test
    fun theOldWantedFunctionAgreesWithTheJudge() {
        assertEquals(true, ProtectParse.wanted(ev("cameraMotion"), false))
        assertEquals(false, ProtectParse.wanted(ev("cameraMotion"), true))
        assertEquals(false, ProtectParse.wanted(ev("sensorMotion"), false))
    }

    // ---- the time an event gets

    private val now = 1_700_000_000_000L

    @Test
    fun anEventKeepsItsOwnTimeWhenItIsCloseToNow() {
        assertEquals(now - 5_000L, EventJudge.arrivalTime(now - 5_000L, now))
        assertEquals(now + 1_000L, EventJudge.arrivalTime(now + 1_000L, now))
        assertEquals(now - EventJudge.SKEW_MS, EventJudge.arrivalTime(now - EventJudge.SKEW_MS, now))
    }

    @Test
    fun anEventWithoutATimeOrFarFromNowGetsTheTabletsTime() {
        assertEquals(now, EventJudge.arrivalTime(0L, now))
        assertEquals(now, EventJudge.arrivalTime(-5L, now))
        assertEquals(now, EventJudge.arrivalTime(now - EventJudge.SKEW_MS - 1, now))
        assertEquals(now, EventJudge.arrivalTime(now + EventJudge.SKEW_MS + 1, now))
        // A time in seconds instead of milliseconds is far from now too.
        assertEquals(now, EventJudge.arrivalTime(1_700_000_000L, now))
    }

    @Test
    fun theClockDifferenceIsReportedOnlyWhenItMatters() {
        assertNull(EventJudge.skewMinutes(now - 5_000L, now))
        assertNull(EventJudge.skewMinutes(0L, now))
        assertEquals(60L, EventJudge.skewMinutes(now - 3_600_000L, now))
        assertEquals(-30L, EventJudge.skewMinutes(now + 1_800_000L, now))
    }
}
