package app.camdeck.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalDate

/**
 * Contract for future artwork providers: actual measured drawable area, excluding the clock, dates and controls.
 * Size is in physical pixels; logical dp is also available. The aspect ratio is computed from measured pixels,
 * not a fixed tablet model or the dimensions of the currently bundled illustration.
 */
internal data class ParshaArtworkRequest(
    val parsha: String,
    val readingDate: LocalDate,
    val widthPx: Int,
    val heightPx: Int,
    val density: Float,
    val isParsha: Boolean = true
) {
    val widthDp: Float get() = widthPx / density
    val heightDp: Float get() = heightPx / density
    val aspectRatio: Double get() = widthPx.toDouble() / heightPx

    /** Provider-neutral prompt. The provider can choose its closest supported output size and fit it to the slot. */
    fun prompt(): String =
        "Illustrate ${if (isParsha) "the Torah portion" else "the Jewish occasion"} $parsha as an artistic white ink line drawing in the style of a traditional Orthodox Jewish parsha sefer. " +
            "The target display area is ${widthPx} by ${heightPx} pixels (width:height ${widthPx}:${heightPx}). " +
            "Compose the entire scene for this exact aspect ratio, with generous clear margins. " +
            "Pure white strokes only on a transparent background; no colored or opaque background, text or border. " +
            "Depict people, if present, with modest dress and covered heads appropriate to the story, " +
            "and avoid imagery associated with other faiths. Keep the silhouettes legible at small display sizes."

    companion object {
        fun measured(parsha: String, readingDate: LocalDate, widthPx: Int, heightPx: Int, density: Float, isParsha: Boolean = true): ParshaArtworkRequest? {
            if (parsha.isBlank() || widthPx <= 0 || heightPx <= 0 || !density.isFinite() || density <= 0f) return null
            return ParshaArtworkRequest(parsha, readingDate, widthPx, heightPx, density, isParsha)
        }
    }
}

/** A single dashboard artwork slot. Null means no artwork is visible (e.g. an event took its place). */
internal object ParshaArtworkSlot {
    private val active = MutableStateFlow<ParshaArtworkRequest?>(null)
    val request = active.asStateFlow()

    internal fun publish(request: ParshaArtworkRequest?) { active.value = request }
    internal fun clear(request: ParshaArtworkRequest?) { active.compareAndSet(request, null) }
}

/**
 * The painter is deliberately independent of the layout. A future provider can supply a bundled vector,
 * a cached BitmapPainter or any other painter without touching ClockTile. Fit preserves its proportions;
 * the white tint enforces monochrome ink (providers must supply a transparent alpha mask).
 */
@Composable
internal fun ParshaArtwork(
    painter: Painter,
    parsha: String,
    readingDate: LocalDate,
    description: String,
    modifier: Modifier = Modifier,
    opacity: Float = 1f,
    isParsha: Boolean = true,
    previewBackground: Color? = null
) {
    var measured by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current.density
    val request = remember(parsha, readingDate, measured, density, isParsha) {
        ParshaArtworkRequest.measured(parsha, readingDate, measured.width, measured.height, density, isParsha)
    }
    DisposableEffect(request) {
        ParshaArtworkSlot.publish(request)
        onDispose { ParshaArtworkSlot.clear(request) }
    }
    var showPreview by remember(parsha, readingDate) { mutableStateOf(false) }
    val artworkModifier = if (previewBackground != null) modifier.clickable(onClickLabel = "Enlarge illustration") {
        showPreview = true
    } else modifier
    Image(
        painter = painter,
        contentDescription = description,
        modifier = artworkModifier.onSizeChanged { measured = it },
        contentScale = ContentScale.Fit,
        alpha = opacity.coerceIn(0f, 1f),
        colorFilter = ColorFilter.tint(Color.White)
    )
    if (showPreview && previewBackground != null) {
        LaunchedEffect(Unit) {
            delay(15_000L)
            showPreview = false
        }
        Dialog(onDismissRequest = { showPreview = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(
                modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth(0.88f)
                    .clickable(onClickLabel = "Close illustration") { showPreview = false },
                shape = MaterialTheme.shapes.extraLarge,
                color = previewBackground,
                contentColor = Color.White
            ) {
                // Separate image: never publish preview dimensions as the dashboard AI slot.
                Image(painter = painter, contentDescription = description,
                    modifier = Modifier.padding(12.dp).fillMaxWidth().aspectRatio(2.4f),
                    contentScale = ContentScale.Fit, colorFilter = ColorFilter.tint(Color.White))
            }
        }
    }
}
