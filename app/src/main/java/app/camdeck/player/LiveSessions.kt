package app.camdeck.player

import java.util.concurrent.CopyOnWriteArrayList

/**
 * The camera sessions that are running right now. A session adds itself when it starts and leaves when it stops, so
 * other features (movement detection) can find the picture of a camera without the screens having to hand it over.
 * Holds nothing but the sessions; it never starts, stops or changes one.
 */
object LiveSessions {
    private val running = CopyOnWriteArrayList<CameraSession>()

    fun add(s: CameraSession) {
        running.addIfAbsent(s)
    }

    fun remove(s: CameraSession) {
        running.remove(s)
    }

    fun anyRunning(): Boolean = running.isNotEmpty()

    /** A session of [cameraId] whose picture is live and on screen, or null. Main thread. */
    fun pick(cameraId: String): CameraSession? =
        running.firstOrNull { it.camera.id == cameraId && it.health.value.live && it.player.view.isShown }
}
