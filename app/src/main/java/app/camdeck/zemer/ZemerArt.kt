package app.camdeck.zemer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import android.util.LruCache
import app.camdeck.rip.RipHttp
import app.camdeck.util.NetBudget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Cover and artist pictures for the Zemer screens. Encrypted addresses only (the same pictures the Zemer app shows), fetched
 * one at a time behind the camera video like the other background transfers, and kept in memory only. A picture that couldn't be
 * loaded is left alone for ten minutes and then tried again, so one bad moment of Wi-Fi doesn't leave an empty square until the app restarts.
 */
object ZemerArt {
    private val SECURE = "https" + ":" + "//"
    private val OWN_RESOURCE = "android.resource" + ":" + "//" + ZemerRemote.PACKAGE + "/"
    private const val RETRY_AFTER_MS = 10 * 60_000L

    /** The most a picture may be, from the network or from the Zemer app's own resources. */
    private const val MAX_BYTES = 3 * 1024 * 1024

    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    /** Address -> when it last failed (elapsed realtime). */
    private val failed = ConcurrentHashMap<String, Long>()

    private fun recentlyFailed(uri: String): Boolean {
        val at = failed[uri] ?: return false
        if (SystemClock.elapsedRealtime() - at < RETRY_AFTER_MS) return true
        failed.remove(uri)
        return false
    }

    private fun fail(uri: String) {
        if (failed.size > 2000) failed.clear()
        failed[uri] = SystemClock.elapsedRealtime()
    }

    suspend fun load(context: Context, uri: String, maxPx: Int): Bitmap? {
        if (uri.isBlank() || recentlyFailed(uri)) return null
        val size = maxPx.coerceAtLeast(1)
        val key = "$uri|$size"
        cache.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            try {
                val bytes: ByteArray = when {
                    uri.startsWith(SECURE) -> {
                        NetBudget.awaitQuiet()
                        RipHttp.get(uri, "image/*", maxBytes = MAX_BYTES)
                    }
                    uri.startsWith(OWN_RESOURCE) ->
                        context.applicationContext.contentResolver.openInputStream(Uri.parse(uri))?.use { readCapped(it) } ?: ByteArray(0)
                    else -> ByteArray(0)
                }
                val bmp = decode(bytes, size)
                if (bmp == null) {
                    fail(uri)
                } else {
                    cache.put(key, bmp)
                }
                bmp
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                fail(uri)
                null
            } catch (_: OutOfMemoryError) {
                // Reading the bytes (not only decoding them) can run out of memory; that is a missing picture, not a crash.
                fail(uri)
                null
            }
        }
    }

    /** The stream's bytes, or nothing when it is bigger than [MAX_BYTES] (the same limit as a downloaded picture). */
    private fun readCapped(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > MAX_BYTES) return ByteArray(0)
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /**
     * The picture scaled down by a power of two until it is about [maxPx] on its shorter side. Null when it can't be read, including
     * when the tablet runs out of memory for it (an OutOfMemoryError isn't an Exception and used to escape). [maxPx] is at least 1:
     * a 0 made the loop below double the sample size until it overflowed.
     */
    private fun decode(bytes: ByteArray, maxPx: Int): Bitmap? {
        if (bytes.isEmpty()) return null
        val target = maxPx.coerceAtLeast(1)
        return try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            if (o.outWidth <= 0 || o.outHeight <= 0) return null
            var sample = 1
            while (sample < (1 shl 16) && o.outWidth / (sample * 2) >= target && o.outHeight / (sample * 2) >= target) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (_: OutOfMemoryError) {
            null
        }
    }
}
