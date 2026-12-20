package app.camdeck.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.data.DeckPreset
import app.camdeck.data.DeckTheme
import app.camdeck.data.ExtraPrefs

/** Compatibility palette for older screens. Snapshot reads also invalidate legacy drawing code. */
object Palette {
    private data class Colors(val scheme: ColorScheme, val dark: Boolean)
    private val active = mutableStateOf(Colors(CamDeckFallbackScheme, true))
    val Bg get() = active.value.scheme.background
    val Surface get() = active.value.scheme.surface
    val Card get() = active.value.scheme.surfaceContainer
    val CardHi get() = active.value.scheme.surfaceContainerHighest
    val Stroke get() = active.value.scheme.outlineVariant.copy(alpha = 0.55f)
    val Accent get() = active.value.scheme.primary
    val OnAccent get() = active.value.scheme.onPrimary
    val Accent2 get() = active.value.scheme.tertiary
    val Text get() = active.value.scheme.onSurface
    val TextDim get() = active.value.scheme.onSurfaceVariant
    val Good get() = if (active.value.dark) Color(0xFF34D399) else Color(0xFF006B47)
    val Warn get() = if (active.value.dark) Color(0xFFFBBF24) else Color(0xFF765600)
    val Bad get() = active.value.scheme.error

    internal fun applyFrom(s: ColorScheme, dark: Boolean) { active.value = Colors(s, dark) }
}

/**
 * The third accent is teal, never purple. Wallpaper (dynamic) colors derive tertiary by shifting the hue,
 * which lands on mauve/pink for many wallpapers, so it is replaced here for both themes.
 */
private fun ColorScheme.withTealAccent(dark: Boolean): ColorScheme = if (dark) copy(
    tertiary = Color(0xFF5FD7C2), onTertiary = Color(0xFF00382F),
    tertiaryContainer = Color(0xFF16504A), onTertiaryContainer = Color(0xFFBFF5EB),
) else copy(
    tertiary = Color(0xFF006B5E), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFB9F0E4), onTertiaryContainer = Color(0xFF00201B),
)

private val CamDeckFallbackScheme = darkColorScheme(
    primary = Color(0xFF5CC8FF), onPrimary = Color(0xFF00131F),
    primaryContainer = Color(0xFF004C6B), onPrimaryContainer = Color(0xFFC6E7FF),
    secondary = Color(0xFF9FB6CC), onSecondary = Color(0xFF10202E),
    secondaryContainer = Color(0xFF273748), onSecondaryContainer = Color(0xFFDCE8F5),
    tertiary = Color(0xFF5FD7C2), onTertiary = Color(0xFF00382F),
    tertiaryContainer = Color(0xFF16504A), onTertiaryContainer = Color(0xFFBFF5EB),
    background = Color(0xFF0A0E13), onBackground = Color(0xFFF1F5F9),
    surface = Color(0xFF111821), onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF16202B), onSurfaceVariant = Color(0xFF94A3B8),
    surfaceContainerLowest = Color(0xFF070A0E), surfaceContainerLow = Color(0xFF0E141B),
    surfaceContainer = Color(0xFF16202B), surfaceContainerHigh = Color(0xFF1D2A37),
    surfaceContainerHighest = Color(0xFF243243), outline = Color(0xFF3A4A5C),
    outlineVariant = Color(0xFF243243), error = Color(0xFFF87171), onError = Color(0xFF3B0A0A),
)

private val CamDeckLightScheme = lightColorScheme(
    primary = Color(0xFF00658D), onPrimary = Color.White,
    primaryContainer = Color(0xFFC6E7FF), onPrimaryContainer = Color(0xFF001E2D),
    secondary = Color(0xFF455D70), onSecondary = Color.White,
    secondaryContainer = Color(0xFFD4E5F6), onSecondaryContainer = Color(0xFF102333),
    tertiary = Color(0xFF006B5E), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFB9F0E4), onTertiaryContainer = Color(0xFF00201B),
    background = Color(0xFFF5F8FC), onBackground = Color(0xFF171D24),
    surface = Color(0xFFF8FAFD), onSurface = Color(0xFF171D24),
    surfaceVariant = Color(0xFFDFE7F0), onSurfaceVariant = Color(0xFF414B57),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF0F4F9),
    surfaceContainer = Color(0xFFE9EEF5), surfaceContainerHigh = Color(0xFFE2E9F1),
    surfaceContainerHighest = Color(0xFFDCE4ED), outline = Color(0xFF717B87), outlineVariant = Color(0xFFC1CAD5),
)

private val CamDeckShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/**
 * Type scale: the system sans-serif (so Hebrew falls back to the tablet's own Hebrew font), with a bolder title and
 * label weight, slightly more open letter spacing on small text, and a light display weight for big numbers.
 * A different typeface needs a font file added to the app; the scale below then only needs the family changed.
 */
private val CamDeckTypography: Typography = run {
    val d = Typography()
    val f = FontFamily.SansSerif
    Typography(
        displayLarge = d.displayLarge.copy(fontFamily = f, fontWeight = FontWeight.Light),
        displayMedium = d.displayMedium.copy(fontFamily = f, fontWeight = FontWeight.Light),
        displaySmall = d.displaySmall.copy(fontFamily = f, fontWeight = FontWeight.Normal),
        headlineLarge = d.headlineLarge.copy(fontFamily = f, fontWeight = FontWeight.Medium),
        headlineMedium = d.headlineMedium.copy(fontFamily = f, fontWeight = FontWeight.Medium),
        headlineSmall = d.headlineSmall.copy(fontFamily = f, fontWeight = FontWeight.Medium),
        titleLarge = d.titleLarge.copy(fontFamily = f, fontWeight = FontWeight.SemiBold),
        titleMedium = d.titleMedium.copy(fontFamily = f, fontWeight = FontWeight.SemiBold, letterSpacing = 0.1.sp),
        titleSmall = d.titleSmall.copy(fontFamily = f, fontWeight = FontWeight.SemiBold, letterSpacing = 0.1.sp),
        bodyLarge = d.bodyLarge.copy(fontFamily = f, letterSpacing = 0.2.sp),
        bodyMedium = d.bodyMedium.copy(fontFamily = f, letterSpacing = 0.2.sp),
        bodySmall = d.bodySmall.copy(fontFamily = f, letterSpacing = 0.25.sp),
        labelLarge = d.labelLarge.copy(fontFamily = f, fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp),
        labelMedium = d.labelMedium.copy(fontFamily = f, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp),
        labelSmall = d.labelSmall.copy(fontFamily = f, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp),
    )
}

@Composable
fun CamDeckTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val appearance = ExtraPrefs.current
    val preset = appearance.activePreset
    val dark = when (preset) {
        DeckPreset.PIXEL_LIGHT -> false
        DeckPreset.CURRENT -> when (appearance.theme) {
            DeckTheme.DARK -> true
            DeckTheme.LIGHT -> false
            DeckTheme.SYSTEM -> isSystemInDarkTheme()
        }
        else -> true
    }
    val scheme = remember(context, configuration, dark, appearance.wallpaperColors, preset) {
        if (preset != DeckPreset.CURRENT) {
            presetScheme(preset, if (dark) CamDeckFallbackScheme else CamDeckLightScheme)
        } else if (appearance.wallpaperColors && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)).withTealAccent(dark)
        } else if (dark) CamDeckFallbackScheme else CamDeckLightScheme
    }
    SideEffect { Palette.applyFrom(scheme, dark) }
    MaterialTheme(colorScheme = scheme, typography = CamDeckTypography, shapes = CamDeckShapes) {
        // Plain Text and Icon calls outside cards should inherit the active theme's foreground.
        Surface(Modifier.fillMaxSize(), color = scheme.background, contentColor = scheme.onBackground, content = content)
    }
}
