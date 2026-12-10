package app.camdeck.zemer

/** Stable numeric ids for Zemer's text ids, so a Zemer track can sit in CamDeck's library next to local tracks. */
object ZemerIds {
    /**
     * 64-bit FNV-1a. The result always has the top bit set (negative), so it can never equal an id Android's media library hands
     * out (those are positive), and the same text always gives the same number.
     */
    fun hash(s: String): Long {
        var h = -3750763034362895579L
        for (c in s) {
            h = h xor c.code.toLong()
            h *= 1099511628211L
        }
        return h or Long.MIN_VALUE
    }
}
