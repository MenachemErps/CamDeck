package app.camdeck.ui

/** Widths are in dp, or any single consistent unit. No Compose dependencies. */
internal data class AdaptiveClockPlan(val clockWidth: Float, val eventWidth: Float, val artworkWidth: Float) {
    companion object {
        /**
         * Split the unused width without reducing the natural clock text/control allotment.
         * Event width follows its measured content, never below the readability minimum.
         * A zero event minimum and preference represent an event-free clock.
         * If there isn't room for legible artwork, the caller uses the normal layout.
         */
        fun choose(available: Float, clockWithoutArt: Float, idealArt: Float,
            minimumEvent: Float, minimumArt: Float = 76f,
            preferredEvent: Float = available * 0.32f): AdaptiveClockPlan? {
            if (listOf(available, clockWithoutArt, idealArt, minimumArt).any { !it.isFinite() || it <= 0f }) return null
            if (!minimumEvent.isFinite() || minimumEvent < 0f || !preferredEvent.isFinite() || preferredEvent < 0f) return null
            if (idealArt < minimumArt || available < clockWithoutArt + minimumEvent + minimumArt) return null
            val desiredEvent = maxOf(preferredEvent, minimumEvent)
            // Keep a useful illustration even for a long event title when room permits.
            val protectedArt = maxOf(minimumArt, minOf(idealArt * 0.65f, available - clockWithoutArt - minimumEvent))
            val event = minOf(desiredEvent, available - clockWithoutArt - protectedArt)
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
