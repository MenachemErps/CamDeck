package app.camdeck.util

import java.io.IOException
import java.net.URI

/**
 * Which addresses may be reached over plain http (review SEC-4). Pure, so it is unit tested (CleartextRuleTest).
 *
 * CamDeck has to allow plain http on the home network: Immich, cameras and switches are usually reached by a LAN address without
 * https, and Android's network security settings can't list address ranges, so cleartext stays allowed app-wide. This rule is the
 * guard for the internet services CamDeck talks to through [NetUtil] (weather, zmanim, Hebcal, AI keys) and for the Immich key
 * ([app.camdeck.info.ImmichMemories]): https always, plain http only to a home-network address.
 *
 * Home network: private IPv4 (10.x, 172.16-31.x, 192.168.x), loopback, link-local (169.254.x), Tailscale's address range (100.64.0.0/10,
 * the shared space no public host can have, and what a tailnet uses; its traffic is encrypted by the tunnel anyway), IPv6 loopback /
 * link-local / unique local (Tailscale's IPv6 range is in there), and names that only exist inside a home network (localhost, *.local,
 * *.lan, *.home, *.home.arpa, *.internal, Tailscale's *.ts.net, or a bare name with no dot). Anything else counts as the internet.
 */
object CleartextRule {
    fun allowed(url: String): Boolean {
        val u = try { URI(url.trim()) } catch (_: Exception) { return false }
        return when (u.scheme?.lowercase()) {
            "https" -> true
            "http" -> isHomeHost(u.host ?: return false)
            else -> false
        }
    }

    fun requireAllowed(url: String) {
        if (!allowed(url)) throw IOException("Cleartext to a public internet address isn't allowed; https is needed.")
    }

    fun isHomeHost(rawHost: String): Boolean {
        val host = rawHost.trim().trim('[', ']').lowercase().trimEnd('.')
        if (host.isEmpty()) return false
        ipv4(host)?.let { (a, b) ->
            return a == 10 || a == 127 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254) ||
                (a == 100 && b in 64..127)
        }
        if (host.contains(':')) {
            return host == "::1" || host.startsWith("fe8") || host.startsWith("fe9") || host.startsWith("fea") ||
                host.startsWith("feb") || host.startsWith("fc") || host.startsWith("fd")
        }
        if (host == "localhost" || !host.contains('.')) return true
        return HOME_SUFFIXES.any { host.endsWith(it) }
    }

    private val HOME_SUFFIXES = listOf(".local", ".lan", ".home", ".home.arpa", ".internal", ".localdomain", ".ts.net")

    /** The first two parts of a dotted IPv4 address, or null when [h] isn't one. */
    private fun ipv4(h: String): Pair<Int, Int>? {
        val p = h.split('.')
        if (p.size != 4) return null
        val n = p.map { it.toIntOrNull()?.takeIf { v -> v in 0..255 } ?: return null }
        return n[0] to n[1]
    }
}
