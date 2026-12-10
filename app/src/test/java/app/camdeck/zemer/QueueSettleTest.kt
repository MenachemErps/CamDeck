package app.camdeck.zemer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueSettleTest {
    @Test fun notSettledWhileItGrows() = assertFalse(QueueSettle.settled(listOf(1, 5, 9), 3))

    @Test fun settledWhenTheLastChecksAgree() = assertTrue(QueueSettle.settled(listOf(1, 5, 12, 12, 12), 3))

    @Test fun notSettledWithTooFewChecks() = assertFalse(QueueSettle.settled(listOf(12, 12), 3))

    @Test fun anEmptyQueueIsNeverSettled() = assertFalse(QueueSettle.settled(listOf(0, 0, 0), 3))

    @Test fun aLateGrowthStartsTheCountAgain() = assertFalse(QueueSettle.settled(listOf(12, 12, 12, 20), 3))
}
