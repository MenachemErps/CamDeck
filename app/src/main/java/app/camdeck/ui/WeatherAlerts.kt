package app.camdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.info.WeatherAlert
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * US Weather Service alerts on screen (Dec 14): a slim colored line on the weather tile, and the full text at the top of the full
 * forecast. Warnings are red, watches orange, advisories and statements yellow, like the Weather Service's own map.
 */

/** Background and text color for an alert. */
internal fun alertColors(a: WeatherAlert): Pair<Color, Color> = when (a.level) {
    3 -> Color(0xFFB3261E) to Color.White
    2 -> Color(0xFFC25E00) to Color.White
    else -> Color(0xFFF2D25C) to Color(0xFF3B2F00)
}

/** "until 6:00 pm", "from tomorrow 6:00 am until Tue 1:00 pm", or "" when the alert gives no times. */
internal fun alertWhen(a: WeatherAlert, use24h: Boolean, now: Instant = Instant.now()): String {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    fun fmt(i: Instant): String {
        val t = LocalDateTime.ofInstant(i, zone)
        val day = when (t.toLocalDate()) {
            today -> ""
            today.plusDays(1) -> "tomorrow "
            else -> t.format(DateTimeFormatter.ofPattern("EEE ", Locale.getDefault()))
        }
        return day + hm(t, use24h)
    }
    val s = a.starts?.takeIf { it.isAfter(now) }
    val e = a.ends
    return when {
        s != null && e != null -> "from ${fmt(s)} until ${fmt(e)}"
        s != null -> "from ${fmt(s)}"
        e != null -> "until ${fmt(e)}"
        else -> ""
    }
}

/** The slim line on the weather tile: the most important alert, and how many more there are. */
@Composable
internal fun AlertLine(a: WeatherAlert, count: Int, use24h: Boolean) {
    val (bg, ink) = alertColors(a)
    val whenText = alertWhen(a, use24h)
    val more = if (count > 1) "  +${count - 1}" else ""
    Text("\u26A0 " + a.event + (if (whenText.isBlank()) "" else " $whenText") + more, color = ink, fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().background(bg, CircleShape).padding(horizontal = 10.dp, vertical = 3.dp))
}

/** Every alert, at the top of the full forecast. Tap one for the Weather Service's full text and what to do. */
@Composable
internal fun WeatherAlertsSection(alerts: List<WeatherAlert>, use24h: Boolean) {
    if (alerts.isEmpty()) return
    val type = MaterialTheme.typography
    ForecastSection(if (alerts.size == 1) "Weather alert" else "Weather alerts (${alerts.size})") {
        alerts.forEach { a ->
            var open by remember(a.id) { mutableStateOf(false) }
            val (bg, ink) = alertColors(a)
            Surface(onClick = { open = !open }, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
                color = bg, contentColor = ink) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(a.event, style = type.titleSmall, fontWeight = FontWeight.SemiBold)
                    val whenText = alertWhen(a, use24h)
                    if (whenText.isNotBlank()) Text(whenText.replaceFirstChar { it.uppercase() }, style = type.bodySmall)
                    if (!open && a.headline.isNotBlank()) Text(a.headline, style = type.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (open) {
                        if (a.description.isNotBlank()) Text(a.description, style = type.bodySmall)
                        if (a.instruction.isNotBlank()) Text("What to do: " + a.instruction, style = type.bodySmall, fontWeight = FontWeight.Medium)
                    }
                    Text((if (a.sender.isNotBlank()) a.sender + " \u00B7 " else "") + if (open) "Tap to close" else "Tap for the full alert",
                        style = type.labelSmall)
                }
            }
        }
    }
}
