package app.camdeck.protect

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap

/**
 * What a detection's picture holds in memory, in bytes (0 when there is none). Kept apart from [DetectionBudget] so that the pure rules
 * need nothing from Android. Never throws: a picture that can't be measured is counted as 4 bytes a pixel.
 */
fun pictureBytes(img: ImageBitmap?): Long {
    if (img == null) return 0L
    return try {
        val b = img.asAndroidBitmap()
        if (b.isRecycled) 0L else b.allocationByteCount.toLong()
    } catch (_: Throwable) {
        img.width.toLong() * img.height * 4L
    }
}
