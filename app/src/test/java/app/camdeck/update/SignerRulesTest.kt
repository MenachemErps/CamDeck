package app.camdeck.update

import app.camdeck.update.SignerRules.Verdict
import org.junit.Assert.assertEquals
import org.junit.Test

class SignerRulesTest {
    @Test fun sameKeyIsAccepted() = assertEquals(Verdict.SAME, SignerRules.verdict(setOf("a"), setOf("a")))

    @Test fun differentKeyIsRefused() = assertEquals(Verdict.DIFFERENT, SignerRules.verdict(setOf("a"), setOf("b")))

    /** After a key rotation the installed app knows its old and new keys; an APK signed with the new one is fine. */
    @Test fun rotatedKeyIsAccepted() = assertEquals(Verdict.SAME, SignerRules.verdict(setOf("old", "new"), setOf("new")))

    @Test fun unreadableIsUnknownNotBlocked() {
        assertEquals(Verdict.UNKNOWN, SignerRules.verdict(emptySet(), setOf("a")))
        assertEquals(Verdict.UNKNOWN, SignerRules.verdict(setOf("a"), emptySet()))
    }

    @Test fun digestIsStableHex() {
        val d = SignerRules.digest("abc".toByteArray())
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", d)
    }
}
