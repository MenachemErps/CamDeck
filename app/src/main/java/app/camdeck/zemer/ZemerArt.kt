package app.camdeck.zemer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import app.camdeck.rip.RipHttp
import app.camdeck.util.NetBudget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Cover and artist pictures for the Zemer screens. Encrypted addresses only (the same pictures the Zemer app shows), fetched
 * one at a time behind the camera video like the other background transfers, kept in memory only, and never retried after a failure.
 */
object ZemerArt {
    private val SECURE = "https" + ":" + "//"
    private val OWN_RESOURCE = "android.resource" + ":" + "//" + ZemerRemote.PACKAGE + "/"

    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val failed = ConcurrentHashMap.newKeySet<String>()

    suspend fun load(context: Context, uri: String, maxPx: Int): Bitmap? {
        if (uri.isBlank() || uri in failed) return null
        val key = "$uri|$maxPx"
        cache.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            try {
                val bytes: ByteArray = when {
                    uri.startsWith(SECURE) -> {
                        NetBudget.awaitQuiet()
                        RipHttp.get(uri, "image/*", maxBytes = 3 * 1024 * 1024)
                    }
                    uri.startsWith(OWN_RESOURCE) ->
                        context.applicationContext.contentResolver.openInputStream(Uri.parse(uri))?.use { it.readBytes() } ?: ByteArray(0)
                    else -> ByteArray(0)
                }
                val bmp = decode(bytes, maxPx)
                if (bmp == null) {
                    failed.add(uri)
                } else {
                    cache.put(key, bmp)
                }
                bmp
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed.add(uri)
                null
            }
        }
    }

    private fun decode(bytes: ByteArray, maxPx: Int): Bitmap? {
        if (bytes.isEmpty()) return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var sample = 1
        while (o.outWidth / (sample * 2) >= maxPx && o.outHeight / (sample * 2) >= maxPx) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}
