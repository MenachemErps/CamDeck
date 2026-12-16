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
import androidx.compose.material.icons.filled.DateRange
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
 * Off: the colorful gradient pictures (InviteIcon.kt, KidsIcon) as before. On: a Material 3 tonal icon button, a rounded square in the theme's
 * secondary container with a one-color icon in its on-color, whose corners round off while it is pressed (the Material 3 expressive shape
 * morph). Same sizes as the classic buttons, so the stacked clock layouts fit exactly as before. Only the look changes; what each button opens
 * and the daily limits are untouched.
 */

/** True when the Material 3 style is turned on. Reads Compose state, so the buttons redraw as soon as the switch changes. */
internal fun torahM3Style(): Boolean = ExtraPrefs.current.torahM3Buttons

/** A speech bubble with lines of text (Material's "chat" shape): the Friday vort. The core icon set has no bubble, so it is drawn here. */
private val VortGlyph: ImageVector by lazy {
    ImageVector.Builder(name = "Vort", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(
            pathData = addPathNodes("M20,2H4c-1.1,0 -1.99,0.9 -1.99,2L2,22l4,-4h14c1.1,0 2,-0.9 2,-2V4c0,-1.1 -0.9,-2 -2,-2zM6,9h12v2H6V9zM14,14H6v-2h8v2zM18,8H6V6h12v2z"),
            pathFillType = PathFillType.EvenOdd,
            fill = SolidColor(Color.Black),
        )
        .build()
}

/** The one-color icon for [kind]: a calendar for the fact about the Hebrew date, a speech bubble for the vort, a star for the kids' fact. */
internal fun torahGlyph(kind: TorahBits.Kind): ImageVector = when (kind) {
    TorahBits.Kind.FACT -> Icons.Filled.DateRange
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
