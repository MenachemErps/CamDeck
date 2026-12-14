package app.camdeck.motion

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import app.camdeck.info.LabelText
import app.camdeck.protect.Focus
import app.camdeck.util.DebugArea
import app.camdeck.util.DebugLog
import app.camdeck.util.EventLog
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.MlKit
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeler
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Looks at the picture of a movement found on this tablet with Google ML Kit's image labeling (the model already bundled for the
 * Photo check; nothing new is added to the app) and says whether a person, an animal or a vehicle is in it ([DetectionKinds]).
 * Used only while "Tell what moved" is switched on (Settings \u2192 Cameras \u2192 What moved). Nothing leaves the tablet.
 *
 * What it is shown ([LookArea]): the moving part (the zoom part, or the whole picture when there is none), cut down to the camera's look area,
 * with everything outside the look area painted grey. Image labeling names everything in the picture, so before this a person at the door was
 * often called "Car" because the road was in the same picture. When the movement is entirely outside the look area, or what is left is too
 * small, there is no look (null: the detection stays plain Motion).
 *
 * ML Kit gives every guess a confidence and this accepts anything from [THRESHOLD] (45%) up. An animal guess has to be at least as sure as the
 * percentage chosen in Settings (`animalMin`) to count as an animal ([DetectionKinds.classify]); 45% was low enough for a shadow or a night picture
 * to be called an animal.
 *
 * Built so that it cannot hurt anything else:
 *  - one look at a time; a look that finds another one running is skipped (null), never queued, so the detector can't pile up work;
 *  - a look has [WAIT_MS] to answer and the answer is null ("couldn't tell") on a timeout, an error, running out of memory or
 *    when it has switched itself off, and every caller treats null as "keep the detection as it is";
 *  - the model is loaded for one look and closed right after, so it doesn't sit in the tablet's memory;
 *  - [MAX_FAILS] failures in a row switch it off until the setting is turned on again ([reset]), so a broken model can't be retried
 *    for ever;
 *  - the picture it was given is never recycled or changed (the detection still shows it); only its own copies (the piece, the grey-painted
 *    piece) are freed. The cutting and painting run off the main thread, on a picture of at most 480 pixels.
 *
 * Speed: Google gives no figures for ML Kit labeling, so it is timed here. The first looks and any slow one are written to
 * Settings \u2192 Diagnostics, and [line] (shown under the switch in Settings) holds the latest result and the average. With "Movement
 * detection on this tablet" switched on in More logging ([DebugLog]), every look is written, with its time, and so is every skipped one.
 */
object DetectionLabeler {
    private const val TAG = "Motion"
    private const val THRESHOLD = 0.45f
    private const val WAIT_MS = 4_000L
    private const val MAX_FAILS = 5
    private const val LOG_FIRST = 8
    private const val SLOW_MS = 1_500L

    private val lock = Mutex()
    @Volatile private var started = false
    @Volatile private var fails = 0
    @Volatile private var off = false
    private var looks = 0
    private var totalMs = 0L

    private val _line = MutableStateFlow("")

    /** The latest look in words, with its time, for Settings. Empty until the first one. */
    val line: StateFlow<String> = _line

    /** Called when the switch is turned on: forget earlier failures and start counting afresh. */
    fun reset() {
        fails = 0
        off = false
    }

    private fun start(context: Context) {
        if (started) return
        try {
            MlKit.initialize(context.applicationContext)
        } catch (_: IllegalStateException) {
            // Already set up.
        }
        started = true
    }

    /** The part of [b] that [r] (x1, y1, x2, y2 as fractions) names, as a bitmap. It can be [b] itself when [r] covers all of it. */
    private fun cropOf(b: Bitmap, r: FloatArray): Bitmap {
        if (b.width < 2 || b.height < 2) return b
        val x = (r[0] * b.width).toInt().coerceIn(0, b.width - 1)
        val y = (r[1] * b.height).toInt().coerceIn(0, b.height - 1)
        val w = ((r[2] - r[0]) * b.width).toInt().coerceIn(1, b.width - x)
        val h = ((r[3] - r[1]) * b.height).toInt().coerceIn(1, b.height - y)
        return Bitmap.createBitmap(b, x, y, w, h)
    }

    /** What is shown to ML Kit: [own] is a bitmap made here (freed after the look) or null to look at the picture itself; [skip]: no look. */
    private class Prepared(val own: Bitmap?, val skip: Boolean, val why: String = "")

    /** Cuts out [plan]'s region and paints everything outside its look-area boxes grey. Never changes [picture]. */
    private fun prepare(picture: Bitmap, plan: LookArea.Plan): Prepared {
        val r = plan.region
        val piece = if (r != null) cropOf(picture, r) else picture
        if (plan.boxes.isEmpty()) return Prepared(if (piece !== picture) piece else null, false)
        val w = piece.width
        val h = piece.height
        if (w < LookArea.MIN_SIDE_PX || h < LookArea.MIN_SIDE_PX) {
            if (piece !== picture) piece.recycle()
            return Prepared(null, true, "the part of the look area with the movement is only " + w + "x" + h + " pixels")
        }
        val px = IntArray(w * h)
        piece.getPixels(px, 0, w, 0, 0, w, h)
        if (piece !== picture) piece.recycle()
        val visible = LookArea.mask(px, w, h, plan.boxes)
        if (!LookArea.worthLooking(visible, w, h)) {
            return Prepared(null, true, "almost nothing of the look area is in the moving part")
        }
        return Prepared(Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888), false)
    }

    /**
     * What kind of thing moved in [picture] (looking only at [focus] when there is one, and only at [look], the camera's look area, when it has
     * one), or null when it couldn't be told. An animal guess counts only when its confidence is at least [animalMin] (0 to 1; 0 counts every
     * one). Never throws except to cancel.
     */
    suspend fun kindOf(
        context: Context,
        picture: Bitmap,
        focus: Focus?,
        animalMin: Float = 0f,
        look: List<MotionZone> = emptyList(),
    ): DetectionKinds.Kind? {
        if (off) {
            DebugLog.d(DebugArea.MOTION) { "A look was skipped: naming switched itself off after repeated errors" }
            return null
        }
        if (!lock.tryLock()) {
            DebugLog.d(DebugArea.MOTION) { "A look was skipped: another look is still running" }
            return null
        }
        var labeler: ImageLabeler? = null
        var own: Bitmap? = null
        val t0 = SystemClock.elapsedRealtime()
        try {
            start(context)
            val plan = LookArea.plan(focus?.let { floatArrayOf(it.x1, it.y1, it.x2, it.y2) }, look)
            if (plan.skip) {
                DebugLog.d(DebugArea.MOTION) { "No look: the movement is outside the look area, so it stays plain Motion" }
                return null
            }
            val prepared = withContext(Dispatchers.Default) { prepare(picture, plan) }
            own = prepared.own
            if (prepared.skip) {
                DebugLog.d(DebugArea.MOTION) { "No look: " + prepared.why + ", so it stays plain Motion" }
                return null
            }
            val input: Bitmap = prepared.own ?: picture
            val l = ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(THRESHOLD).build())
            labeler = l
            val labels = withTimeoutOrNull(WAIT_MS) { l.process(InputImage.fromBitmap(input, 0)).awaitTask() }
            if (labels == null) {
                noteFailure("it took longer than " + WAIT_MS / 1000 + " s")
                return null
            }
            fails = 0
            val items = labels.map { it.text to it.confidence }
            val kind = DetectionKinds.classify(items, animalMin)
            note(items, kind, SystemClock.elapsedRealtime() - t0, plan.region != null, plan.boxes.isNotEmpty(), animalMin)
            return kind
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            noteFailure(t.javaClass.simpleName)
            return null
        } finally {
            try {
                labeler?.close()
            } catch (_: Throwable) {
            }
            try {
                val c = own
                if (c != null && c !== picture) c.recycle()
            } catch (_: Throwable) {
            }
            lock.unlock()
        }
    }

    private fun note(items: List<Pair<String, Float>>, kind: DetectionKinds.Kind, ms: Long, cropped: Boolean, masked: Boolean, animalMin: Float) {
        looks++
        totalMs += ms
        val text = LabelText.line(items.map { LabelText.Item(it.first, it.second) }, 4)
        _line.value = "Last look: " + text + " -> " + kind.name.lowercase() + " (" + ms + " ms; on average " + totalMs / looks + " ms over " + looks + " looks)"
        if (looks <= LOG_FIRST || ms > SLOW_MS) {
            EventLog.log(TAG, "Looked at a movement picture: " + text + " -> " + kind.name.lowercase() + " (" + ms + " ms)")
        }
        DebugLog.d(DebugArea.MOTION) {
            "Look " + looks + ": " + text + " -> " + kind.name.lowercase() + " in " + ms + " ms (" + (if (cropped) "a part of the picture" else "the whole picture") +
                (if (masked) ", only the look area" else "") +
                "; " + items.size + " label(s) at 45% or more; animal guesses under " + Math.round(animalMin * 100) + "% not counted)"
        }
    }

    private fun noteFailure(why: String) {
        fails++
        DebugLog.d(DebugArea.MOTION) { "A look failed (" + why + "); " + fails + " in a row" }
        if (fails == 1) EventLog.log(TAG, "Couldn't tell what moved: " + why)
        if (fails >= MAX_FAILS && !off) {
            off = true
            _line.value = "Stopped after repeated errors. Switch it off and on again in Settings."
            EventLog.log(TAG, "Telling what moved stopped after repeated errors; switch it off and on again to retry")
        }
    }

    private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { c ->
        addOnSuccessListener { if (c.isActive) c.resume(it) }
        addOnFailureListener { if (c.isActive) c.resumeWithException(it) }
        addOnCanceledListener { c.cancel() }
    }
}
