package app.camdeck.ui

import androidx.compose.animation.core.animateIntAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.camdeck.data.ExtraPrefs
import app.camdeck.info.TorahBits

/*
 * The optional Material 3 look for the fact, vort and kids' buttons (Settings \u2192 Zmanim \u2192 "Material 3 style buttons", off by default).
 * Off: the original icons (InviteIcon.kt, KidsIcon) as before. On: a Material 3 tonal icon button, a rounded square in the theme's
 * secondary container with a one-color icon in its on-color, whose corners round off while it is pressed (the Material 3 expressive shape
 * morph). Same sizes as the classic buttons, so the stacked clock layouts fit exactly as before. Only the look changes; what each button opens
 * and the daily limits are untouched.
 *
 * Dec 16: new icons. The fact was a calendar and the vort a chat bubble, and neither said what the button is. The fact is now a lightbulb ("did you
 * know") and the vort a Torah scroll (two rollers and a sheet of lines). Both are simple filled shapes in 24 x 24, drawn here because the core icon
 * set has neither; the shapes were looked at in the tonal button at 96, 56 and 40 px in light and dark before they went in.
 */

/** True when the Material 3 style is turned on. Reads Compose state, so the buttons redraw as soon as the switch changes. */
internal fun torahM3Style(): Boolean = expressive || ExtraPrefs.current.torahM3Buttons

/** One filled shape (even-odd, so a path inside another cuts a hole in it) as a 24 x 24 icon. */
private fun filledGlyph(name: String, path: String): ImageVector =
    ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(pathData = addPathNodes(path), pathFillType = PathFillType.EvenOdd, fill = SolidColor(Color.Black))
        .build()

/** A lightbulb: the fact ("did you know"). The bulb, and its base as a separate bar below it. */
private val FactGlyph: ImageVector by lazy {
    filledGlyph(
        "Fact",
        "M9,21c0,0.55 0.45,1 1,1h4c0.55,0 1,-0.45 1,-1v-1H9V21z " +
            "M12,2C8.14,2 5,5.14 5,9c0,2.38 1.19,4.47 3,5.74V17c0,0.55 0.45,1 1,1h6c0.55,0 1,-0.45 1,-1v-2.26c1.81,-1.27 3,-3.36 3,-5.74C19,5.14 15.86,2 12,2z"
    )
}

/** A Torah scroll: the vort. Two rollers with a sheet between them, and three lines of text cut out of the sheet. */
private val VortGlyph: ImageVector by lazy {
    filledGlyph(
        "Vort",
        "M3.7,3a1.7,1.7 0 0 1 1.7,1.7v14.6a1.7,1.7 0 0 1 -1.7,1.7a1.7,1.7 0 0 1 -1.7,-1.7v-14.6a1.7,1.7 0 0 1 1.7,-1.7z" +
            "M20.3,3a1.7,1.7 0 0 1 1.7,1.7v14.6a1.7,1.7 0 0 1 -1.7,1.7a1.7,1.7 0 0 1 -1.7,-1.7v-14.6a1.7,1.7 0 0 1 1.7,-1.7z" +
            "M7.9,5h8.2a1.3,1.3 0 0 1 1.3,1.3v11.4a1.3,1.3 0 0 1 -1.3,1.3h-8.2a1.3,1.3 0 0 1 -1.3,-1.3v-11.4a1.3,1.3 0 0 1 1.3,-1.3z" +
            "M8.9,8.4h6.2v1.5H8.9zM8.9,11.25h6.2v1.5H8.9zM8.9,14.1h4.2v1.5H8.9z"
    )
}

/** The one-color icon for [kind]: a lightbulb for the fact about the Hebrew date, a Torah scroll for the vort, a star for the kids' fact. */
internal fun torahGlyph(kind: TorahBits.Kind): ImageVector = when (kind) {
    TorahBits.Kind.FACT -> FactGlyph
    TorahBits.Kind.VORT -> VortGlyph
    TorahBits.Kind.KIDS -> Icons.Filled.Star
}

/** One Material 3 style button, exactly [size] big (no 48 dp touch padding, which would push the stacked clock buttons apart). */
@Composable
internal fun TorahM3Button(size: Dp, kind: TorahBits.Kind, description: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val corner by animateIntAsState(if (pressed) 50 else 30, label = "torahM3Corner")
    Box(
        modifier.size(size)
            .clip(RoundedCornerShape(percent = corner))
            .background(colors.secondaryContainer)
            .clickable(interactionSource = interaction, indication = LocalIndication.current,
                onClickLabel = description, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(torahGlyph(kind), contentDescription = description, modifier = Modifier.size(size * 0.58f), tint = colors.onSecondaryContainer)
    }
}
