package app.camdeck.ui

import android.appwidget.AppWidgetManager
import android.os.Build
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
import app.camdeck.data.DeckTheme
import app.camdeck.data.ExtraPrefs
import app.camdeck.data.Placement

object CardOrder {
    val DEFAULT = listOf("weather", "month", "agenda", "zmanim", "music", "photos")

    fun fullOrder(s: AppSettings): List<String> {
        val all = DEFAULT + s.widgets.map { "w${it.id}" }
        val saved = ExtraPrefs.current.cardOrder.filter { it in all }
        return (saved + all.filter { it !in saved }).distinct()
    }

    fun sort(items: List<PanelItem>, s: AppSettings): List<PanelItem> {
        val order = fullOrder(s)
        return items.sortedBy { order.indexOf(it.sizeKey).let { i -> if (i < 0) Int.MAX_VALUE else i } }
    }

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

@Composable
fun CardOrderSettings(s: AppSettings) {
    val context = LocalContext.current
    val x = ExtraPrefs.current

    SectionHeader("Appearance", "Choose how CamDeck looks on this tablet.")
    SettingsCard {
        ExpressiveSettings()
        if (x.activePreset != app.camdeck.data.DeckPreset.CURRENT) {
            Hint("Choose My colors to use your usual theme and wallpaper colors.")
        } else {
            ChoiceRow("Theme", listOf(DeckTheme.DARK to "Dark", DeckTheme.LIGHT to "Light", DeckTheme.SYSTEM to "Follow device"), x.theme) { mode ->
                ExtraPrefs.update { it.copy(theme = mode) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SwitchRow("Wallpaper colors", "Use Material You colors from the tablet wallpaper.", x.wallpaperColors) { v ->
                    ExtraPrefs.update { it.copy(wallpaperColors = v) }
                }
            }
        }
    }
    TextSizeSettings()

    SectionHeader("Home screen", "Choose the editable grid or keep your classic dashboard.")
    SettingsCard {
        SwitchRow("Home screen grid", "Off: use the classic side panel and strips.", x.homeGrid) { v ->
            ExtraPrefs.update { it.copy(homeGrid = v) }
        }
        if (x.homeGrid) {
            Hint("To move or resize cards and widgets, tap the pencil on the dashboard, or hold an empty spot. Drag a card's corner to resize it, then tap Done.")
            ThinDivider()
            SwitchRow(
                "Separate Shabbos layout",
                "A second home screen that comes on by itself on Shabbos and Yom Tov, from shortly before candle lighting until after havdalah.",
                x.shabbosLayout,
            ) { v -> ExtraPrefs.update { it.copy(shabbosLayout = v) } }
            if (x.shabbosLayout) {
                Hint(
                    "To set it up, tap Edit home screen and choose Shabbos & Yom Tov at the bottom. Until you change it, it is the same as " +
                        "the weekday layout. It uses the same times as the Shabbos music lock (${x.musicBlockBeforeMin} min before " +
                        "candle lighting to ${x.musicBlockAfterMin} min after havdalah), even when that lock is off."
                )
                if (x.shabbosTiles.isNotEmpty()) {
                    OutlinedButton(onClick = { ExtraPrefs.update { it.copy(shabbosTiles = emptyList()) } }, modifier = Modifier.padding(vertical = 4.dp)) {
                        Text("Reset the Shabbos layout to the weekday one")
                    }
                }
            }
        } else {
            Hint("Classic card order and sizes apply only to the classic dashboard. Switching layouts keeps your saved grid. The separate Shabbos layout needs the grid.")
        }
    }
    if (x.homeGrid) return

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
            } catch (_: Exception) { null }?.let { "Widget: $it" } ?: "Widget #$id"
        } ?: key
    }
    SectionHeader("Classic card order", "Move cards up or down. The side panel scrolls when they don't all fit.")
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
                    Text(name(key), color = Palette.Text, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    IconButton(onClick = { CardOrder.move(s, keys, key, -1) }, enabled = i > 0) { Icon(Icons.Filled.KeyboardArrowUp, "Move ${name(key)} up") }
                    IconButton(onClick = { CardOrder.move(s, keys, key, 1) }, enabled = i < keys.lastIndex) { Icon(Icons.Filled.KeyboardArrowDown, "Move ${name(key)} down") }
                }
            }
        }
    }
    if (!any) {
        SettingsCard { Hint("No cards are on the classic dashboard. Set each card's position in its own section.") }
    } else if (x.cardOrder.isNotEmpty()) {
        OutlinedButton(onClick = { ExtraPrefs.update { it.copy(cardOrder = emptyList()) } }) { Text("Reset classic card order") }
    }
}
