@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.camdeck.AppState
import app.camdeck.data.ExtraPrefs
import app.camdeck.data.TintLayout
import java.util.Locale

/**
 * The colored parts of the home screen that have their own color settings. The [key] of a slot is what is saved (the color and the transparency in
 * the extra settings, the brightness, saturation and text color in [TintTweakPrefs]), so a key is never renamed or reused: a saved choice would then
 * land on another part. [TintLayout.MAIN_KEYS] names the big surfaces the one Main color covers (a unit test checks they are real keys).
 */
enum class TintSlot(val key: String, val group: String, val title: String, val hint: String, val sample: String) {
    TIME("time", "Clock tile", "Time and date", "The block with the clock.", "2:20 pm"),
    HEBREW("hebrew", "Clock tile", "Hebrew date", "The block with the Hebrew date, parsha and holiday.", "Hebrew date"),
    EVENT("event", "Clock tile", "Events", "The block that shows your next event.", "7:30 pm Wedding"),
    CAL_TILE("calTile", "Month calendar tile", "Tile background", "The background of the whole month calendar. Automatic uses the theme's accent, like the Zmanim card. Its transparency lets the camera picture show through the whole tile; its text color is the color of the numbers on plain days, the month name and the weekday names.", "December 2026"),
    CAL_DAYS("calDays", "Month calendar tile", "Holiday days", "The tiles behind days with a holiday or Rosh Chodesh in the month grid. Days already past are shown a little softer.", "Chanukah"),
    CAL_SHABBOS("calShabbos", "Month calendar tile", "Shabbos days", "The tile behind each Saturday in the month grid. Automatic is a soft shade of the text color. Choose a color, tune its shade, and set how see-through it is.", "Shabbos"),
    CAL_TODAY("calToday", "Month calendar tile", "Today", "The tile behind today's date in the month grid. Its text color is the color of today's Hebrew date; the number sits in the round marker.", "13"),
    ZMAN_TILE("zmanTile", "Zmanim card", "Card background", "The background of the Zmanim card.", "Zmanim"),
    ZMAN_CHIPS("zmanChips", "Zmanim card", "Time boxes", "The box around each zman.", "5:40 AM"),
    ZMAN_NEXT("zmanNext", "Zmanim card", "Next time", "The box of the next zman coming up.", "4:28 PM"),
}

/** The fill and the text color to use for one block. */
internal class BlockColors(val fill: Color, val ink: Color)

/** The two fixed text colors: light on a dark part, dark on a light one. */
private val INK_LIGHT = Color(0xFFF4F7FB)
private val INK_DARK = Color(0xFF111418)

/** Colors people can pick with one tap. No purple, on purpose. The color wheel reaches every other color. */
private val TINT_CHOICES: List<Pair<String, Color>> = listOf(
    "Blue" to Color(0xFF3D7BD9),
    "Teal" to Color(0xFF1FA89A),
    "Green" to Color(0xFF3FA356),
    "Amber" to Color(0xFFE0A526),
    "Orange" to Color(0xFFE5782F),
    "Red" to Color(0xFFD5453F),
    "Pink" to Color(0xFFD9548F),
    "Slate" to Color(0xFF6B7C93),
    "Gray" to Color(0xFF8A8F98),
)

/**
 * The theme's own colors for a slot when nothing is chosen. The month calendar tile's background is the theme's secondary container (like the
 * Zmanim card), no longer the plain surface it used to be; choose Gray in Settings \u2192 Colors for a neutral tile.
 *
 * The Shabbos day tile is a shade of the text color over the tile (22%), made into one solid color: before, it was a 10% tint of the text color, which
 * on the theme's accent was almost invisible. It is computed from the scheme it is drawn in, so inside the calendar tile it follows the tile's colors.
 */
private fun TintSlot.auto(c: ColorScheme): Pair<Color, Color> = when (this) {
    TintSlot.TIME -> c.primaryContainer to c.onPrimaryContainer
    TintSlot.HEBREW -> c.tertiaryContainer to c.onTertiaryContainer
    TintSlot.EVENT -> c.errorContainer to c.onErrorContainer
    TintSlot.CAL_TILE -> c.secondaryContainer to c.onSecondaryContainer
    TintSlot.CAL_DAYS -> c.tertiaryContainer to c.onTertiaryContainer
    TintSlot.CAL_SHABBOS -> c.onSurface.copy(alpha = 0.22f).compositeOver(c.surfaceContainer.copy(alpha = 1f)) to c.onSurface
    TintSlot.CAL_TODAY -> c.primaryContainer to c.onPrimaryContainer
    TintSlot.ZMAN_TILE -> c.secondaryContainer to c.onSecondaryContainer
    TintSlot.ZMAN_CHIPS -> c.surfaceContainerHigh to c.onSurface
    TintSlot.ZMAN_NEXT -> c.tertiaryContainer to c.onTertiaryContainer
}

/** What the slot is drawn on, which decides whether the text should be dark or light when the fill is see-through. */
private fun TintSlot.backdrop(c: ColorScheme): Color = when (this) {
    TintSlot.CAL_TILE, TintSlot.ZMAN_TILE -> c.background
    TintSlot.ZMAN_CHIPS, TintSlot.ZMAN_NEXT -> c.secondaryContainer
    else -> c.surfaceContainer
}

/**
 * True when anything has been chosen for [slot]: a color, a transparency, a shade or a text color. Otherwise the theme decides. Reads the tuning through
 * [TintTweakPrefs.of], so a part that asks from a composable is redrawn when it changes.
 */
internal fun tintCustom(slot: TintSlot): Boolean {
    val x = ExtraPrefs.current
    return x.tintColors.containsKey(slot.key) || (x.tintStrength[slot.key] ?: 100) < 100 || !TintTweakPrefs.of(slot.key).isDefault
}

/**
 * The fill and text color of a block. The color is the one chosen in Settings \u2192 Colors, or the theme's own container color; if a brightness or a
 * saturation is set it is shifted ([TintMath.adjust]); then it is made see-through by the chosen transparency (below 100% opacity what is behind it shows
 * through). The text color is the one chosen (light, dark or a custom color), or, on Automatic, the theme's own pair, or dark or light by how bright the
 * result really is, so it stays readable. With nothing tuned this is exactly what it was before the shade and text settings existed.
 *
 * The transparency is saved as a strength (opacity, 10 to 100) in the extra settings, so choices made before the slider was called Transparency still work:
 * 100% strength is 0% transparency.
 */
@Composable
internal fun blockColors(slot: TintSlot): BlockColors {
    val scheme = MaterialTheme.colorScheme
    val x = ExtraPrefs.current
    val tweak = TintTweakPrefs.of(slot.key)
    val chosen = x.tintColors[slot.key]?.let { Color(it) }
    val strength = (x.tintStrength[slot.key] ?: 100).coerceIn(10, 100) / 100f
    val (autoFill, autoInk) = slot.auto(scheme)
    val base = chosen ?: autoFill
    val tuned = if (tweak.shade) Color(0xFF000000.toInt() or TintMath.adjust(base.toArgb() and 0xFFFFFF, tweak.brightness, tweak.saturation)) else base
    val fill = tuned.copy(alpha = strength)
    val shown = fill.compositeOver(slot.backdrop(scheme))
    val ink = when (tweak.ink) {
        InkMode.LIGHT -> INK_LIGHT
        InkMode.DARK -> INK_DARK
        InkMode.CUSTOM -> Color(0xFF000000.toInt() or tweak.inkColor)
        InkMode.AUTO -> when {
            chosen == null && !tweak.shade && strength >= 0.99f -> autoInk
            shown.luminance() > 0.5f -> INK_DARK
            else -> INK_LIGHT
        }
    }
    return BlockColors(fill, ink)
}

/**
 * Wraps the month calendar tile. The tile always gets its own color scheme now: the tile surface (the color chosen for it, or the theme's accent
 * by default), the text colors that sit on it (dark text on a light tile and the other way round), the soft band behind the weekday names and
 * Shabbos, and, when something is chosen for them, the holiday cells. Nothing outside the tile changes (its dialogs are drawn outside it). The
 * Shabbos and today tiles take their colors themselves, in the day cell ([TintSlot.CAL_SHABBOS], [TintSlot.CAL_TODAY]).
 *
 * Tonal buttons (the previous / next month arrows, the scan button) get their background from the secondary container, which is also the tile's own
 * default color, so on the default they would have no visible shape. Inside the tile the secondary container is therefore a soft shade of the text
 * color, which is visible on any tile color, chosen or not.
 */
@Composable
internal fun CalendarTint(content: @Composable () -> Unit) {
    val tile = blockColors(TintSlot.CAL_TILE)
    var scheme = MaterialTheme.colorScheme.copy(
        surfaceContainer = tile.fill, onSurface = tile.ink, onSurfaceVariant = tile.ink.copy(alpha = 0.72f),
        surfaceContainerHigh = tile.ink.copy(alpha = 0.10f),
        secondaryContainer = tile.ink.copy(alpha = 0.16f), onSecondaryContainer = tile.ink,
    )
    if (tintCustom(TintSlot.CAL_DAYS)) {
        val c = blockColors(TintSlot.CAL_DAYS)
        scheme = scheme.copy(tertiaryContainer = c.fill, onTertiaryContainer = c.ink)
    }
    MaterialTheme(colorScheme = scheme, typography = MaterialTheme.typography, shapes = MaterialTheme.shapes, content = content)
}

private fun setColor(slot: TintSlot, argb: Int?) = ExtraPrefs.update {
    it.copy(tintColors = if (argb == null) it.tintColors - slot.key else it.tintColors + (slot.key to argb))
}

/** [percent] is the strength (opacity); 100 means solid and is not stored. */
private fun setStrength(slot: TintSlot, percent: Int) = ExtraPrefs.update {
    it.copy(tintStrength = if (percent >= 100) it.tintStrength - slot.key else it.tintStrength + (slot.key to percent))
}

/** The one Main color: the same color on every big surface ([TintLayout.MAIN_KEYS]), or back to Automatic when null. */
private fun setMainColor(argb: Int?) = ExtraPrefs.update { it.copy(tintColors = TintLayout.withColor(it.tintColors, argb)) }

/** The one transparency of the big surfaces, as a strength (opacity). */
private fun setMainStrength(percent: Int) = ExtraPrefs.update { it.copy(tintStrength = TintLayout.withStrength(it.tintStrength, percent)) }

/** "+20%", "-15%", "0%". */
private fun signed(points: Int): String = if (points == 0) "0%" else String.format(Locale.US, "%+d%%", points)

/** One color to tap. 48 dp (it was 44), with its name and whether it is the chosen one for TalkBack. */
@Composable
private fun Swatch(color: Color, name: String, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier.size(48.dp).clip(CircleShape).background(color)
            .border(if (selected) 3.dp else 1.dp, if (selected) scheme.onSurface else scheme.outlineVariant, CircleShape)
            .clickable(role = Role.RadioButton, onClickLabel = "Use $name", onClick = onClick)
            .semantics { contentDescription = name; this.selected = selected },
        contentAlignment = Alignment.Center
    ) {
        if (selected) Icon(Icons.Filled.Check, null, Modifier.size(20.dp), tint = if (color.luminance() > 0.5f) Color.Black else Color.White)
    }
}

/** The row of choices every color card starts with: Automatic, the nine one-tap colors and (separately) the custom color box. */
@Composable
private fun ColorChoices(automatic: Boolean, chosenRgb: Int?, onAutomatic: () -> Unit, onPick: (Int) -> Unit) {
    FlowRowSimple(
        listOf<@Composable () -> Unit>({
            FilterChip(selected = automatic, onClick = onAutomatic, label = { Text("Automatic") })
        }) + TINT_CHOICES.map { (name, color) ->
            @Composable {
                val rgb = color.toArgb() and 0xFFFFFF
                Swatch(color, name, chosenRgb == rgb) { onPick(0xFF000000.toInt() or rgb) }
            }
        }
    )
}

/** The hex box and the wheel under a card's swatches. [rgb] is the color now chosen (null = none); [onPick] gets an opaque ARGB. */
@Composable
private fun CustomColor(rgb: Int?, onPick: (Int) -> Unit) {
    var wheel by remember { mutableStateOf(false) }
    var hex by remember(rgb) { mutableStateOf(rgb?.let { String.format(Locale.US, "%06X", it and 0xFFFFFF) } ?: "") }
    OutlinedTextField(
        hex,
        { v ->
            val t = v.filter { it.isLetterOrDigit() }.take(6).uppercase()
            hex = t
            if (t.length == 6) t.toIntOrNull(16)?.let { c -> onPick(0xFF000000.toInt() or c) }
            AppState.touch()
        },
        label = { Text("Custom color, hex (for example 2E86AB)") }, singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
    )
    TextButton(onClick = { wheel = !wheel; AppState.touch() }) { Text(if (wheel) "Hide the color wheel" else "Color wheel: pick any color") }
    if (wheel) ColorWheel(rgb, Modifier.fillMaxWidth()) { c -> onPick(0xFF000000.toInt() or c) }
}

/**
 * The one color control (Dec 16): the Main color and its Transparency for the big surfaces together ([TintLayout.MAIN_KEYS]: the clock blocks, the month
 * calendar tile and the Zmanim card). The color and the transparency are separate controls. The highlights on top of them (events, holiday days,
 * Shabbos, today, the zman boxes) keep the theme's colors until "Color each part separately" is on.
 */
@Composable
private fun MainColorCard(tints: Map<String, Int>, strengths: Map<String, Int>) {
    val common = TintLayout.commonColor(tints)
    val strength = TintLayout.commonStrength(strengths)
    val chosenRgb = common?.takeIf { it != 0 }?.and(0xFFFFFF)
    SettingsCard {
        Text("Main color", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(top = 6.dp))
        Hint("Sets the clock blocks, the month calendar tile and the Zmanim card together. The highlights on top of them (events, holiday days, Shabbos, today and the zman boxes) keep the theme's colors until you color each part separately.")
        ColorChoices(common == 0, chosenRgb, { setMainColor(null) }, { c -> setMainColor(c) })
        if (common == null) Hint("These parts have different colors right now. Choose one to make them all the same.")
        CustomColor(chosenRgb) { c -> setMainColor(c) }
        ThinDivider()
        // Saved as a strength (opacity); shown as a transparency, which is what it does.
        SliderRow("Transparency", (100 - (strength ?: 100)).coerceIn(0, 90), 0..90, 5, { "$it%" }) { t -> setMainStrength(100 - t) }
        if (strength == null) Hint("These parts have different transparencies right now. Moving the slider makes them all the same.")
        Hint("0% is solid. Higher lets what is behind these parts show through. It doesn't change the color.")
        val c = blockColors(TintSlot.TIME)
        Surface(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(56.dp), shape = MaterialTheme.shapes.large, color = c.fill, contentColor = c.ink) {
            Box(contentAlignment = Alignment.Center) { Text(TintSlot.TIME.sample, fontWeight = FontWeight.SemiBold) }
        }
    }
}

/** One colored part: its color, its transparency, and (under "Shade and text color") its brightness, saturation and text color. */
@Composable
private fun TintCard(slot: TintSlot, chosen: Int?, strength: Int) {
    val tweak = TintTweakPrefs.of(slot.key)
    var fine by remember(slot) { mutableStateOf(!tweak.isDefault) }
    val touched = chosen != null || strength < 100 || !tweak.isDefault
    SettingsCard {
        Text(slot.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = 6.dp))
        Hint(slot.hint)
        ColorChoices(chosen == null, chosen?.and(0xFFFFFF), { setColor(slot, null) }, { c -> setColor(slot, c) })
        CustomColor(chosen?.and(0xFFFFFF)) { c -> setColor(slot, c) }
        // Saved as a strength (opacity); shown as a transparency, which is what it does.
        SliderRow("Transparency", (100 - strength).coerceIn(0, 90), 0..90, 5, { "$it%" }) { t -> setStrength(slot, 100 - t) }
        Hint("0% is solid. Higher lets what is behind this part show through. It doesn't change the color.")
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { fine = !fine }) { Text(if (fine) "Hide shade and text color" else "Shade and text color") }
            Spacer(Modifier.weight(1f))
            if (touched) TextButton(onClick = {
                setColor(slot, null)
                setStrength(slot, 100)
                TintTweakPrefs.clear(slot.key)
            }) { Text("Reset this part") }
        }
        if (fine) {
            SliderRow("Brightness", tweak.brightness - TintTweak.BRIGHTNESS_MIN, 0..(TintTweak.BRIGHTNESS_MAX - TintTweak.BRIGHTNESS_MIN), 5,
                { signed(it + TintTweak.BRIGHTNESS_MIN) }) { v -> TintTweakPrefs.set(slot.key) { it.copy(brightness = v + TintTweak.BRIGHTNESS_MIN) } }
            SliderRow("Saturation", tweak.saturation - TintTweak.SATURATION_MIN, 0..(TintTweak.SATURATION_MAX - TintTweak.SATURATION_MIN), 10,
                { signed(it + TintTweak.SATURATION_MIN) }) { v -> TintTweakPrefs.set(slot.key) { it.copy(saturation = v + TintTweak.SATURATION_MIN) } }
            Hint("Brightness makes the color lighter or darker; saturation makes it more or less colorful (a gray stays gray). Both work on Automatic and on a chosen color.")
            ChoiceRow(
                "Text color",
                listOf(InkMode.AUTO to "Automatic", InkMode.LIGHT to "Light", InkMode.DARK to "Dark", InkMode.CUSTOM to "Custom"),
                tweak.ink
            ) { m -> TintTweakPrefs.set(slot.key) { it.copy(ink = m) } }
            if (tweak.ink == InkMode.CUSTOM) {
                var inkHex by remember(tweak.inkColor) { mutableStateOf(String.format(Locale.US, "%06X", tweak.inkColor and 0xFFFFFF)) }
                OutlinedTextField(
                    inkHex,
                    { v ->
                        val t = v.filter { it.isLetterOrDigit() }.take(6).uppercase()
                        inkHex = t
                        if (t.length == 6) t.toIntOrNull(16)?.let { rgb -> TintTweakPrefs.set(slot.key) { it.copy(inkColor = rgb) } }
                        AppState.touch()
                    },
                    label = { Text("Text color, hex (for example FFFFFF)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                )
            }
        }
        val c = blockColors(slot)
        Surface(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(56.dp), shape = MaterialTheme.shapes.large, color = c.fill, contentColor = c.ink) {
            Box(contentAlignment = Alignment.Center) { Text(slot.sample, fontWeight = FontWeight.SemiBold) }
        }
    }
}

/**
 * Settings \u2192 Colors. Dec 16: it opens with one Main color and its Transparency for the big surfaces ([MainColorCard]), with a color wheel to pick
 * any color (a dot you drag; the transparency is its own slider). "Color each part separately" brings back a card for every part, each with the same
 * choices plus the wheel, the shade and the text color, exactly what the page had. The switch starts on when what is saved already differs between
 * the parts (or a part has its own shade or text color), so nothing a person set is hidden.
 *
 * While a part has its own shade or text color the parts stay shown whatever the switch says, so the switch is replaced by a line that says so (a
 * switch that can't be turned off looks broken); Reset this part on those parts, or Reset all colors, brings it back.
 *
 * "Reset all colors" asks first (it clears the color, transparency, shade and text color of every part at once); the last line says what is in the
 * settings backup: the colors and transparencies are in every backup and in the copied text, the shade and text color are in the automatic backup file
 * ("tint_tweaks" in [app.camdeck.data.BackupMore]) but not in the copied text.
 */
@Composable
fun ColorSettings() {
    val x = ExtraPrefs.current
    var confirmReset by remember { mutableStateOf(false) }
    val anyTweak = TintSlot.entries.any { !TintTweakPrefs.of(it.key).isDefault }
    val separate = x.tintSeparate || anyTweak
    SectionHeader("Colors", "One main color for the big parts, and how see-through they are. Turn on the switch below to color each part on its own.")
    MainColorCard(x.tintColors, x.tintStrength)
    SettingsCard {
        if (anyTweak) {
            Text("Color each part separately: on", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 6.dp))
            Hint("It stays on while a part has its own shade or text color, so nothing you set is hidden. Use Reset this part on those parts (or Reset all colors) to go back to one color for everything.")
        } else {
            SwitchRow(
                "Color each part separately",
                "A card for the time, the Hebrew date, the events, each part of the month calendar and each part of the Zmanim card, with shade and text color.",
                x.tintSeparate
            ) { v -> ExtraPrefs.update { it.copy(tintSeparate = v) } }
        }
    }
    if (separate) {
        TintSlot.entries.groupBy { it.group }.forEach { (group, slots) ->
            SectionHeader(group)
            slots.forEach { slot -> TintCard(slot, x.tintColors[slot.key], x.tintStrength[slot.key] ?: 100) }
        }
    }
    SettingsCard {
        OutlinedButton(onClick = { confirmReset = true }, modifier = Modifier.padding(vertical = 6.dp)) { Text("Reset all colors") }
    }
    Hint("The Zmanim colors apply to the Zmanim card. Zmanim shown next to the clock or under the camera keep the theme colors. The colors and transparencies are in the settings backup and in the copied settings text. Shade and text color are in the automatic backup file, but not in the copied text.")
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Reset all colors?") },
            text = { Text("Every part goes back to the theme's color, with no transparency, shade or text color chosen. Use Reset this part on a card to reset only that one.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmReset = false
                    ExtraPrefs.update { it.copy(tintColors = emptyMap(), tintStrength = emptyMap()) }
                    TintTweakPrefs.clearAll()
                }) { Text("Reset all") }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } },
        )
    }
}
