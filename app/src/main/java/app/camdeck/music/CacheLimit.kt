package app.camdeck.music

/** How big the network music cache may get ([MusicCache]). Pure, so it is unit tested. */
object CacheLimit {
    /**
     * The size set in Settings ([configuredBytes]; 0 or less = cache off), but never more than a quarter of the space the cache could
     * have: the free space plus what the cache already uses. Before, the cap was a quarter of the free space PLUS the cache's own
     * size, which is never smaller than the cache, so the free-space cap never removed anything and only the setting counted.
     */
    fun bytes(configuredBytes: Long, freeBytes: Long, cacheBytes: Long): Long {
        if (configuredBytes <= 0) return 0
        val room = (freeBytes.coerceAtLeast(0) + cacheBytes.coerceAtLeast(0)) / 4
        return minOf(configuredBytes, room)
    }
}
