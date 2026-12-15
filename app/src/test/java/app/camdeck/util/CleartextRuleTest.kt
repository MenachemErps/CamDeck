package app.camdeck.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CleartextRuleTest {
    @Test fun httpsIsAlwaysAllowed() {
        assertTrue(CleartextRule.allowed("https://<scrubbed-url-domain>/v1"))
        assertTrue(CleartextRule.allowed("https://<scrubbed-url-domain>/x"))
    }

    @Test fun httpToTheHomeNetworkIsAllowed() {
        for (u in listOf(
            "http://<scrubbed-url-domain>/api", "http://<scrubbed-url-domain>", "http://<scrubbed-url-domain>", "http://<scrubbed-url-domain>",
            "http://<scrubbed-url-domain>", "http://<scrubbed-url-domain>", "http://<scrubbed-url-domain>", "http://<scrubbed-url-domain>", "http://<scrubbed-url-domain>",
            "http://<scrubbed-url-domain>", "http://<scrubbed-url-domain>", "http://<scrubbed-url-domain>",
        )) assertTrue(u, CleartextRule.allowed(u))
    }

    /** SEC-4: plain http to the internet is refused. */
    @Test fun httpToTheInternetIsRefused() {
        for (u in listOf(
            "http://<scrubbed-url-domain>/points/1,2", "http://<scrubbed-url-domain>", "http://<scrubbed-url-domain>", "http://<scrubbed-url-domain>",
            "http://<scrubbed-url-domain>", "http://<scrubbed-url-domain>",
        )) assertFalse(u, CleartextRule.allowed(u))
    }

    @Test fun nonsenseIsRefused() {
        assertFalse(CleartextRule.allowed(""))
        assertFalse(CleartextRule.allowed("ftp://192.168.1.1/"))
        assertFalse(CleartextRule.allowed("not a url"))
    }
}
