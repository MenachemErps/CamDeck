package app.camdeck.player

import android.view.View

/** Thin wrapper so the reconnect logic does not care which open-source engine draws the video. */
interface StreamPlayer {
    val view: View
    var listener: Listener?

    /**
     * Starts [url]. [hwDecode] picks the hardware (MediaCodec) decoder when true, the software
     * decoder when false. Must be called on the main thread; heavy work is moved off it by the engine.
     */
    fun play(url: String, hwDecode: Boolean = true)

    /** Stops playback. Never blocks the main thread. */
    fun stop()

    /** Frees everything. Never blocks the main thread. The player can't be used afterwards. */
    fun release()

    /**
     * A number that changes whenever new network data, decoded frames or rendered frames arrive.
     * Used only as a fallback when [framesRendered] isn't available.
     */
    fun progressMarker(): Long

    /**
     * How many pictures have actually been put on screen since the last [play], or -1 when the
     * engine can't tell. This is what decides whether the picture is LIVE: network bytes can keep
     * arriving while the decoder or renderer is stuck and the picture is frozen.
     */
    fun framesRendered(): Long

    /** Bytes received since the last [play], or -1 when unknown. Separates "network stalled" from "decoder stuck". */
    fun bytesReceived(): Long

    /**
     * How much further behind the live camera the picture is now than when this connection
     * started, in ms, or -1 when the engine can't tell. Pictures that keep arriving but fall
     * further and further behind look LIVE, so this is checked separately.
     */
    fun behindLiveMs(): Long = -1L

    interface Listener {
        fun onPlaying()
        fun onFirstFrame()
        fun onError(message: String)
        fun onEnded()
    }
}

/** Runs [block] once the view is attached to a window (the video surface needs a window). */
internal fun View.whenAttached(block: () -> Unit) {
    if (isAttachedToWindow) {
        block()
        return
    }
    addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            v.removeOnAttachStateChangeListener(this)
            block()
        }

        override fun onViewDetachedFromWindow(v: View) {}
    })
}
