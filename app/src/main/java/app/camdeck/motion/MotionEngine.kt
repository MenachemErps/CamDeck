package app.camdeck.motion

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.graphics.asImageBitmap
import app.camdeck.AppState
import app.camdeck.player.CameraSession
import app.camdeck.player.LiveSessions
import app.camdeck.protect.Detection
import app.camdeck.protect.DetectionFocus
import app.camdeck.protect.Focus
import app.camdeck.protect.ProtectPrefs
import app.camdeck.util.DebugArea
import app.camdeck.util.DebugLog
import app.camdeck.util.EventLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Movement detection for cameras that aren't UniFi Protect, run on this tablet.
 *
 * Off unless a camera's switch is on in Settings: until then nothing here runs at all. For each switched-on camera that
 * is on screen, every [MotionCamera.everyMs] it copies a small picture from the player's video surface ([FrameGrabber]),
 * hands it to [MotionAnalyzer] and, when it sees movement in a zone or something crossing the line, adds a detection to
 * the strip ([LocalMotion]). The video itself is never touched.
 *
 * Optional, each with its own switch (Settings \u2192 Cameras \u2192 What moved, [MotionAiConfig], all off by default): the detection can be
 * named (Person, Animal, Vehicle: [DetectionLabeler]), its small picture can zoom onto the movement ([CropMath]), a movement that
 * is only plants, shadows or objects can be ignored, animals are hidden unless "Show animals" is on (an animal guess also has to be sure
 * enough, [MotionAiConfig.animalPercent]), and vehicles can be hidden ("Show vehicles", on by default). ML Kit is shown only the camera's
 * look area ([MotionCamera.lookArea], [LookArea]): the boxes drawn for it, else the zones, else the whole picture. Every one of them fails
 * open: if naming can't be done the detection is added as plain "Motion", exactly as without the switches. An ignored movement does not
 * start the quiet time (only a detection that was added does), so a person arriving right after a shadow, an animal or a car is still
 * reported; it only waits [IGNORED_RETRY_MS] so the same moving branch isn't looked at on every check.
 *
 * For a "Line crossed" detection the box (zoom and what ML Kit looks at) is the one around the thing that crossed
 * ([MotionResult.lineBox]), not the one around what moves inside the zones.
 *
 * Timing: the quiet times, the preview picture and the pruning are timed with the uptime clock (SystemClock.elapsedRealtime), which
 * never jumps. Before, they used the wall clock, so setting the tablet's clock back (or a network time correction) could hold every
 * detection back until the clock caught up (review ME-1). A detection's own time, shown in the strip, is still the wall clock.
 *
 * Staying safe:
 *  - everything runs in its own coroutine scope with a handler that only logs, so nothing here can crash the app;
 *  - every check is wrapped: an error is logged and counted, and five in a row stop detection for that camera (the
 *    status line in Settings says so; switching it off and on again starts it afresh);
 *  - a picture that can't be read (some tablets don't allow it) slows the checks to one every 30 s instead of retrying hard;
 *  - the checks slow down by themselves when one takes long (the wait is at least four times what the last one cost);
 *  - it waits while the app is in the background, the camera isn't live or the camera isn't on screen.
 *
 * With "Movement detection on this tablet" switched on in Settings \u2192 Diagnostics \u2192 More logging ([DebugLog]), it also writes why checks
 * wait, a summary every 30 seconds, lighting changes, movement held back by the quiet time, and every detection. Off, that costs a
 * handful of additions per check.
 */
object MotionEngine {
    private const val TAG = "Motion"
    private const val GRID_W = 160
    private const val PICTURE_W = 480
    private const val LINE_COOLDOWN_MS = 4_000L
    private const val PREVIEW_EVERY_MS = 60_000L
    private const val PRUNE_EVERY_MS = 60_000L
    private const val MAX_ERRORS_IN_A_ROW = 5
    private const val SLOW_AFTER_FAILS = 10
    private const val SLOW_WAIT_MS = 30_000L
    private const val MAX_WAIT_MS = 4_000L
    private const val BEAT_MS = 30_000L
    private const val LINE_LABEL = "Line crossed"

    /** "Never" on the uptime clock: far enough back that any quiet time has passed, even right after the tablet started. */
    private const val NEVER = Long.MIN_VALUE / 4

    /** After an ignored movement the next one may be looked at this long after it, not after the whole quiet time. */
    private const val IGNORED_RETRY_MS = 3_000L

    private val escaped = CoroutineExceptionHandler { _, e -> EventLog.log(TAG, "Unexpected error: " + e.javaClass.simpleName) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + escaped)

    // Main thread only (called from composition effects).
    private val jobs = HashMap<String, Job>()
    private val users = HashMap<String, Int>()

    /** How many movements have been ignored since the app started, so the log says it once and then now and then. Main thread only. */
    private var ignoredCount = 0

    /** The same for animals that were left out because "Show animals" is off. Main thread only. */
    private var animalsIgnored = 0

    /** The same for vehicles that were left out because "Show vehicles" is off. Main thread only. */
    private var vehiclesIgnored = 0

    /**
     * Starts watching [cameraId] (once, however many tiles ask) and returns the function that stops asking. The last one
     * to stop ends the watching. Never throws.
     */
    fun attach(app: Context, cameraId: String): () -> Unit {
        try {
            MotionAiPrefs.load()
            users[cameraId] = (users[cameraId] ?: 0) + 1
            if (jobs[cameraId]?.isActive != true) {
                jobs[cameraId] = scope.launch { runCamera(app, cameraId) }
                DebugLog.d(DebugArea.MOTION) { "Camera " + cameraId.take(8) + ": detection started" }
            }
        } catch (e: Throwable) {
            EventLog.log(TAG, "Couldn't start: " + e.javaClass.simpleName)
        }
        var done = false
        return {
            if (!done) {
                done = true
                val left = (users[cameraId] ?: 1) - 1
                if (left <= 0) {
                    users.remove(cameraId)
                    jobs.remove(cameraId)?.cancel()
                    LocalMotion.setStatus(cameraId, "")
                    DebugLog.d(DebugArea.MOTION) { "Camera " + cameraId.take(8) + ": detection stopped (no tile is showing it)" }
                } else {
                    users[cameraId] = left
                }
            }
        }
    }

    private fun clock(ms: Long): String = SimpleDateFormat("h:mm a", Locale.US).format(Date(ms))

    private suspend fun runCamera(app: Context, cameraId: String) {
        var analyzer: MotionAnalyzer? = null
        var errors = 0
        var grabFails = 0
        // On the uptime clock (ME-1).
        var lastZoneAt = NEVER
        var lastLineAt = NEVER
        var lastPreviewAt = NEVER
        var lastPruneAt = NEVER
        var lastEvent = ""
        var wait = 500L
        // For the optional detailed log: why checks are waiting, and a summary every 30 seconds.
        var lastWhy = ""
        var beatAt = SystemClock.elapsedRealtime()
        var beatChecks = 0
        var beatCost = 0L
        var beatMax = 0L
        var beatChanged = 0f
        while (currentCoroutineContext().isActive) {
            val cfg = LocalMotionPrefs.config.value[cameraId] ?: MotionCamera()
            if (!cfg.enabled) {
                LocalMotion.setStatus(cameraId, "")
                return
            }
            delay(wait)
            wait = cfg.everyMs.toLong()
            try {
                if (!AppState.activityStarted.value) {
                    LocalMotion.setStatus(cameraId, "Paused while the app is in the background")
                    if (lastWhy != "background") {
                        lastWhy = "background"
                        DebugLog.d(DebugArea.MOTION) { "Camera " + cameraId.take(8) + ": checks wait, the app is in the background" }
                    }
                    wait = 2_000L
                    continue
                }
                val session = LiveSessions.pick(cameraId)
                if (session == null) {
                    LocalMotion.setStatus(cameraId, "Waiting for a live picture from the camera")
                    analyzer?.reset()
                    if (lastWhy != "nolive") {
                        lastWhy = "nolive"
                        DebugLog.d(DebugArea.MOTION) {
                            "Camera " + cameraId.take(8) + ": checks wait, there is no live picture on screen (the camera isn't playing, isn't live yet, or isn't on the home screen)"
                        }
                    }
                    wait = 2_000L
                    continue
                }
                val t0 = SystemClock.elapsedRealtime()
                val grab = FrameGrabber.grab(session.player.view, GRID_W)
                val bmp = grab.bitmap
                if (bmp == null) {
                    grabFails++
                    LocalMotion.setStatus(cameraId, "Can't read the picture: " + grab.error)
                    if (grabFails == SLOW_AFTER_FAILS) {
                        EventLog.log(TAG, session.camera.name + ": can't read the picture (" + grab.error + "); checking less often")
                    }
                    if (lastWhy != "grab") {
                        lastWhy = "grab"
                        DebugLog.d(DebugArea.MOTION) { session.camera.name + ": the picture couldn't be read (" + grab.error + "); fails in a row: " + grabFails }
                    }
                    wait = if (grabFails >= SLOW_AFTER_FAILS) SLOW_WAIT_MS else 1_000L
                    continue
                }
                if (grabFails > 0) {
                    DebugLog.d(DebugArea.MOTION) { session.camera.name + ": the picture can be read again after " + grabFails + " failed tries" }
                }
                grabFails = 0
                if (lastWhy.isNotEmpty()) {
                    DebugLog.d(DebugArea.MOTION) { session.camera.name + ": checking again (it was waiting: " + lastWhy + ")" }
                    lastWhy = ""
                }
                val w = bmp.width
                val h = bmp.height
                val luma = FrameGrabber.luma(bmp)
                bmp.recycle()
                val a = analyzer?.takeIf { it.w == w && it.h == h } ?: MotionAnalyzer(w, h).also { analyzer = it }
                val params = cfg.toParams(w, h)
                val clockMs = SystemClock.elapsedRealtime()

                // The box around the movement costs one more pass over the grid, so it is only asked for when a detection could be
                // reported this check and something will use it.
                val ai = MotionAiPrefs.config.value
                val canZone = clockMs - lastZoneAt >= cfg.cooldownSec * 1000L
                val canLine = clockMs - lastLineAt >= LINE_COOLDOWN_MS
                val wantBox = (canZone || canLine) && (ai.crop || ai.tag)
                val r = withContext(Dispatchers.Default) { a.step(luma, params, clockMs, wantBox) }
                if (r.lightChange) {
                    DebugLog.d(DebugArea.MOTION) {
                        session.camera.name + ": a lighting change (" + "%.0f".format(r.changedRatio * 100) + "% of the picture changed at once); the background is reset and nothing is reported for a few checks"
                    }
                }

                // The detection's own time (shown in the strip) is the wall clock; every wait is on the uptime clock (ME-1).
                val wall = System.currentTimeMillis()
                val mono = SystemClock.elapsedRealtime()
                var label: String? = null
                if (r.crossing != 0 && mono - lastLineAt >= LINE_COOLDOWN_MS) {
                    label = LINE_LABEL
                } else if (r.zoneActive && mono - lastZoneAt >= cfg.cooldownSec * 1000L) {
                    label = "Motion"
                }
                if (label == null && (r.zoneActive || r.crossing != 0)) {
                    DebugLog.d(DebugArea.MOTION) {
                        session.camera.name + ": movement seen (" + "%.1f".format(r.zoneRatio * 100) + "% of the watched area) but it is within the quiet time"
                    }
                }
                if (label != null) {
                    val line = label == LINE_LABEL
                    // A crossing zooms onto (and shows ML Kit) what crossed; zone movement onto what moved inside the zones.
                    val box = if (line) r.lineBox ?: r.box else r.box
                    val added = report(app, session, cameraId, label, wall, box, cfg.lookArea())
                    val quiet = if (line) LINE_COOLDOWN_MS else cfg.cooldownSec * 1000L
                    // A detection that was added starts its quiet time. One that was ignored (only plants, shadows or objects, an animal
                    // while animals are off, or a vehicle while vehicles are off) does not: the next movement, after a short pause, may be a
                    // person and must not be held back.
                    val stamp = if (added) mono else mono - quiet + IGNORED_RETRY_MS
                    if (line) lastLineAt = stamp else lastZoneAt = stamp
                    if (added) lastEvent = label + " " + clock(wall)
                }
                if (mono - lastPreviewAt >= PREVIEW_EVERY_MS) {
                    lastPreviewAt = mono
                    savePreview(app, session, cameraId)
                }
                if (mono - lastPruneAt >= PRUNE_EVERY_MS) {
                    lastPruneAt = mono
                    LocalMotion.prune(ProtectPrefs.config.value.keepMinutes)
                }
                LocalMotion.setStatus(cameraId, if (lastEvent.isEmpty()) "Watching" else "Watching. Last: " + lastEvent)
                errors = 0
                val cost = SystemClock.elapsedRealtime() - t0
                wait = maxOf(cfg.everyMs.toLong(), minOf(MAX_WAIT_MS, cost * 4))

                // The 30-second summary for the detailed log (the counting is a few additions; the line is built only when it is on).
                beatChecks++
                beatCost += cost
                if (cost > beatMax) beatMax = cost
                if (r.changedRatio > beatChanged) beatChanged = r.changedRatio
                val tNow = SystemClock.elapsedRealtime()
                if (tNow - beatAt >= BEAT_MS) {
                    DebugLog.d(DebugArea.MOTION) {
                        session.camera.name + ": last " + (tNow - beatAt) / 1000 + " s: " + beatChecks + " checks, average " + beatCost / beatChecks +
                            " ms, slowest " + beatMax + " ms, most changed " + "%.1f".format(beatChanged * 100) + "% of the picture; the next check in " + wait + " ms"
                    }
                    beatAt = tNow
                    beatChecks = 0
                    beatCost = 0L
                    beatMax = 0L
                    beatChanged = 0f
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                errors++
                EventLog.log(TAG, "A check failed: " + t.javaClass.simpleName + " (" + errors + " in a row)")
                if (errors >= MAX_ERRORS_IN_A_ROW) {
                    LocalMotion.setStatus(cameraId, "Stopped after repeated errors. Switch it off and on again in Settings.")
                    EventLog.log(TAG, "Movement detection stopped for this camera after repeated errors")
                    return
                }
                wait = 2_000L
            }
        }
    }

    /** Logs a left-out movement once and then every 25th time in the event log, and every time in the detailed log. Returns the new count. */
    private fun noteLeftOut(camera: String, count: Int, why: String): Int {
        val next = count + 1
        if (next == 1 || next % 25 == 0) EventLog.log(TAG, camera + ": movement left out (" + why + "); " + next + " so far")
        DebugLog.d(DebugArea.MOTION) { camera + ": movement left out (" + why + "); " + next + " so far" }
        return next
    }

    /**
     * Adds the detection to the strip with a bigger picture of the moment and returns true. With "What moved" on, it is also named, and
     * its thumbnail can zoom onto the movement ([box] is the analyzer's box around it). ML Kit is shown only [look], the camera's look area
     * ([LookArea]; empty = the whole picture). Naming never stops a detection by itself: a look that can't be done leaves it as plain
     * "Motion". The detection waits for the look (at most a few seconds) only when the look can drop it ([MotionAiConfig.waitsForLook]): a
     * movement that is only plants, shadows or objects ("ignore ..." on), an animal while "Show animals" is off, or a vehicle while "Show
     * vehicles" is off. Only a clear answer drops it, returning false. An animal guess counts only when it is at least as sure as the
     * percentage chosen.
     */
    private suspend fun report(
        app: Context, session: CameraSession, cameraId: String, label: String, at: Long, box: FloatArray?, look: List<MotionZone>,
    ): Boolean {
        val ai = MotionAiPrefs.config.value
        val pic: Bitmap? = FrameGrabber.grab(session.player.view, PICTURE_W).bitmap
        val focus: Focus? = if (pic != null) CropMath.focus(box, pic.width, pic.height) else null
        val id = "local-" + UUID.randomUUID()
        DebugLog.d(DebugArea.MOTION) {
            session.camera.name + ": reporting '" + label + "'; box " + (box?.joinToString(",") { "%.2f".format(it) } ?: "none") +
                "; zoom " + (if (focus != null) "yes" else "no") + "; picture " + (if (pic != null) pic.width.toString() + "x" + pic.height else "none") +
                "; look area " + (if (look.isEmpty()) "the whole picture" else look.size.toString() + " box(es)")
        }
        var title = label
        var person = false
        if (ai.waitsForLook && pic != null) {
            val kind = DetectionLabeler.kindOf(app, pic, focus, ai.animalMin, look)
            if (ai.keepOnlyAlive && kind == DetectionKinds.Kind.OTHER) {
                ignoredCount = noteLeftOut(session.camera.name, ignoredCount, "only plants, shadows or objects in it")
                return false
            }
            if (!ai.animals && kind == DetectionKinds.Kind.ANIMAL) {
                animalsIgnored = noteLeftOut(session.camera.name, animalsIgnored, "an animal at " + ai.animalPercent + "% or more, and Show animals is off")
                return false
            }
            if (!ai.vehicles && kind == DetectionKinds.Kind.VEHICLE) {
                vehiclesIgnored = noteLeftOut(session.camera.name, vehiclesIgnored, "a vehicle, and Show vehicles is off")
                return false
            }
            title = DetectionKinds.title(label, kind)
            person = kind == DetectionKinds.Kind.PERSON
        }
        if (ai.crop) DetectionFocus.put(id, focus)
        val d = Detection(
            id = id,
            cameraId = LocalMotion.detectionCameraId(cameraId),
            cameraName = session.camera.name,
            label = title,
            person = person,
            at = at,
            image = pic?.asImageBitmap(),
            imageFailed = pic == null,
        )
        LocalMotion.add(d, ProtectPrefs.config.value.keepMinutes)
        EventLog.log(TAG, session.camera.name + ": " + title)
        if (ai.tag && !ai.waitsForLook && pic != null) nameLater(app, id, label, pic, focus, ai.animalMin, look)
        return true
    }

    /** Names an already shown detection a moment later, so the strip never waits for it. A look that can't be done changes nothing. */
    private fun nameLater(app: Context, id: String, label: String, pic: Bitmap, focus: Focus?, animalMin: Float, look: List<MotionZone>) {
        scope.launch {
            try {
                val kind = DetectionLabeler.kindOf(app, pic, focus, animalMin, look) ?: return@launch
                val title = DetectionKinds.title(label, kind)
                if (title == label) return@launch
                LocalMotion.update(id) { it.copy(label = title, person = kind == DetectionKinds.Kind.PERSON) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * A small picture for the zone editor in Settings, kept as a file so it is there after a restart. It is written to a file of its
     * own and then renamed, so the editor, which looks for it every few seconds, never reads half of it.
     */
    private suspend fun savePreview(app: Context, session: CameraSession, cameraId: String) {
        val pic = FrameGrabber.grab(session.player.view, PICTURE_W).bitmap ?: return
        withContext(Dispatchers.IO) {
            val target = LocalMotion.previewFile(app, cameraId)
            val tmp = File(target.parentFile, target.name + ".tmp")
            try {
                tmp.outputStream().use { pic.compress(Bitmap.CompressFormat.JPEG, 70, it) }
                if (!tmp.renameTo(target)) tmp.delete()
            } catch (_: Exception) {
                try { tmp.delete() } catch (_: Exception) {}
            } finally {
                pic.recycle()
            }
        }
    }
}
