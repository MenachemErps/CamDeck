package app.camdeck.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object Palette {
    val Bg = Color(0xFF0A0E13)
    val Surface = Color(0xFF111821)
    val Card = Color(0xFF16202B)
    val CardHi = Color(0xFF1D2A37)
    val Stroke = Color(0xFF243243)
    val Accent = Color(0xFF5CC8FF)
    val Accent2 = Color(0xFF9D8CFF)
    val Text = Color(0xFFF1F5F9)
    val TextDim = Color(0xFF94A3B8)
    val Good = Color(0xFF34D399)
    val Warn = Color(0xFFFBBF24)
    val Bad = Color(0xFFF87171)
}

@Composable
fun CamDeckTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.Accent,
            onPrimary = Color(0xFF00131F),
            secondary = Palette.Accent2,
            background = Palette.Bg,
            onBackground = Palette.Text,
            surface = Palette.Surface,
            onSurface = Palette.Text,
            surfaceVariant = Palette.Card,
            onSurfaceVariant = Palette.TextDim,
            error = Palette.Bad,
            outline = Palette.Stroke,
        ),
        content = content
    )
}
