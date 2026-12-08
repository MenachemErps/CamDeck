package app.camdeck.ui

import android.os.Build
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/**
 * Colors for screens that draw their own surfaces.
 *
 * [CamDeckTheme] fills these from the active Material 3 color scheme before any screen is
 * composed, so every existing `Palette.X` reference follows Material You (wallpaper colors)
 * without each screen having to change at once. Screens are being moved to
 * `MaterialTheme.colorScheme` directly, stage by stage.
 *
 * The initial values are the original CamDeck colors, which stay in use on Android 11 and older.
 * Good / Warn are status colors and intentionally do not follow the wallpaper.
 */
object Palette {
    var Bg = Color(0xFF0A0E13)
    var Surface = Color(0xFF111821)
    var Card = Color(0xFF16202B)
    var CardHi = Color(0xFF1D2A37)
    var Stroke = Color(0xFF243243)
    var Accent = Color(0xFF5CC8FF)
    var OnAccent = Color(0xFF00131F)
    var Accent2 = Color(0xFF9D8CFF)
    var Text = Color(0xFFF1F5F9)
    var TextDim = Color(0xFF94A3B8)
    var Good = Color(0xFF34D399)
    var Warn = Color(0xFFFBBF24)
    var Bad = Color(0xFFF87171)

    internal fun applyFrom(s: ColorScheme) {
        Bg = s.background
        Surface = s.surface
        Card = s.surfaceContainer
        CardHi = s.surfaceContainerHighest
        // Hairline card edges: present but quiet, so the cards read as soft panels, not boxes.
        Stroke = s.outlineVariant.copy(alpha = 0.55f)
        Accent = s.primary
        OnAccent = s.onPrimary
        Accent2 = s.tertiary
        Text = s.onSurface
        TextDim = s.onSurfaceVariant
        Bad = s.error
    }
}

/** Original CamDeck look as a full Material 3 dark scheme (used when dynamic color is unavailable). */
private val CamDeckFallbackScheme = darkColorScheme(
    primary = Color(0xFF5CC8FF),
    onPrimary = Color(0xFF00131F),
    primaryContainer = Color(0xFF004C6B),
    onPrimaryContainer = Color(0xFFC6E7FF),
    secondary = Color(0xFF9D8CFF),
    onSecondary = Color(0xFF1B0F4D),
    secondaryContainer = Color(0xFF2E2A55),
    onSecondaryContainer = Color(0xFFE4DFFF),
    tertiary = Color(0xFF9D8CFF),
    onTertiary = Color(0xFF1B0F4D),
    tertiaryContainer = Color(0xFF2E2A55),
    onTertiaryContainer = Color(0xFFE4DFFF),
    background = Color(0xFF0A0E13),
    onBackground = Color(0xFFF1F5F9),
    surface = Color(0xFF111821),
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF16202B),
    onSurfaceVariant = Color(0xFF94A3B8),
    surfaceContainerLowest = Color(0xFF070A0E),
    surfaceContainerLow = Color(0xFF0E141B),
    surfaceContainer = Color(0xFF16202B),
    surfaceContainerHigh = Color(0xFF1D2A37),
    surfaceContainerHighest = Color(0xFF243243),
    outline = Color(0xFF3A4A5C),
    outlineVariant = Color(0xFF243243),
    error = Color(0xFFF87171),
    onError = Color(0xFF3B0A0A),
)

private val CamDeckShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/**
 * Material 3 theme. Android 12+ uses Material You dynamic color taken from the wallpaper;
 * older Android keeps the original CamDeck colors. Always dark: this is a wall display.
 */
@Composable
fun CamDeckTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val scheme = remember(context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) dynamicDarkColorScheme(context)
        else CamDeckFallbackScheme
    }
    // Plain fields (not Compose state): set before children compose, same values every pass.
    Palette.applyFrom(scheme)
    MaterialTheme(
        colorScheme = scheme,
        typography = Typography(),
        shapes = CamDeckShapes,
        content = content
    )
}
