package app.camdeck.lights

/**
 * The network the switch search looks at. Only /24 networks are searched: 254 addresses take a few
 * seconds, while a /16 would be 65,000 addresses.
 */
object LightSubnet {
    /**
     * Reads what the user typed and returns the network's first three numbers ("192.168.20"), or
     * null when it isn't a private /24 network.
     *
     * Accepted: "192.168.20", "192.168.20.", "192.168.20.x", "192.168.20.*", "192.168.20.0",
     * "192.168.20.0/24", and any address on it such as "192.168.20.15" (the last number is ignored).
     * Rejected: other masks ("/16"), public addresses, numbers over 255, and anything else.
     */
    fun parse(text: String): String? {
        var t = text.trim().lowercase()
        if (t.isEmpty()) return null
        if (t.contains('/')) {
            if (t.substringAfter('/').trim() != "24") return null
            t = t.substringBefore('/').trim()
        }
        t = t.trimEnd('.')
        val parts = t.split('.')
        val first3 = when (parts.size) {
            3 -> parts
            4 -> {
                val last = parts[3]
                val okLast = last == "x" || last == "*" || (last.isNotEmpty() && last.length <= 3 && last.all { it.isDigit() } && last.toInt() <= 255)
                if (!okLast) return null
                parts.take(3)
            }
            else -> return null
        }
        val n = ArrayList<Int>(3)
        for (p in first3) {
            if (p.isEmpty() || p.length > 3 || !p.all { it.isDigit() }) return null
            val v = p.toInt()
            if (v > 255) return null
            n += v
        }
        if (!isPrivate(n[0], n[1])) return null
        return n.joinToString(".")
    }

    /** The home-network ranges (10.x, 172.16-31.x, 192.168.x): the only places a Kasa switch can be. */
    fun isPrivate(a: Int, b: Int): Boolean = a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168)
}
