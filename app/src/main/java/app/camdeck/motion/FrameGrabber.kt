package app.camdeck.motion

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** A picture taken from the screen, or [error] saying in plain words why there isn't one. */
class GrabResult(val bitmap: Bitmap?, val error: String = "")

/**
 * Takes a small copy of the picture a player is already showing. The video isn't decoded a second time and no second
 * stream is opened: the cost is one copy of the video surface scaled down to [grab]'s width. Main thread only.
 *
 * Never throws: any problem comes back as a [GrabResult] with an error, so the caller can back off.
 *
 * PixelCopy needs Android 7; CamDeck itself needs Android 8 (minSdk 26), so it is always there and isn't checked for.
 *
 * Dec 17: the surface is checked before the bitmap is made, so a surface that isn't ready (the usual reason a grab fails, over and over, while
 * the camera is starting) allocates nothing, and a copy that failed gives its bitmap back at once. A copy that timed out still leaves its
 * bitmap to the garbage collector, because the copy may yet write into it.
 */
object FrameGrabber {
    private val main = Handler(Looper.getMainLooper())

    /** The video surface inside a player view (libVLC's layout and ExoPlayer's view both contain one). */
    fun findVideo(root: View): View? {
        if (root is SurfaceView || root is TextureView) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findVideo(root.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    suspend fun grab(root: View, outWidth: Int): GrabResult {
        return try {
            if (!root.isAttachedToWindow || !root.isShown) return GrabResult(null, "the camera isn't on screen")
            val v = findVideo(root) ?: return GrabResult(null, "no video surface found")
            if (v.width < 16 || v.height < 16) return GrabResult(null, "no picture yet")
            val ow = outWidth.coerceIn(32, 1280)
            val oh = (ow.toLong() * v.height / v.width).toInt().coerceIn(18, 1280)
            when (v) {
                is TextureView -> {
                    if (!v.isAvailable) return GrabResult(null, "the video surface isn't ready")
                    val out = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
                    v.getBitmap(out)
                    GrabResult(out)
                }
                is SurfaceView -> {
                    if (!v.holder.surface.isValid) return GrabResult(null, "the video surface isn't ready")
                    val out = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
                    // On a timeout the bitmap is left to the garbage collector: the copy may still be writing to it.
                    val code = withTimeoutOrNull(1_500L) { copy(v, out) } ?: return GrabResult(null, "the picture didn't arrive in time")
                    if (code == 0) {
                        GrabResult(out)
                    } else {
                        // The copy has finished (it reported a result), so nothing writes to the bitmap any more.
                        out.recycle()
                        GrabResult(null, copyError(code))
                    }
                }
                else -> GrabResult(null, "no video surface found")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            GrabResult(null, t.javaClass.simpleName)
        }
    }

    private suspend fun copy(v: SurfaceView, out: Bitmap): Int = suspendCancellableCoroutine { cont ->
        try {
            PixelCopy.request(v, out, { code -> if (cont.isActive) cont.resume(code) }, main)
        } catch (t: Throwable) {
            if (cont.isActive) cont.resume(-1)
        }
    }

    /** PixelCopy's own result codes: 1 unknown, 2 timeout, 3 no data yet, 4 source invalid, 5 destination invalid. */
    private fun copyError(code: Int): String = when (code) {
        2 -> "the picture didn't arrive in time"
        3 -> "no picture yet"
        4 -> "the video surface isn't ready"
        5 -> "the picture couldn't be stored"
        else -> "the picture couldn't be read (code $code)"
    }

    /** Brightness of every pixel of [b], row by row. */
    fun luma(b: Bitmap): IntArray {
        val w = b.width
        val h = b.height
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, 0, 0, w, h)
        return Luma.of(px)
    }
}
