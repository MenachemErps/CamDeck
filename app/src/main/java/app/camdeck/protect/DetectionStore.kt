package app.camdeck.protect

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.camdeck.motion.LocalMotion
import app.camdeck.util.DebugArea
import app.camdeck.util.DebugLog
import app.camdeck.util.EventLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Keeps the recent detections (UniFi and the tablet's own) across restarts and updates: the list as a small index and each
 * picture as a small JPEG, in the app's cache folder (so they are never part of Android's cloud backup; Android may clear
 * that folder if the tablet runs very low on storage, and then the strip simply starts empty). At start the saved ones that
 * are still within the "keep for" time (up to 24 hours) are put back in the strip; after that the files mirror the strip.
 *
 * Only as many as the strip can show are kept: per camera the newest "Most shown at once" (2 to 30) plus 2 ([DetectionIndex.perCamera]),
 * and never more than [DetectionIndex.ABS_MAX] (120) in all. Older ones and their pictures are deleted at the next pass. At roughly 40 to
 * 120 KB a picture that is at most about 5 to 15 MB (an estimate, not measured on the tablet). A detection's name (Person, Animal, ...) is
 * saved with it, and so is the part of the picture its small thumbnail zooms onto ([DetectionFocus]).
 * With one picture per visit chosen (Settings \u2192 Cameras \u2192 UniFi detections, [DetectionGrouping]) only the one that is shown is kept, and
 * the count is of visits, the same as the strip's. A chosen detection that has no picture of its own is saved with its neighbour's, the
 * same as the strip shows it ([collapseDetections]).
 *
 * Built so that it cannot hurt anything else:
 *  - it runs in its own scope on [Dispatchers.IO] with a handler that only logs, never on the main thread;
 *  - it does nothing at all unless UniFi detections or movement detection is on (and removes what it saved when both are off);
 *  - it only reads what the strip already holds in memory: it opens no connection and asks nothing of the camera or console;
 *  - changes are written after two quiet seconds, so a burst of detections is one write; a picture is written once, to a
 *    temporary file and then renamed, so a half-written file is never read; the index likewise;
 *  - every step is caught (including running out of memory or disk): a picture that can't be saved is simply left out;
 *  - after [MAX_BAD_PASSES] passes in a row where nothing could be written, it stops and says so in Diagnostics (switching the
 *    detection feature off and on starts it again), so a full disk can't make it retry forever;
 *  - a damaged index or picture is skipped; a missing or unreadable folder means an empty strip, as before;
 *  - at start it reads the newest first and stops when the pictures reach the memory budget ([DetectionLimits.MEMORY_BUDGET_BYTES]), so a
 *    full day of saved detections can't fill the tablet's memory the moment the app starts; pictures are read at 565 (two bytes a pixel).
 *
 * Saved pictures are the ones already on screen (at most about 960 px wide), compressed to JPEG quality 80.
 *
 * With "UniFi detection strip" switched on in Settings > Diagnostics > More logging ([DebugLog]), each save pass and the restore at start
 * are written with their numbers. Off, that costs nothing.
 */
object DetectionStore {
    private const val TAG = "Detections"
    private const val DIR = "detections"
    private const val SETTLE_MS = 2_000L
    private const val MAX_BAD_PASSES = 5
    private const val JPEG_QUALITY = 80
    private const val MAX_FILE_BYTES = 2_000_000L

    private val handler = CoroutineExceptionHandler { _, t -> EventLog.log(TAG, "Unexpected error: " + t.javaClass.simpleName) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + handler)
    private var job: Job? = null
    @Volatile private var badPasses = 0

    /** The picture that was last saved for each detection, so an unchanged picture isn't compressed and written again. */
    private val savedRef = ConcurrentHashMap<String, ImageBitmap>()

    private fun dir(app: Context, create: Boolean): File? = try {
        val d = File(app.cacheDir, DIR)
        if (d.isDirectory || (create && d.mkdirs())) d else null
    } catch (_: Throwable) {
        null
    }

    /** Restores what was saved, then keeps the files in step with the strip. Safe to call again; never throws. */
    @Synchronized
    fun start(context: Context) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        badPasses = 0
        job = scope.launch {
            val me = currentCoroutineContext()[Job]
            try {
                restore(app)
                combine(ProtectEvents.detections, LocalMotion.detections) { a, b -> a + b }.collectLatest { all ->
                    delay(SETTLE_MS)
                    // A write that has begun is finished, so no half-written file is left; only the wait above is cut short.
                    withContext(NonCancellable) { pass(app, all) }
                    if (badPasses >= MAX_BAD_PASSES) {
                        EventLog.log(TAG, "Saving detections stopped after repeated errors; switch detections off and on again to retry")
                        me?.cancel()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                EventLog.log(TAG, "Saving detections stopped: " + t.javaClass.simpleName)
            }
        }
    }

    /** Both detection features are off: stop and delete what was saved. Never throws. */
    @Synchronized
    fun discard(context: Context) {
        job?.cancel()
        job = null
        val app = context.applicationContext
        scope.launch {
            try {
                savedRef.clear()
                DetectionFocus.clear()
                dir(app, create = false)?.deleteRecursively()
            } catch (_: Throwable) {
            }
        }
    }

    // ------------------------------------------------------------------ restoring

    private suspend fun restore(app: Context) {
        try {
            val d = dir(app, create = false) ?: return
            val index = File(d, DetectionIndex.INDEX_NAME)
            if (!index.isFile || index.length() > DetectionIndex.MAX_INDEX_BYTES) return
            val cfg = ProtectPrefs.config.value
            // Newest first.
            val items = DetectionIndex.keep(
                DetectionIndex.decode(index.readText()), System.currentTimeMillis(), cfg.keepMinutes, DetectionIndex.perCamera(cfg.maxShown)
            )
            DebugLog.d(DebugArea.STRIP) { "Restore: " + items.size + " saved detection(s) are within the keep time" }
            val fromProtect = ArrayList<Detection>()
            val fromTablet = ArrayList<Detection>()
            var used = 0L
            var stoppedAt = -1
            for ((i, s) in items.withIndex()) {
                currentCoroutineContext().ensureActive()
                val det = load(d, s)
                val bytes = pictureBytes(det.image)
                // The newest first: once the pictures reach the memory budget the rest, which are older, are left out.
                if (i > 0 && used + bytes > DetectionLimits.MEMORY_BUDGET_BYTES) {
                    savedRef.remove(s.id)
                    stoppedAt = i
                    break
                }
                used += bytes
                if (s.cameraId.startsWith(LocalMotion.ID_PREFIX)) fromTablet += det else fromProtect += det
            }
            ProtectEvents.restore(fromProtect)
            LocalMotion.restore(fromTablet)
            val restored = fromProtect.size + fromTablet.size
            if (restored > 0) EventLog.log(TAG, "Restored " + restored + " saved detection(s)")
            if (stoppedAt >= 0) {
                EventLog.log(TAG, "Restoring stopped at the memory limit: " + restored + " of " + items.size + " saved detections (the newest) were put back")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            EventLog.log(TAG, "Couldn't restore saved detections: " + t.javaClass.simpleName)
        }
    }

    /** One saved detection as the strip uses it, its picture read at 565. A picture that is missing or can't be read becomes the placeholder. */
    private fun load(d: File, s: SavedDetection): Detection {
        var img: ImageBitmap? = null
        if (s.picture) {
            val f = File(d, DetectionIndex.fileName(s.id) + ".jpg")
            img = try {
                if (f.isFile && f.length() in 1..MAX_FILE_BYTES) {
                    val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
                    BitmapFactory.decodeFile(f.path, opts)?.asImageBitmap()
                } else {
                    null
                }
            } catch (_: Throwable) {
                null
            }
            if (img != null) savedRef[s.id] = img
            else DebugLog.d(DebugArea.STRIP) { "Restore: the picture of " + s.id.take(8) + " couldn't be read" }
        }
        DetectionFocus.put(s.id, s.focus)
        return Detection(s.id, s.cameraId, s.cameraName, s.label, s.person, s.at, image = img, imageFailed = img == null)
    }

    // ------------------------------------------------------------------ saving

    /** Makes the folder match [all]: the newest within the keep time and the per-camera limit, their pictures, the index; deletes the rest. Never throws. */
    private fun pass(app: Context, all: List<Detection>) {
        try {
            val d = dir(app, create = true)
            if (d == null) {
                DebugLog.d(DebugArea.STRIP) { "Save pass: the folder couldn't be made or opened" }
                badPasses++
                return
            }
            val cfg = ProtectPrefs.config.value
            val start = DetectionIndex.windowStart(System.currentTimeMillis(), cfg.keepMinutes)
            val inWindow = all.filter { it.at >= start && DetectionIndex.fileName(it.id).isNotEmpty() }
                .sortedByDescending { it.at }.distinctBy { it.id }
            // One picture per visit (UniFi detections only): the same rule the strip uses, applied before the count, so what is kept
            // is what is shown and the number is of visits. A chosen detection without a picture takes its neighbour's, as in the strip.
            DetectionGroupPrefs.load()
            val unifi = inWindow.filter { !it.cameraId.startsWith(LocalMotion.ID_PREFIX) }
            val tablet = inWindow.filter { it.cameraId.startsWith(LocalMotion.ID_PREFIX) }
            val grouped = collapseDetections(unifi, DetectionGroupPrefs.mode.value, DetectionGroupPrefs.windowSec.value)
            // Only those whose picture has arrived or finally failed; one still loading is saved at a later pass.
            val candidates = (grouped + tablet).filter { it.image != null || it.imageFailed }.sortedByDescending { it.at }
            val kept = DetectionIndex.newestPerCamera(
                candidates, DetectionIndex.perCamera(cfg.maxShown), DetectionIndex.ABS_MAX, { it.cameraId }, { it.at }
            )
            var tried = 0
            var wrote = 0
            val saved = ArrayList<SavedDetection>(kept.size)
            for (det in kept) {
                var picture = false
                val img = det.image
                if (img != null) {
                    val f = File(d, DetectionIndex.fileName(det.id) + ".jpg")
                    if (savedRef[det.id] === img && f.isFile && f.length() > 0) {
                        picture = true
                    } else {
                        tried++
                        picture = writeJpeg(img, f)
                        if (picture) wrote++
                    }
                    if (picture) savedRef[det.id] = img else savedRef.remove(det.id)
                }
                saved += SavedDetection(det.id, det.cameraId, det.cameraName, det.label, det.person, det.at, picture, DetectionFocus.of(det.id))
            }
            DebugLog.d(DebugArea.STRIP) {
                "Save pass: " + all.size + " in memory, " + inWindow.size + " within the keep time, " + grouped.size + " UniFi after '" +
                    DetectionGroupPrefs.mode.value.key + "' grouping, " + candidates.size + " ready, kept " + kept.size + "; pictures tried " + tried + ", written " + wrote
            }
            savedRef.keys.retainAll(kept.map { it.id }.toSet())
            if (!writeIndex(d, saved)) {
                badPasses++
                return
            }
            for (name in DetectionIndex.orphans(d.list()?.toList().orEmpty(), saved)) {
                try {
                    File(d, name).delete()
                } catch (_: Throwable) {
                }
            }
            if (tried > 0 && wrote == 0) badPasses++ else badPasses = 0
        } catch (t: Throwable) {
            if (++badPasses == 1) EventLog.log(TAG, "Couldn't save detections: " + t.javaClass.simpleName)
        }
    }

    /** The picture as a JPEG, written to a temporary file and then renamed. False when it couldn't be saved. */
    private fun writeJpeg(img: ImageBitmap, target: File): Boolean {
        val tmp = File(target.parentFile, target.name + ".tmp")
        return try {
            val bmp = img.asAndroidBitmap()
            if (bmp.isRecycled) return false
            FileOutputStream(tmp).use { out ->
                if (!bmp.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) throw IOException("compress failed")
            }
            if (tmp.renameTo(target)) {
                true
            } else {
                tmp.delete()
                false
            }
        } catch (_: Throwable) {
            try {
                tmp.delete()
            } catch (_: Throwable) {
            }
            false
        }
    }

    private fun writeIndex(d: File, items: List<SavedDetection>): Boolean {
        val target = File(d, DetectionIndex.INDEX_NAME)
        val tmp = File(d, DetectionIndex.INDEX_NAME + ".tmp")
        return try {
            tmp.writeText(DetectionIndex.encode(items))
            if (tmp.renameTo(target)) {
                true
            } else {
                tmp.delete()
                false
            }
        } catch (_: Throwable) {
            try {
                tmp.delete()
            } catch (_: Throwable) {
            }
            false
        }
    }
}
