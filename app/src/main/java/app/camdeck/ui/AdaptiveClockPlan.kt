package app.camdeck.ui

/** Widths are in dp, or any single consistent unit. No Compose dependencies. */
internal data class AdaptiveClockPlan(val clockWidth: Float, val eventWidth: Float, val artworkWidth: Float) {
    companion object {
        /**
         * Split the unused width without reducing the natural clock text/control allotment.
         * Event takes ~32% wherever possible, and never less than its readability minimum.
         * Artwork is the first thing reduced; if it would be too small the old split is used.
         */
        fun choose(available: Float, clockWithoutArt: Float, idealArt: Float,
            minimumEvent: Float, minimumArt: Float = 76f): AdaptiveClockPlan? {
            if (listOf(available, clockWithoutArt, idealArt, minimumEvent, minimumArt).any { !it.isFinite() || it <= 0f }) return null
            if (idealArt < minimumArt || available < clockWithoutArt + minimumEvent + minimumArt) return null
            val desiredEvent = maxOf(available * 0.32f, minimumEvent)
            val event = minOf(desiredEvent, available - clockWithoutArt - minimumArt)
            val clock = available - event
            val artwork = minOf(idealArt, clock - clockWithoutArt)
            return AdaptiveClockPlan(clock, event, artwork)
        }
    }
}

/** Calculates the greatest number of compact event rows which fit, with room for the count of hidden rows. */
internal object CompactClockEvents {
    const val MAX_PREVIEW = 4
    fun visibleCount(rowHeights: List<Int>, availableHeight: Int, gap: Int, moreHeight: Int, totalEvents: Int): Int {
        if (rowHeights.isEmpty() || totalEvents <= 0) return 0
        var height = 0
        var visible = 0
        for ((index, row) in rowHeights.withIndex()) {
            val nextHeight = height + (if (index == 0) 0 else gap) + row
            val reserve = if (index + 1 < totalEvents) gap + moreHeight else 0
            if (index > 0 && nextHeight + reserve > availableHeight) break
            height = nextHeight
            visible++
        }
        return visible
    }
}
