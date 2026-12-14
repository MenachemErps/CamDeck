package app.camdeck.info

import android.content.Context
import android.graphics.Bitmap
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.MlKit
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeler
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The optional photo check (Settings \u2192 Photos \u2192 Photo check): Google ML Kit's image labeling, with the model bundled in
 * the app, looks at each small thumbnail on the tablet and says whether it shows swimming, bathing and the like. Pictures
 * never leave the tablet for this (ML Kit only sends Google usage statistics about the feature itself).
 *
 * ML Kit gives back every label it is at least [FLOOR] sure of (ordinary ones too: a smile, a dog, a tree). [matches] decides from them
 * with the rules chosen in Settings ([PhotoRules], [PhotoCheckPrefs]) and the app remembers just the yes or no; [describe] returns all of
 * them, for the info line the photo viewer can show (Settings \u2192 Photos \u2192 Picture labels, see [PhotoLabels]).
 *
 * The model is a general one (about 400 everyday labels), not a nudity or bath detector: it describes the whole picture, so a close-up
 * with no tub in it can have no bath word at all. That is what the optional Bare skin rule is for, and why Hide and the private album stay.
 *
 * Off means off: ML Kit's automatic start-up is removed from the manifest, so nothing of it is set up, loaded or run until
 * the check is switched on and a photo list is actually being checked (or the picture labels are switched on and a picture's
 * info is opened). The labeler (and its model) is created for one batch of pictures and closed again right after
 * ([release]), so it doesn't sit in the tablet's memory.
 */
object PhotoGuard {
    /** Labels at or above this are returned by ML Kit; the user's own levels (higher) are applied on top. */
    private const val FLOOR = 0.3f

    private val lock = Mutex()
    private var labeler: ImageLabeler? = null
    @Volatile private var started = false

    private fun start(context: Context) {
        if (started) return
        try {
            MlKit.initialize(context.applicationContext)
        } catch (_: IllegalStateException) {
            // Already set up (for example if the start-up provider is present after all).
        }
        started = true
    }

    /** Why [bmp] is kept off under the rules chosen in Settings ([PhotoCheckPrefs]). Empty = fine to show. Throws if it couldn't check. */
    suspend fun matches(context: Context, bmp: Bitmap, minConfidence: Float): List<String> {
        PhotoCheckPrefs.load()
        return matches(context, bmp, minConfidence, PhotoCheckPrefs.config.value)
    }

    /**
     * Why [bmp] is kept off under [rules], with labels of (1) counting at or above [minConfidence] (0..1). Empty = fine to show. Throws if
     * it couldn't check.
     */
    suspend fun matches(context: Context, bmp: Bitmap, minConfidence: Float, rules: PhotoRules.Config): List<String> = lock.withLock {
        start(context)
        val l = labeler ?: ImageLabeling.getClient(
            ImageLabelerOptions.Builder().setConfidenceThreshold(FLOOR).build()
        ).also { labeler = it }
        val labels = l.process(InputImage.fromBitmap(bmp, 0)).awaitTask()
        PhotoRules.reasons(labels.map { PhotoRules.Label(it.index, it.text, it.confidence) }, minConfidence, rules)
    }

    /** Every label of [bmp] at or above [FLOOR], as (text, confidence 0..1), most sure first. Throws if it couldn't look. */
    suspend fun describe(context: Context, bmp: Bitmap): List<Pair<String, Float>> = lock.withLock {
        start(context)
        val l = labeler ?: ImageLabeling.getClient(
            ImageLabelerOptions.Builder().setConfidenceThreshold(FLOOR).build()
        ).also { labeler = it }
        l.process(InputImage.fromBitmap(bmp, 0)).awaitTask()
            .sortedByDescending { it.confidence }.map { it.text to it.confidence }
    }

    /** Closes the labeler so the model is unloaded until the next check. */
    suspend fun release() = lock.withLock {
        try { labeler?.close() } catch (_: Exception) {}
        labeler = null
    }

    private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { c ->
        addOnSuccessListener { if (c.isActive) c.resume(it) }
        addOnFailureListener { if (c.isActive) c.resumeWithException(it) }
        addOnCanceledListener { c.cancel() }
    }
}
