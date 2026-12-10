package app.camdeck.zemer

/**
 * One album, one id. No Android in here, so every rule can be tested.
 *
 * Songs of Zemer's own albums get the album id of Zemer ("album:<zemer id>") and carry track numbers. Songs found by search or in an
 * artist's folder get an id made from the artist and the album title once their album has been learned. When one album has songs of
 * both kinds (some in Zemer's library, some only found by search), they sit in the same folder but had two ids, so the Albums view
 * listed the album twice. [unify] gives the learned songs the id of the library album of the same folder.
 */
object ZemerAlbumIds {
    private fun key(folder: String): String = folder.trim().lowercase()

    /**
     * [hasOrder] is true for songs of Zemer's own albums. Those keep their id (two different Zemer albums with the same title stay two
     * albums). A song without an order that shares its folder (same artist, same album title, any spelling case) with such an album takes
     * the id of the first one. Everything else is unchanged.
     */
    fun <T> unify(
        items: List<T>,
        folder: (T) -> String,
        albumId: (T) -> Long,
        hasOrder: (T) -> Boolean,
        withId: (T, Long) -> T,
    ): List<T> {
        val own = HashMap<String, Long>()
        for (t in items) if (hasOrder(t)) {
            val k = key(folder(t))
            if (k !in own) own[k] = albumId(t)
        }
        if (own.isEmpty()) return items
        return items.map { t ->
            if (hasOrder(t)) {
                t
            } else {
                val id = own[key(folder(t))]
                if (id == null || id == albumId(t)) t else withId(t, id)
            }
        }
    }
}

/** When to have Zemer build a queue again just to read the albums of songs that still have none. */
object ZemerProbePlan {
    /**
     * True when a container was never read ([lastAt] null), was read [againMs] or more ago, or was "read in the future" (the tablet's
     * clock was set back, so the stored time can't be trusted and must not block reading for good).
     */
    fun due(lastAt: Long?, now: Long, againMs: Long): Boolean = lastAt == null || lastAt > now || now - lastAt >= againMs
}
