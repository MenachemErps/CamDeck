package app.camdeck.ui

import android.appwidget.AppWidgetManager
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.data.AppSettings
import app.camdeck.data.ExtraPrefs
import app.camdeck.data.Placement

/**
 * The order of the cards on the dashboard (side panel top to bottom, strips left to right).
 * Stored as a list of card keys in [app.camdeck.data.Extras.cardOrder]; a card that isn't in
 * the list yet (new card, new widget) keeps its usual place after the ordered ones.
 */
object CardOrder {
    /** The usual order, used for cards you haven't moved. */
    val DEFAULT = listOf("weather", "month", "agenda", "zmanim", "music", "photos")

    /** All card keys in their current order: your order first, then everything else as usual. */
    fun fullOrder(s: AppSettings): List<String> {
        val all = DEFAULT + s.widgets.map { "w${it.id}" }
        val saved = ExtraPrefs.current.cardOrder.filter { it in all }
        return (saved + all.filter { it !in saved }).distinct()
    }

    fun sort(items: List<PanelItem>, s: AppSettings): List<PanelItem> {
        val order = fullOrder(s)
        return items.sortedBy { order.indexOf(it.sizeKey).let { i -> if (i < 0) Int.MAX_VALUE else i } }
    }

    /** Swaps [key] with its neighbour among [visible] (the cards in the same place). */
    fun move(s: AppSettings, visible: List<String>, key: String, delta: Int) {
        val i = visible.indexOf(key)
        val j = i + delta
        if (i < 0 || j !in visible.indices) return
        val other = visible[j]
        val order = fullOrder(s).toMutableList()
        val a = order.indexOf(key)
        val b = order.indexOf(other)
        if (a < 0 || b < 0) return
        order[a] = other
        order[b] = key
        ExtraPrefs.update { it.copy(cardOrder = order) }
    }
}

private val PLACES = listOf(
    Placement.SIDE to "Side panel (top to bottom)",
    Placement.TOP to "Above the camera (left to right)",
    Placement.BOTTOM to "Below the camera (left to right)",
)

/** Settings → Screen layout → Card order. */
@Composable
fun CardOrderSettings(s: AppSettings) {
    val context = LocalContext.current
    fun name(key: String): String = when (key) {
        "weather" -> "Weather"
        "month" -> "Month calendar"
        "agenda" -> "Upcoming events"
        "zmanim" -> "Zmanim card"
        "music" -> "Music player"
        "photos" -> "Photos (Immich)"
        else -> key.removePrefix("w").toIntOrNull()?.let { id ->
            try {
                AppWidgetManager.getInstance(context).getAppWidgetInfo(id)?.loadLabel(context.packageManager)
            } catch (_: Exception) {
                null
            }?.let { "Widget: $it" } ?: "Widget #$id"
        } ?: key
    }
    SectionHeader("Card order", "Move cards up or down. The side panel scrolls when they don't all fit.")
    var any = false
    PLACES.forEach { (place, title) ->
        val keys = panelItems(s, place).map { it.sizeKey }
        if (keys.isEmpty()) return@forEach
        any = true
        SettingsCard {
            Text(title, color = Palette.Text, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 4.dp, bottom = 2.dp))
            keys.forEachIndexed { i, key ->
                if (i > 0) ThinDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}.  " + name(key), color = Palette.Text, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    IconButton(onClick = { CardOrder.move(s, keys, key, -1) }, enabled = i > 0) {
                        Icon(Icons.Filled.KeyboardArrowUp, "Move up", tint = if (i > 0) Palette.Accent else Palette.TextDim)
                    }
                    IconButton(onClick = { CardOrder.move(s, keys, key, 1) }, enabled = i < keys.size - 1) {
                        Icon(Icons.Filled.KeyboardArrowDown, "Move down", tint = if (i < keys.size - 1) Palette.Accent else Palette.TextDim)
                    }
                }
            }
        }
    }
    if (!any) {
        SettingsCard { Hint("No cards are on the dashboard. Each card's position is set in its own section.") }
    } else if (ExtraPrefs.current.cardOrder.isNotEmpty()) {
        OutlinedButton(onClick = { ExtraPrefs.update { it.copy(cardOrder = emptyList()) } }) { Text("Reset card order") }
    }
}
