package app.camdeck.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import app.camdeck.R

/*
 * The three action icons: Fact about this Hebrew date, Friday vort, and Scan an invitation.
 * They are Android vector drawables (res/drawable/ic_hebrew_calendar.xml, ic_scroll_voice.xml, ic_email.xml) with a
 * three-color gradient taken from res/values/icon_colors.xml, so changing icon_c1, icon_c2 and icon_c3 there recolors
 * all of them. They are drawn with Image, not Icon: Icon would paint the whole picture one flat tint.
 * The gradients need API 24 or higher; the app's minSdk is 26.
 */

/** A calendar with the Hebrew date and an info badge: the fact about today's Hebrew date. */
@Composable
fun FactIcon(size: Dp, modifier: Modifier = Modifier, description: String? = null) {
    Image(painterResource(R.drawable.ic_hebrew_calendar), description, modifier.size(size))
}

/** A scroll with a speech bubble: the Friday vort. */
@Composable
fun VortIcon(size: Dp, modifier: Modifier = Modifier, description: String? = null) {
    Image(painterResource(R.drawable.ic_scroll_voice), description, modifier.size(size))
}

/** An open envelope with sparkles, used for every invitation-scan button. */
@Composable
fun InviteScanIcon(size: Dp, modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.ic_email), "Scan an invitation", modifier.size(size))
}
