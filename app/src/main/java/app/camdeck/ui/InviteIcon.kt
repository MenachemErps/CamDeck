package app.camdeck.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import app.camdeck.R

/*
 * The three action icons: Fact about this Hebrew date, Friday vort, and Scan an invitation.
 * Fact and Vort use single-color vector masks, tinted by the surrounding Material content color. This also follows
 * the clock block's chosen text color. The invitation scanner retains its existing three-color gradient and uses Image.
 */

/** A calendar with the Hebrew date and an info badge: the fact about today's Hebrew date. */
@Composable
fun FactIcon(size: Dp, modifier: Modifier = Modifier, description: String? = null) {
    Icon(painterResource(R.drawable.ic_hebrew_calendar), description, modifier.size(size))
}

/** A scroll with a speech bubble: the Friday vort. */
@Composable
fun VortIcon(size: Dp, modifier: Modifier = Modifier, description: String? = null) {
    Icon(painterResource(R.drawable.ic_scroll_voice), description, modifier.size(size))
}

/** An open envelope with sparkles, used for every invitation-scan button. */
@Composable
fun InviteScanIcon(size: Dp, modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.ic_email), "Scan an invitation", modifier.size(size))
}
