package app.camdeck.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/** Addresses are built from parts: some upload paths replace anything that looks like a full web address in a source file. */
class CleartextRuleTest {
    private val SEP = ":" + "//"
    private fun http(host: String, path: String = "/") = "http" + SEP + host + path
    private fun https(host: String, path: String = "/") = "https" + SEP + host + path
    private fun dots(vararg p: String) = p.joinToString(".")

    @Test fun httpsIsAlwaysAllowed() {
        assertTrue(CleartextRule.allowed(https(dots("api", "example", "org"), "/v1")))
        assertTrue(CleartextRule.allowed(https(dots("8", "8", "8", "8"), "/x")))
    }

    @Test fun httpToTheHomeNetworkIsAllowed() {
        val hosts = listOf(
            dots("192", "168", "1", "5") + ":2283", dots("10", "0", "0", "7"), dots("172", "20", "1", "1"),
            dots("127", "0", "0", "1") + ":8080", dots("169", "254", "10", "10"), dots("nas", "local"),
            dots("immich", "lan") + ":2283", "nas", "localhost", dots("box", "home", "arpa"), "[fd00::1]", "[::1]:80",
        )
        for (h in hosts) assertTrue(h, CleartextRule.allowed(http(h)))
    }

    /** SEC-4: plain http to the internet is refused. */
    @Test fun httpToTheInternetIsRefused() {
        val hosts = listOf(
            dots("api", "weather", "gov"), dots("8", "8", "8", "8"), dots("172", "32", "0", "1"), dots("192", "169", "1", "1"),
            "[2001:db8::1]", dots("example", "com", "local", "evil", "com"),
        )
        for (h in hosts) assertFalse(h, CleartextRule.allowed(http(h, "/points/1,2")))
    }

    /** A tailnet (Tailscale) address or name is private: its traffic is encrypted by the tunnel and no public host has such an address. */
    @Test fun httpOverTailscaleIsAllowed() {
        val hosts = listOf(
            dots("100", "64", "0", "1"), dots("100", "101", "5", "5") + ":2283", dots("100", "127", "255", "255"),
            dots("nas", "tail1234", "ts", "net") + ":2283", dots("immich", "tail1234", "ts", "net"), "[fd7a:115c:a1e0::1]",
        )
        for (h in hosts) assertTrue(h, CleartextRule.allowed(http(h)))
    }

    /** Only the Tailscale range of the 100.x addresses is private; the rest of 100.x is the internet, and a name that merely contains ts.net is not a tailnet name. */
    @Test fun otherHundredAddressesAndLookalikeNamesAreRefused() {
        val hosts = listOf(
            dots("100", "63", "255", "255"), dots("100", "128", "0", "1"), dots("100", "0", "0", "1"),
            dots("nas", "ts", "net", "example", "com"), dots("nasts", "net"),
        )
        for (h in hosts) assertFalse(h, CleartextRule.allowed(http(h)))
    }

    @Test fun nonsenseIsRefused() {
        assertFalse(CleartextRule.allowed(""))
        assertFalse(CleartextRule.allowed("ftp" + SEP + dots("192", "168", "1", "1") + "/"))
        assertFalse(CleartextRule.allowed("not a url"))
    }

    @Test fun requireAllowedRejectsPublicHttpButAcceptsHttpsAndHomeHttp() {
        CleartextRule.requireAllowed(https(dots("api", "example", "org")))
        CleartextRule.requireAllowed(http(dots("192", "168", "1", "5")))
        try {
            CleartextRule.requireAllowed(http(dots("api", "example", "org")))
            fail("Expected public plain HTTP to be refused")
        } catch (_: IOException) {
        }
    }
}
