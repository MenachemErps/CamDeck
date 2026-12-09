package app.camdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.data.AppSettings
import app.camdeck.data.ExtraPrefs

@Composable
internal fun BigClockTile(s: AppSettings, updateReady: Boolean, setupIncomplete: Boolean, onOpenSettings: () -> Unit, modifier: Modifier) {
    val clock = rememberGridClockContent(s, "EEEE, MMMM d")
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.extraLarge
    BoxWithConstraints(modifier.clip(shape).background(Brush.linearGradient(listOf(colors.surfaceContainerHigh, colors.surfaceContainer)))
        .border(1.dp, colors.outlineVariant.copy(alpha = 0.55f), shape)) {
        val density = LocalDensity.current
        val sizes = ExtraPrefs.current.textSizes
        val timeScale = ((sizes["DASHBOARD"] ?: 100) * (sizes["tile:clock"] ?: 100) / 10_000f).coerceIn(0.8f, 1.15f)
        val bigDp = minOf(maxHeight * (if (clock.hasZmanim) 0.29f else 0.36f), maxWidth * (if (s.showSeconds) 0.14f else 0.18f)) * timeScale
        val big = with(density) { (bigDp * ClockText.TIME.scale(sizes)).toSp() }
        val inset = if (maxWidth < 220.dp) 12.dp else 22.dp
        val scroll = rememberScrollState()
        // Center the normal layout. When the lines no longer fit, scroll rather than measuring the last lines at zero height.
        val body = if (constraints.hasBoundedHeight) Modifier.fillMaxSize().verticalScroll(scroll).heightIn(min = maxHeight)
            else Modifier.fillMaxWidth()
        Column(body.padding(start = inset, end = inset, top = 10.dp, bottom = if (updateReady) 38.dp else 10.dp),
            verticalArrangement = Arrangement.Center) {
            Row(Modifier.fillMaxWidth().padding(end = 32.dp), verticalAlignment = Alignment.Bottom) {
                Text(clock.time, color = colors.onSurface, fontSize = big, lineHeight = big, fontWeight = FontWeight.Light,
                    maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (clock.ampm.isNotEmpty()) Text(clock.ampm, color = colors.onSurfaceVariant, fontSize = (14f * ClockText.TIME.scale(sizes)).sp, maxLines = 1,
                    modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
            }
            Text(clock.date, color = colors.onSurfaceVariant, fontSize = (16f * ClockText.DATE.scale(sizes)).sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (s.showHebrewDate) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(clock.hebrew, color = colors.primary, fontSize = (20f * ClockText.HEBREW.scale(sizes)).sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, style = Bidi.style(clock.hebrew), modifier = Modifier.weight(1f))
                    GridClockTorahAction(clock)
                }
                if (s.clockShowParsha && clock.extras.isNotEmpty()) {
                    Text(Bidi.join(clock.extras, "  \u00B7  ", rtl = s.hebrewDateHebrew), color = colors.onSurfaceVariant, fontSize = (14f * ClockText.PARSHA.scale(sizes)).sp,
                        textAlign = TextAlign.End, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
                }
            }
            clock.events.firstOrNull()?.let { (day, ev) ->
                val more = if (clock.events.size > 1) "  +${clock.events.size - 1}" else ""
                Text(gridClockEventLine(day, ev, s.use24h, clock.today) + more, color = colors.error, fontSize = (15f * ClockText.EVENTS.scale(sizes)).sp,
                    fontWeight = if (day == clock.today) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            }
            if (clock.hasZmanim) {
                Spacer(Modifier.height(6.dp))
                ClockLineTextSize(ClockText.ZMANIM) { ZmanimClockItems(s, Modifier.fillMaxWidth()) }
            }
        }
        GearButton(setupIncomplete, onOpenSettings, Modifier.align(Alignment.TopEnd).alpha(0.85f))
        if (updateReady) Surface(onClick = onOpenSettings, color = colors.tertiaryContainer, contentColor = colors.onTertiaryContainer,
            shape = RoundedCornerShape(50), modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)) {
            Text("Update", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
        }
    }
}
